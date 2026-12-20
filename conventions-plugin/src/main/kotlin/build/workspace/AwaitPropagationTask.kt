package build.workspace

import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * GBL-021 D21.2 — the **single** propagation probe of a train (§15.4: one probe
 * at the end of the graph, never one per artefact).
 *
 * Reads the train lock (or an explicit coordinate list) and polls `repo1` until
 * every **required file** answers 200 (POM, module, JAR and their per-file
 * checksum/signature pairs — GBL-026 US-2) or the timeout expires. Read-only;
 * no publication.
 */
object PropagationProbe {

    data class Artifact(val alias: String, val coordinate: String) {
        val tag: String get() = coordinate.substringAfterLast(':')
    }

    /** `release.lock.yml`: one `coordinate:` per artefact block. */
    fun parseLock(lockText: String): List<Artifact> {
        val artifacts = mutableListOf<Artifact>()
        var alias: String? = null
        lockText.lineSequence().forEach { raw ->
            val line = raw.trim()
            when {
                raw.startsWith("  ") && !raw.startsWith("    ") && line.endsWith(":") ->
                    alias = line.removeSuffix(":")
                line.startsWith("coordinate:") -> {
                    val coordinate = line.removePrefix("coordinate:").trim()
                    alias?.let { artifacts += Artifact(it, coordinate) }
                }
            }
        }
        return artifacts
    }

    /** `group:artifact:version` → `alias=coordinate` list (`-Pworkspace.propagation.coordinates`). */
    fun parseCoordinates(value: String): List<Artifact> =
        value.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            // The alias is the artefact name, not the version: findings and the
            // local checksum map label an artefact, a version alone is ambiguous.
            .map { coordinate ->
                val parts = coordinate.split(':')
                Artifact(if (parts.size == 3) parts[1] else coordinate.substringAfterLast(':'), coordinate)
            }

    fun basePath(baseUrl: String, coordinate: String): String {
        val parts = coordinate.split(":")
        require(parts.size == 3) { "coordinate must be group:artifact:version (was '$coordinate')" }
        val group = parts[0].replace('.', '/')
        val artifact = parts[1]
        val version = parts[2]
        return "${baseUrl.trimEnd('/')}/$group/$artifact/$version/$artifact-$version"
    }

    fun pomUrl(baseUrl: String, coordinate: String): String = basePath(baseUrl, coordinate) + ".pom"

    fun jarUrl(baseUrl: String, coordinate: String): String = basePath(baseUrl, coordinate) + ".jar"

    /**
     * GBL-026 US-2 — every file the train claims to have published: the POM,
     * the Gradle module metadata, the primary JAR, and the **per-file**
     * checksum/signature pairs (Central serves `a-1.0.jar.sha256`, never
     * `a-1.0.sha256`).
     */
    val REQUIRED_SUFFIXES: List<String> =
        listOf(
            ".pom",
            ".module",
            ".jar",
            ".pom.sha256",
            ".pom.asc",
            ".module.sha256",
            ".module.asc",
            ".jar.sha256",
            ".jar.asc",
        )

    fun fileUrl(
        baseUrl: String,
        coordinate: String,
        suffix: String,
    ): String = basePath(baseUrl, coordinate) + suffix

    fun files(
        baseUrl: String,
        coordinate: String,
    ): List<Pair<String, String>> = REQUIRED_SUFFIXES.map { it to fileUrl(baseUrl, coordinate, it) }

    fun summarize(results: Map<String, Int>): List<String> =
        results.entries.sortedBy { it.key }.map { (alias, status) -> "$alias: $status" }

    /** GBL-026 US-2 — 200 only when every required file answers 200. */
    fun aggregate(statuses: Collection<Int>): Int =
        if (statuses.isNotEmpty() && statuses.all { it == 200 }) 200 else statuses.firstOrNull { it != 200 } ?: 0
}

@DisableCachingByDefault(because = "Polls a remote repository; the result is not a cacheable artefact.")
abstract class AwaitPropagationTask : DefaultTask() {

    @get:Optional
    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val lock: RegularFileProperty

    /** Explicit `group:artifact:version` list, used before a lock exists. */
    @get:Input
    abstract val coordinates: ListProperty<String>

