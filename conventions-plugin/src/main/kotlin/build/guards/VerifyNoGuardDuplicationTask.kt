package build.guards

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * CNV-20.7 (V3) — Gradle shell around [GuardDuplicationAudit].
 *
 * Opt-in: [GuardDuplicationVerification] wires it to `check` only when
 * `-PverifyNoGuardDuplication.enabled=true`; without the property the task is
 * registered but skipped (transition: consumers still carrying a local copy
 * are not broken before the copy is removed).
 */
@DisableCachingByDefault(because = "Static audit of project Kotlin sources; cheap and source-sensitive.")
abstract class VerifyNoGuardDuplicationTask : DefaultTask() {

    @get:Internal
    abstract val projectDirectory: DirectoryProperty

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun verify() {
        val findings = GuardDuplicationAudit.auditDirectory(projectDirectory.get().asFile)
        if (findings.isNotEmpty()) {
            val detail =
                findings.joinToString("\n") { finding ->
                    "  - ${finding.file}:${finding.line} [${finding.code}] ${finding.message}"
                }
            throw GradleException(
                "guard duplication audit failed (${findings.size} finding(s)):\n$detail",
            )
        }
        logger.lifecycle("GUARD DUPLICATION OK: no local guard copy detected")
    }
}
