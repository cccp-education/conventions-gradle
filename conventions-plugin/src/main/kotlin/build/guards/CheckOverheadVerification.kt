package build.guards

import org.gradle.api.Action
import org.gradle.api.Project
import org.gradle.api.Task

/**
 * CNV-20.7 (V3) — instruments the `verify*` guard tasks and registers the
 * `reportCheckOverhead` finalizer of `check`.
 *
 * Opt-in via `-PmeasureCheckOverhead.enabled=true` (default false): without the
 * property the report task is skipped and no finalizer work affects `check`.
 */
object CheckOverheadVerification {

    const val TASK_NAME: String = "reportCheckOverhead"

    fun register(project: Project) {
        if (project.tasks.names.contains(TASK_NAME)) return

        val serviceProvider =
            project.gradle.sharedServices.registerIfAbsent(
                "cccpGuardOverhead",
                GuardOverheadService::class.java,
            ) {}

        project.tasks.matching { task -> task.name.startsWith("verify") }.configureEach { task ->
            task.doFirst(
                object : Action<Task> {
                    override fun execute(target: Task) {
                        serviceProvider.get().started(target.name)
                    }
                },
            )
            task.doLast(
                object : Action<Task> {
                    override fun execute(target: Task) {
                        serviceProvider.get().finished(target.name)
                    }
                },
            )
        }

        val enabled =
            project.providers
                .gradleProperty(CheckOverheadBudget.ENABLED_PROPERTY)
                .map { value -> value.toBoolean() }
                .getOrElse(false)

        val report =
            project.tasks.register(TASK_NAME, ReportCheckOverheadTask::class.java) { task ->
                task.group = "verification"
                task.description =
                    "CNV-20.7 — reports guard overhead of `check` (budget " +
                        "${CheckOverheadBudget.MAX_OVERHEAD_MS} ms, opt-in: " +
                        "-P${CheckOverheadBudget.ENABLED_PROPERTY}=true)"
                task.durations.set(serviceProvider.map { service -> service.durationsMs() })
                task.budgetMs.set(CheckOverheadBudget.MAX_OVERHEAD_MS)
                task.onlyIf { enabled }
            }

        if (enabled) {
            project.tasks.matching { task -> task.name == "check" }.configureEach { checkTask ->
                checkTask.finalizedBy(report)
            }
        }
    }
}
