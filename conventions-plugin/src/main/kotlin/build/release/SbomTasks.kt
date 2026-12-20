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
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * GBL-028 US-5 — writes one CycloneDX SBOM per train artefact, derived from its
 * **served POM**, anchored to the train's `sources.lock.yml` (SHA-256).
 *
 * The POM is downloaded into the staging repo when absent, so the task is
 * runnable on the whole train without a manual `dependency:get` per artefact.
 * Nothing is published in v1 (the SBOM is a train artefact).
 */
@DisableCachingByDefault(because = "Downloads served POMs and writes derived SBOMs; depends on a remote repository.")
abstract class RecordReleaseSbomTask : DefaultTask() {

    @get:Input
    abstract val coordinates: ListProperty<String>

    @get:Optional
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val lock: RegularFileProperty

    @get:Input
    abstract val baseUrl: Property<String>

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourcesLock: RegularFileProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val localRepo: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun record() {
        val artifacts = resolve(coordinates.get(), lock.orNull?.asFile)
        val provenance = LocalChecksums.sha256(sourcesLock.get().asFile)
        val output = outputDirectory.get().asFile
        output.mkdirs()
        val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build()
        val base = baseUrl.get()
        artifacts.forEach { artifact ->
            val pom = stagedPom(artifact.coordinate, client, base)
            val bom = Sbom.parsePom(pom.readText())
            File(output, "${artifact.alias}.cdx.json").writeText(Sbom.render(bom, provenance))
        }
        logger.lifecycle(
            "SBOM OK: ${artifacts.size} artefact(s) -> ${output.path} (provenance sources.lock.yml $provenance)",
        )
    }

    private fun stagedPom(
        coordinate: String,
        client: HttpClient,
        baseUrl: String,
    ): File {
        val parts = coordinate.split(":")
        val directory =
            File(
                File(File(localRepo.get().asFile, parts[0].replace('.', '/')), parts[1]),
                parts[2],
            )
        val pom = File(directory, "${parts[1]}-${parts[2]}.pom")
        if (pom.isFile) return pom
        directory.mkdirs()
        val url = PropagationProbe.basePath(baseUrl, coordinate) + ".pom"
        val request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).GET().build()
        val status = client.send(request, HttpResponse.BodyHandlers.ofString())
        if (status.statusCode() != 200) {
            throw GradleException("recordReleaseSbom — served POM for '$coordinate' answered ${status.statusCode()}")
        }
        pom.writeText(status.body())
        return pom
    }

    private fun resolve(
        explicit: List<String>,
        lockFile: File?,
    ): List<PropagationProbe.Artifact> {
        val parsed = PropagationProbe.parseCoordinates(explicit.joinToString(","))
        return when {
            parsed.isNotEmpty() -> parsed
            lockFile != null && lockFile.isFile -> PropagationProbe.parseLock(lockFile.readText())
            else -> throw GradleException("recordReleaseSbom — no -Pworkspace.sbom.coordinates and no train lock")
        }.also { if (it.isEmpty()) throw GradleException("recordReleaseSbom — the lock lists no coordinate") }
    }
}

/**
 * GBL-028 US-5 — the SBOM must equal its POM (components) and carry the train
 * provenance. A drifted SBOM is a red train.
 */
@DisableCachingByDefault(because = "Compares generated SBOMs to served POMs; cheap and always evaluated.")
abstract class VerifyReleaseSbomTask : DefaultTask() {

    @get:Input
    abstract val coordinates: ListProperty<String>

    @get:Optional
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val lock: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourcesLock: RegularFileProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val localRepo: DirectoryProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sbomDirectory: DirectoryProperty

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun verify() {
        val explicit = PropagationProbe.parseCoordinates(coordinates.get().joinToString(","))
        val lockFile = lock.orNull?.asFile
        val artifacts =
            when {
                explicit.isNotEmpty() -> explicit
                lockFile != null && lockFile.isFile -> PropagationProbe.parseLock(lockFile.readText())
                else -> throw GradleException("verifyReleaseSbom — no -Pworkspace.sbom.coordinates and no train lock")
            }
        if (artifacts.isEmpty()) throw GradleException("verifyReleaseSbom — the lock lists no coordinate")
        val provenance = LocalChecksums.sha256(sourcesLock.get().asFile)
        val sboms = sbomDirectory.get().asFile
        val findings = mutableListOf<String>()
        artifacts.forEach { artifact ->
            val pom = pomOf(artifact.coordinate)
            val sbom = File(sboms, "${artifact.alias}.cdx.json")
            when {
                !pom.isFile -> findings += "${artifact.alias}: no staged POM at ${pom.path} (run recordReleaseSbom)"
                !sbom.isFile -> findings += "${artifact.alias}: no SBOM at ${sbom.path}"
                else ->
                    Sbom.verify(Sbom.parsePom(pom.readText()), sbom.readText(), provenance)
                        .forEach { findings += "${artifact.alias}: $it" }
            }
        }
        if (findings.isNotEmpty()) {
            throw GradleException(
                "GBL-028 — SBOMs do not match their POMs (${findings.size} finding(s)):\n" +
                    findings.sorted().joinToString("\n") { "  - $it" },
            )
        }
        logger.lifecycle("SBOM MATCH OK: ${artifacts.size} SBOM(s) equal their POM components with provenance")
    }

    private fun pomOf(coordinate: String): File {
        val parts = coordinate.split(":")
        return File(
            File(File(localRepo.get().asFile, parts[0].replace('.', '/')), parts[1]),
            "${parts[2]}/${parts[1]}-${parts[2]}.pom",
        )
    }
}
