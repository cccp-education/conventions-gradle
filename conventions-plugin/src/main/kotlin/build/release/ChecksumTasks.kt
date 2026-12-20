package build.release

import build.workspace.PropagationProbe
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * GBL-028 US-3 — writes the publisher's local artefact map.
 *
 * The publisher points [localRepo] at a Maven-layout staging directory (for a
 * single artefact: the directory `publishToMavenLocal` wrote) and the task
 * hashes the files it built (`<artifact>-<version>.pom|.module|.jar`). This is
 * the *local* side of `verifyPublishedChecksum`: without it the served
 * `.sha256` could only be compared to itself.
 */
@DisableCachingByDefault(because = "Hashes the artefacts a publisher just wrote; cheap and always re-run.")
abstract class RecordLocalChecksumsTask : DefaultTask() {

    @get:Input
    abstract val coordinates: ListProperty<String>

    /** Optional train lock: when no explicit coordinate is given, every artefact is hashed. */
    @get:Optional
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val lock: RegularFileProperty

    /**
     * Working directory (a Maven staging tree), not a cache input: it may not
     * exist yet and the task reads only what it names. `@Internal` also keeps
     * the produced manifest out of the graph (same pattern as `propagationReport`),
     * so `verifyPublishedChecksum` can run on its own.
     */
    @get:Internal
    abstract val localRepo: DirectoryProperty

    @get:Internal
    abstract val manifest: RegularFileProperty

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun record() {
        val explicit = PropagationProbe.parseCoordinates(coordinates.get().joinToString(","))
        val lockFile = lock.orNull?.asFile
        val targets =
            when {
                explicit.isNotEmpty() -> explicit
                lockFile != null && lockFile.isFile -> PropagationProbe.parseLock(lockFile.readText())
                else -> throw GradleException(
                    "recordLocalChecksums — no -Pworkspace.checksum.coordinates and no train lock; nothing to hash",
                )
            }
        if (targets.isEmpty()) throw GradleException("recordLocalChecksums — the lock lists no coordinate")

        val repo = localRepo.get().asFile
        if (!repo.isDirectory) {
            throw GradleException(
                "recordLocalChecksums — staging repo ${repo.path} does not exist; " +
                    "point -Pworkspace.checksum.repo at a Maven layout (e.g. ~/.m2/repository)",
            )
        }
        val artifacts =
            targets.map { target ->
                val directory = directoryOf(repo, target.coordinate)
                val prefix = "${target.coordinate.substringAfter(':').substringBefore(':')}-${target.tag}"
                val files =
                    LocalChecksums.EXTENSIONS
                        .map { extension -> File(directory, "$prefix$extension") }
                        .filter { it.isFile }
                        .map { LocalChecksums.FileHash(it.name, LocalChecksums.sha256(it)) }
                if (files.isEmpty()) {
                    throw GradleException(
                        "recordLocalChecksums — no published file for '${target.alias}' under ${directory.path}; " +
                            "publish the artefact first",
                    )
                }
                LocalChecksums.Artifact(target.alias, target.coordinate, files)
            }

        val output = manifest.get().asFile
        output.parentFile?.mkdirs()
        output.writeText(LocalChecksums.render(artifacts))
        logger.lifecycle(
            "LOCAL CHECKSUMS OK: ${artifacts.size} artefact(s), " +
                "${artifacts.sumOf { it.files.size }} file(s) -> ${output.path}",
        )
    }

    /** Maven layout: `<repo>/<group path>/<artifact>/<version>/`. */
    private fun directoryOf(
        repo: File,
        coordinate: String,
    ): File {
        val parts = coordinate.split(":")
        require(parts.size == 3) { "coordinate must be group:artifact:version (was '$coordinate')" }
        return File(File(File(repo, parts[0].replace('.', '/')), parts[1]), parts[2])
    }
}

/**
 * GBL-028 US-3 — the served checksum must be the one we built.
 *
 * Reads the local map ([manifest]) and fetches every served `.sha256`; the
 * comparison is *local ↔ served*. Network task: it belongs to the train, never
 * to `check` (GBL-026: the HTTP proof lives in the release ceremony).
 */
@DisableCachingByDefault(because = "Fetches the served checksums; the result depends on a remote repository.")
abstract class VerifyPublishedChecksumTask : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val manifest: RegularFileProperty

    @get:Input
    abstract val baseUrl: Property<String>

    @TaskAction
    fun verify() {
        val manifestFile = manifest.get().asFile
        if (!manifestFile.isFile) {
            throw GradleException(
                "verifyPublishedChecksum — no local checksum map at ${manifestFile.path}; " +
                    "run recordLocalChecksums first",
            )
        }
        val artifacts = LocalChecksums.parse(manifestFile.readText())
        if (artifacts.isEmpty()) throw GradleException("verifyPublishedChecksum — the local map lists no artefact")

        val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build()
        val base = baseUrl.get()
        val served = linkedMapOf<String, Pair<Int, String?>>()
        artifacts.forEach { artifact ->
            val prefix = "${artifact.coordinate.substringAfter(':').substringBefore(':')}-${artifact.coordinate.substringAfterLast(':')}"
            artifact.files.forEach { file ->
                val suffix = file.file.removePrefix(prefix)
                val url = PropagationProbe.basePath(base, artifact.coordinate) + "$suffix.sha256"
                served[LocalChecksums.key(artifact, file)] = fetch(client, url)
            }
        }

        val findings = LocalChecksums.verify(artifacts, served)
        if (findings.isNotEmpty()) {
            throw GradleException(
                "GBL-028 — the served checksums do not match the local artefacts (${findings.size} finding(s)):\n" +
                    findings.joinToString("\n") { "  - $it" },
            )
        }
        logger.lifecycle(
            "CHECKSUM OK: ${artifacts.sumOf { it.files.size }} file(s) of ${artifacts.size} artefact(s) match the local build",
        )
    }

    private fun fetch(
        client: HttpClient,
        url: String,
    ): Pair<Int, String?> =
        runCatching {
            val request =
                HttpRequest
                    .newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(20))
                    .GET()
                    .build()
            val response = client.send(request, HttpResponse.BodyHandlers.ofString())
            response.statusCode() to response.body().takeIf { response.statusCode() == 200 }
        }.getOrElse { 0 to null }
}
