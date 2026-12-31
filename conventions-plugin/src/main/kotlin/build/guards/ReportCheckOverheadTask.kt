package build.guards

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * CNV-20.7 (V3) — `check` finalizer that reports the guard overhead against
 * [CheckOverheadBudget.MAX_OVERHEAD_MS]. Fails when the budget is exceeded.
 */
@DisableCachingByDefault(because = "Reports the measured guard overhead of the current build.")
abstract class ReportCheckOverheadTask : DefaultTask() {

    @get:Input
    abstract val durations: MapProperty<String, Long>

    @get:Input
    abstract val budgetMs: Property<Long>

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun report() {
        val verdict = CheckOverheadBudget.evaluate(durations.getOrElse(emptyMap()), budgetMs.get())
        logger.lifecycle(verdict.render())
        if (!verdict.ok) {
            throw GradleException(
                "guard overhead budget exceeded: ${verdict.totalMs} ms > ${verdict.budgetMs} ms",
            )
        }
    }
}
