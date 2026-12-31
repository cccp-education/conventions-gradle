package build.guards

/**
 * CNV-20.7 (V3) — `check` overhead budget for the convention guard tasks.
 *
 * The target is at most +5 s of guard work per build. Durations are collected
 * from the `verify*` tasks executed during the build; the verdict is pure so it
 * can be unit-tested without a Gradle runtime.
 */
object CheckOverheadBudget {

    const val MAX_OVERHEAD_MS: Long = 5_000L

    const val ENABLED_PROPERTY: String = "measureCheckOverhead.enabled"

    data class Verdict(
        val totalMs: Long,
        val budgetMs: Long,
        val tasks: Map<String, Long>,
    ) {
        val ok: Boolean get() = totalMs <= budgetMs

        fun render(): String =
            buildString {
                append("CHECK OVERHEAD: ").append(totalMs).append(" ms / budget ").append(budgetMs).append(" ms")
                append(" (").append(if (ok) "OK" else "EXCEEDED").append(")")
                if (tasks.isNotEmpty()) {
                    append(" — ")
                    append(tasks.toSortedMap().entries.joinToString(", ") { (name, ms) -> "$name=${ms}ms" })
                }
            }
    }

    fun evaluate(
        durationsMs: Map<String, Long>,
        budgetMs: Long = MAX_OVERHEAD_MS,
    ): Verdict {
        val sanitized = durationsMs.mapValues { (_, ms) -> ms.coerceAtLeast(0L) }
        return Verdict(
            totalMs = sanitized.values.sum(),
            budgetMs = budgetMs,
            tasks = sanitized,
        )
    }
}
