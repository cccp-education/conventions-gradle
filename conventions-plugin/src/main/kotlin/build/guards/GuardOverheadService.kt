package build.guards

import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters
import java.util.concurrent.ConcurrentHashMap

/**
 * CNV-20.7 (V3) — shared timer for the `verify*` guard tasks of one build.
 *
 * Guard tasks call [started] in `doFirst` and [finished] in `doLast`; the
 * `reportCheckOverhead` finalizer reads [durationsMs] and compares the total
 * with [CheckOverheadBudget.MAX_OVERHEAD_MS].
 */
abstract class GuardOverheadService : BuildService<BuildServiceParameters.None> {

    private val startedAt = ConcurrentHashMap<String, Long>()
    private val finishedAt = ConcurrentHashMap<String, Long>()

    fun started(task: String) {
        startedAt[task] = System.nanoTime()
    }

    fun finished(task: String) {
        finishedAt[task] = System.nanoTime()
    }

    fun durationsMs(): Map<String, Long> =
        finishedAt.mapValues { (task, end) ->
            val start = startedAt[task] ?: end
            ((end - start) / 1_000_000L).coerceAtLeast(0L)
        }
}
