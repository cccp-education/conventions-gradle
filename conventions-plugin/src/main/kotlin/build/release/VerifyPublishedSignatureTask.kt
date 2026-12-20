package build.release

import build.workspace.PropagationProbe
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.time.Duration
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * GBL-028 US-4 — the **served** `.pom.asc` must verify against the **served**
 * POM with the **pinned** key. A missing or invalid signature, or a signature
 * from another key, fails the train.
 *
 * The POM is the artefact every coordinate publishes (the JAR is covered by the
 * checksum proof, US-3); verifying its signature proves the release was signed
 * by us, not that a `.asc` file merely exists.
 */
@DisableCachingByDefault(because = "Fetches and verifies served signatures; depends on a remote repository and the local keyring.")
abstract class VerifyPublishedSignatureTask : DefaultTask() {

    @get:Optional
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val lock: RegularFileProperty

    @get:Input
    abstract val coordinates: ListProperty<String>

    @get:Input
    abstract val baseUrl: Property<String>

    /** The 40-hex fingerprint we trust (`-Pworkspace.signingKey`). Mandatory. */
    @get:Input
    abstract val pinnedKey: Property<String>

    @get:Input
    abstract val gpgCommand: Property<String>

    @get:Input
    abstract val timeoutSeconds: Property<Long>

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun verify() {
        val pinned = pinnedKey.get().trim()
        if (pinned.isEmpty()) {
            throw GradleException(
                "verifyPublishedSignature — -Pworkspace.signingKey=<40-hex fingerprint> is required: " +
                    "an unpinned signature check proves nothing",
            )
        }
        val explicit = PropagationProbe.parseCoordinates(coordinates.get().joinToString(","))
        val lockFile = lock.orNull?.asFile
        val artifacts =
            when {
                explicit.isNotEmpty() -> explicit
                lockFile != null && lockFile.isFile -> PropagationProbe.parseLock(lockFile.readText())
                else -> throw GradleException("verifyPublishedSignature — no lock and no -Pworkspace.signature.coordinates")
            }
        if (artifacts.isEmpty()) throw GradleException("verifyPublishedSignature — the lock lists no coordinate")

        val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build()
        val base = baseUrl.get()
        val verifier = GpgSignatureVerifier(gpgCommand.get(), Duration.ofSeconds(timeoutSeconds.get()))
        val findings = mutableListOf<String>()
        artifacts.forEach { artifact ->
            val directory = Files.createTempDirectory("cccp-sig-").toFile()
            try {
                val basePath = PropagationProbe.basePath(base, artifact.coordinate)
                val pom = File(directory, "artifact.pom")
                val asc = File(directory, "artifact.pom.asc")
                val pomStatus = download(client, "$basePath.pom", pom)
                val ascStatus = download(client, "$basePath.pom.asc", asc)
                if (pomStatus != 200) {
                    findings += "${artifact.alias}: served POM answered $pomStatus"
                } else if (ascStatus != 200) {
                    findings += "${artifact.alias}: served .pom.asc answered $ascStatus"
                } else {
                    val report = SignatureProbe.parseStatus(verifier.status(pom, asc))
                    SignatureProbe.verdict(report, pinned)?.let { findings += "${artifact.alias}: $it" }
                }
            } finally {
                directory.deleteRecursively()
            }
        }
        if (findings.isNotEmpty()) {
            throw GradleException(
                "GBL-028 — served signatures are not trustworthy (${findings.size} finding(s)):\n" +
                    findings.sorted().joinToString("\n") { "  - $it" },
            )
        }
        logger.lifecycle("SIGNATURE OK: ${artifacts.size} served POM signature(s) valid under the pinned key $pinned")
    }

    private fun download(
        client: HttpClient,
        url: String,
        target: File,
    ): Int =
        runCatching {
            val request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).GET().build()
            val response = client.send(request, HttpResponse.BodyHandlers.ofFile(target.toPath()))
            response.statusCode().also { code -> if (code != 200) target.delete() }
        }.getOrElse { 0 }
}

/**
 * GBL-028 US-4 — the process adapter. `gpg` is the only OpenPGP implementation
 * the release machine already has; the status parsing stays pure
 * ([SignatureProbe]) so the policy is testable without a keyring.
 */
class GpgSignatureVerifier(
    private val command: String,
    private val timeout: Duration,
) : SignatureProbe.SignatureVerifier {

    override fun status(
        artifact: File,
        signature: File,
    ): String {
        val process =
            ProcessBuilder(command, "--batch", "--no-tty", "--status-fd", "1", "--verify", signature.path, artifact.path)
                .redirectErrorStream(true)
                .start()
        val output = process.inputStream.bufferedReader().readText()
        val finished = process.waitFor(timeout.toSeconds(), java.util.concurrent.TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            return "$output\n[GNUPG:] ERRSIG gpg timed out after ${timeout.toSeconds()}s"
        }
        return output
    }
}
