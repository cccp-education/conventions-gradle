package build.pin

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * EPIC transverse pins BOM (S-110) — Gradle shell around the pure
 * [WorkspaceBomPinAudit].
 *
 * Opt-in: [WorkspaceBomPinVerification] wires it to `check` only when
 * `-PverifyWorkspaceBomPin.enabled=true`; without the property the task is
 * registered but skipped, mirroring the `verifyNoJdbc` transition.
 *
 * Configuration-cache safe: only declared properties are read, never the
 * `Project`.
 */
@DisableCachingByDefault(because = "Static audit of project build scripts and lockfiles; cheap and source-sensitive.")
abstract class VerifyWorkspaceBomPinTask : DefaultTask() {

    @get:Internal
    abstract val projectDirectory: DirectoryProperty

    @get:Input
    abstract val expectedVersion: Property<String>

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun verify() {
        val expected = expectedVersion.orNull?.trim().orEmpty()
        val result = WorkspaceBomPinAudit.auditDirectory(projectDirectory.get().asFile, expected)
        if (!result.ok) {
            val detail = result.findings.joinToString("\n") { "  - " + it.render() }
            throw GradleException(
                "workspace-bom pin audit failed (${result.findings.size} finding(s)):\n" +
                    "$detail\n" +
                    "Use the channel-aware workspaceBomNotation helper or a catalogue version alias; " +
                    "lockfiles must match the expected version.",
            )
        }
        logger.lifecycle(
            "WORKSPACE BOM PIN OK: expected '$expected', ${result.analyzedFiles} file(s) analyzed",
        )
    }
}
