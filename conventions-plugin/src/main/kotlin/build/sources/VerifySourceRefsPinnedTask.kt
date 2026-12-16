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
 * GBL-017 US-1 — fails when `sources.lock.yml` references an unknown alias or a
 * ref that is not pinned (a 40-hex SHA or a `vX.Y.Z` tag).
 *
 * A branch ref would make the integration build depend on when it ran and race
 * with the parallel sessions; it is refused here, at build time.
 */
@DisableCachingByDefault(because = "Static lock audit; cheap and source-sensitive.")
abstract class VerifySourceRefsPinnedTask : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val lock: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val manifest: RegularFileProperty

    @TaskAction
    fun verify() {
        val parsedLock = SourceLock.parse(lock.get().asFile.readText())
        val parsedManifest = SourceManifest.parse(manifest.get().asFile.readText())
        val findings = SourceManifestAudit.auditLock(parsedLock, parsedManifest)
        if (findings.isNotEmpty()) {
            throw GradleException(
                "sources.lock.yml is invalid (${findings.size} finding(s)):\n" +
                    findings.joinToString("\n") { "  - $it" } +
                    "\nOnly a 40-hex commit SHA or a vX.Y.Z tag is accepted (GBL-017 D3).",
            )
        }
        logger.lifecycle("SOURCES LOCK OK: ${parsedLock.refs.size} pinned source(s)")
    }
}
