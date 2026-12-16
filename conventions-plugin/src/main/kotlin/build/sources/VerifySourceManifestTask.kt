package build.sources

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * GBL-017 US-1 — fails when `sources.yml` is not a valid provenance manifest or
 * drifts from the version catalogue.
 *
 * The audit is static and deterministic (see [SourceManifestAudit]); the
 * catalogue is read from this project only, never from a neighbour's working tree
 * (D5-RACE). Cheap, so it can run on every `check`.
 */
@DisableCachingByDefault(because = "Static manifest audit; cheap and source-sensitive.")
abstract class VerifySourceManifestTask : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val manifest: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val catalogue: RegularFileProperty

    @TaskAction
    fun verify() {
        val parsed = SourceManifest.parse(manifest.get().asFile.readText())
        val findings =
            SourceManifestAudit.auditManifest(
                parsed,
                SourceManifestAudit.internalAliasesFromCatalogue(catalogue.get().asFile.readText()),
            )
        if (findings.isNotEmpty()) {
            throw GradleException(
                "sources.yml is invalid or drifted from the catalogue (${findings.size} finding(s)):\n" +
                    findings.joinToString("\n") { "  - $it" } +
                    "\nThe manifest carries provenance only (group, name, layer, repo, subdir, mode); " +
                    "versions belong to gradle/libs.versions.toml. See GBL-017 D2.",
            )
        }
        logger.lifecycle("SOURCES OK: ${parsed.entries.size} internal artefacts")
    }
}