    @get:Input
    abstract val baseUrl: Property<String>

    @get:Input
    abstract val timeoutSeconds: Property<Long>

    @get:Input
    abstract val intervalSeconds: Property<Long>

    @get:Internal
    abstract val report: RegularFileProperty

    @TaskAction
    fun await() {
        val explicit = PropagationProbe.parseCoordinates(coordinates.get().joinToString(","))
        val lockFile = lock.orNull?.asFile
        val artifacts =
            if (explicit.isNotEmpty()) {
                explicit
            } else if (lockFile != null && lockFile.isFile) {
                PropagationProbe.parseLock(lockFile.readText())
            } else {
                throw GradleException(
                    "awaitPropagation — no lock and no -Pworkspace.propagation.coordinates; nothing to probe",
                )
            }
        if (artifacts.isEmpty()) throw GradleException("awaitPropagation — the lock lists no coordinate")

        val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build()
        val base = baseUrl.get()
        val deadline = System.currentTimeMillis() + timeoutSeconds.get() * 1_000
        val statuses = linkedMapOf<String, Int>()
        val fileStatuses = linkedMapOf<String, Int>()
        var pending = artifacts
        while (true) {
            pending =
                pending.filter { artifact ->
                    val statusesForArtifact = mutableListOf<Int>()
                    PropagationProbe.files(base, artifact.coordinate).forEach { (suffix, url) ->
                        val status = status(client, url)
                        fileStatuses["${artifact.alias}$suffix"] = status
                        statusesForArtifact += status
                    }
                    val aggregate = PropagationProbe.aggregate(statusesForArtifact)
                    statuses[artifact.alias] = aggregate
                    aggregate != 200
                }
            if (pending.isEmpty()) break
            if (System.currentTimeMillis() >= deadline) break
            logger.lifecycle(
                "awaitPropagation: ${pending.size}/${artifacts.size} pending " +
                    "(${pending.joinToString { it.alias }}), retrying in ${intervalSeconds.get()}s",
            )
            Thread.sleep(intervalSeconds.get() * 1_000)
        }

        val target = report.get().asFile
        target.parentFile?.mkdirs()
        target.writeText(
            buildString {
                appendLine("{")
                appendLine("  \"version\": 1,")
                appendLine("  \"at\": \"${java.time.Instant.now()}\",")
                appendLine("  \"artifacts\": [")
                artifacts.forEachIndexed { index, artifact ->
                    append("    {\"alias\": \"${artifact.alias}\", \"coordinate\": \"${artifact.coordinate}\", ")
                    appendLine("\"status\": ${statuses[artifact.alias] ?: 0}}${if (index == artifacts.lastIndex) "" else ","}")
                }
                appendLine("  ]")
                appendLine("}")
            },
        )

        if (pending.isNotEmpty()) {
            val details =
                fileStatuses
                    .filterValues { it != 200 }
                    .entries
                    .sortedBy { it.key }
                    .joinToString("\n") { "  - ${it.key}: ${it.value}" }
            throw GradleException(
                "GBL-026 — propagation incomplete after ${timeoutSeconds.get()}s:\n" +
                    PropagationProbe.summarize(statuses).joinToString("\n") { "  - $it" } +
                    if (details.isBlank()) "" else "\nmissing files:\n$details",
            )
        }
        logger.lifecycle(
            "PROPAGATION OK: ${artifacts.size} artefact(s), ${PropagationProbe.REQUIRED_SUFFIXES.size} file(s) each, all 200",
        )
    }

    private fun status(
        client: HttpClient,
        url: String,
    ): Int =
        runCatching {
            val head =
                HttpRequest
                    .newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(20))
                    .method("HEAD", HttpRequest.BodyPublishers.noBody())
                    .build()
            val code = client.send(head, HttpResponse.BodyHandlers.discarding()).statusCode()
            // Some mirrors reject HEAD; fall back to a body-less GET (discarded).
            if (code == 405 || code == 403) {
                client
                    .send(
                        HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20)).GET().build(),
                        HttpResponse.BodyHandlers.discarding(),
                    ).statusCode()
            } else {
                code
            }
        }.getOrDefault(0)
}
