package build.release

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
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * GBL-030 — scans the SBOM components (the published POM dependencies) against
 * OSV.dev and writes `build/workspace/cve.json`.
 *
 * **Report by default** (`-Pworkspace.cve.failOn=NONE`): a vulnerability list is
 * a decision input, not a surprise red train. `failOn=any` makes every
 * non-allowlisted advisory blocking (`build/workspace/cve-allowlist.txt`).
 */
@DisableCachingByDefault(because = "Queries a remote vulnerability database; the result depends on its state.")
abstract class ScanReleaseCveTask : DefaultTask() {

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sbomDirectory: DirectoryProperty

    /** Optional by design (v1 reports, it does not require a policy file). */
    @get:Internal
    abstract val allowlist: RegularFileProperty

    @get:Input
    abstract val failOn: Property<String>

    @get:Input
    abstract val baseUrl: Property<String>

    @get:Input
    abstract val intervalMillis: Property<Long>

    @get:Internal
    abstract val report: RegularFileProperty

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun scan() {
        val directory = sbomDirectory.get().asFile
        val components =
            directory
                .listFiles { file -> file.name.endsWith(".cdx.json") }
                ?.flatMap { Sbom.parseComponents(it.readText()) }
                ?.distinct()
                ?.sortedWith(compareBy({ it.group }, { it.name }, { it.version }))
                .orEmpty()
        if (components.isEmpty()) {
            throw GradleException(
                "scanReleaseCve — no SBOM component under ${directory.path}; run recordReleaseSbom first",
            )
        }
        val allowlistIds = allowlist.orNull?.asFile?.takeIf { it.isFile }?.readText()?.let(CveProbe::parseAllowlist).orEmpty()
        val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build()
        val findings = linkedMapOf<String, List<CveProbe.Finding>>()
        components.forEach { component ->
            val body = CveProbe.queryBody(component)
            val response = query(client, body)
            val parsed = CveProbe.parseResponse(response)
            if (parsed.isNotEmpty()) {
                findings["${component.group}:${component.name}:${component.version}"] = parsed
            }
            if (intervalMillis.get() > 0) Thread.sleep(intervalMillis.get())
        }

        val output = report.get().asFile
        output.parentFile?.mkdirs()
        output.writeText(CveProbe.render(components.size, findings, allowlistIds))
        val blocking = CveProbe.blocking(findings, allowlistIds)
        logger.lifecycle(
            "CVE REPORT: ${components.size} component(s) scanned, ${findings.size} vulnerable, " +
                "${blocking.size} blocking -> ${output.path}",
        )
        if (CveProbe.failOn(failOn.get()) && blocking.isNotEmpty()) {
            throw GradleException(
                "GBL-030 — known vulnerabilities in the published dependency set (${blocking.size}):\n" +
                    blocking.joinToString("\n") { "  - $it" } +
                    "\nallowlist: ${allowlist.orNull?.asFile?.path ?: "<none>"}",
            )
        }
    }

    private fun query(
        client: HttpClient,
        body: String,
    ): String {
        val request =
            HttpRequest
                .newBuilder(URI.create("${baseUrl.get().trimEnd('/')}/v1/query"))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() != 200) {
            throw GradleException("scanReleaseCve — OSV answered ${response.statusCode()} for $body")
        }
        return response.body()
    }
}
