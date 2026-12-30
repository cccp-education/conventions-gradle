package build.workspace

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * CNV-25 (S-111) — Gradle shell around the pure
 * [CentralPortalSettingsAudit].
 *
 * Opt-in: [CentralPortalCentralizationVerification] wires it to `check` only
 * when `-PverifyCentralPortalCentralized.enabled=true`; without the property the
 * task is registered but skipped, so no consumer turns red before it migrates
 * its local `nmcpSettings` block.
 *
 * Configuration-cache safe: only the declared directory property is read, never
 * the `Project`.
 */
@DisableCachingByDefault(because = "Static audit of settings build scripts; cheap and source-sensitive.")
abstract class VerifyCentralPortalCentralizedTask : DefaultTask() {

    @get:Internal
    abstract val projectDirectory: DirectoryProperty

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun verify() {
        val result = CentralPortalSettingsAudit.auditDirectory(projectDirectory.get().asFile)
        if (!result.ok) {
            val detail = result.findings.joinToString("\n") { "  - " + it.render() }
            throw GradleException(
                "Central Portal centralization audit failed (${result.findings.size} finding(s)):\n" +
                    "$detail\n" +
                    "Remove the local nmcp settings plugin/nmcpSettings/globalProps block: " +
                    "education.cccp.build.workspace applies and configures nmcp by default " +
                    "(optional overrides in workspaceConventions).",
            )
        }
        logger.lifecycle(
            "CENTRAL PORTAL CENTRALIZATION OK: ${result.analyzedFiles} settings file(s) analyzed",
        )
    }
}
