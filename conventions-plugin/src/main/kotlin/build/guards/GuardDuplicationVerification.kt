package build.guards

import org.gradle.api.Project

/**
 * CNV-20.7 (V3) — registers `verifyNoGuardDuplication` idempotently.
 *
 * The guard is opt-in via `-PverifyNoGuardDuplication.enabled=true`: without the
 * property the task exists but is skipped, so the rollout cannot turn a
 * consumer red before its local guard copy is removed (same transition as
 * `verifyNoJdbc` / `verifyWorkspaceBomPin`).
 */
object GuardDuplicationVerification {

    const val TASK_NAME: String = "verifyNoGuardDuplication"

    const val ENABLED_PROPERTY: String = "verifyNoGuardDuplication.enabled"

    fun register(project: Project) {
        if (project.tasks.names.contains(TASK_NAME)) return

        val enabled =
            project.providers
                .gradleProperty(ENABLED_PROPERTY)
                .map { value -> value.toBoolean() }
                .getOrElse(false)
        val projectDirectory = project.layout.projectDirectory

        val verify =
            project.tasks.register(TASK_NAME, VerifyNoGuardDuplicationTask::class.java) { task ->
                task.group = "verification"
                task.description =
                    "CNV-20.7 — no local copy of a convention guard " +
                        "(opt-in: -P$ENABLED_PROPERTY=true)"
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
