package build.workspace

import org.gradle.api.Project

/**
 * CNV-25 (S-111) — registers `verifyCentralPortalCentralized` idempotently on
 * the publishing convention.
 *
 * The guard is **opt-in**: `-PverifyCentralPortalCentralized.enabled=true` both
 * runs the task and wires it to `check`. Without the property the task exists
 * but is skipped, so the rollout cannot turn a consumer red before its local
 * `nmcpSettings` block is removed (same transition as `verifyNoJdbc` /
 * `verifyWorkspaceBomPin`). No new DSL extension is introduced: one boolean
 * property is enough for a guard that needs no per-project tuning.
 */
object CentralPortalCentralizationVerification {

    const val TASK_NAME: String = "verifyCentralPortalCentralized"

    const val ENABLED_PROPERTY: String = "verifyCentralPortalCentralized.enabled"

    fun register(project: Project) {
        if (project.tasks.names.contains(TASK_NAME)) return

        val enabled =
            project.providers
                .gradleProperty(ENABLED_PROPERTY)
                .map { value -> value.toBoolean() }
                .getOrElse(false)
        val projectDirectory = project.layout.projectDirectory

        val verify =
            project.tasks.register(TASK_NAME, VerifyCentralPortalCentralizedTask::class.java) { task ->
                task.group = "verification"
                task.description =
                    "CNV-25 — no local nmcp settings plugin/nmcpSettings/globalProps block in " +
                        "settings.gradle(.kts) (opt-in: -P$ENABLED_PROPERTY=true)"
                task.projectDirectory.set(projectDirectory)
                task.onlyIf { enabled }
            }

        if (enabled) {
            project.tasks.matching { it.name == "check" }.configureEach { checkTask ->
                checkTask.dependsOn(verify)
            }
        }
    }
}
