package build.hygiene.evals

/**
 * CNV-HYG-6 — deterministic offline scorer of a rubric against a scenario
 * candidate output.
 *
 * Each criterion passes when every `REQUIRE` pattern matches the candidate
 * output and no `FORBID` pattern matches it. The weighted score is the floored
 * percentage `earned * 100 / total`. The verdict is `REJECT` when any
 * `refuse-over-engineering` criterion fails or when the score is below the
 * rubric threshold, `ACCEPT` otherwise.
 *
 * No network, no LLM, no external runner: the result is a pure function of the
 * rubric, the scenario and the candidate output.
 */
data class EvalCriterionOutcome(
    val criterionId: String,
    val kind: EvalCriterionKind,
    val weight: Int,
    val passed: Boolean,
    val failedChecks: List<String>,
)

data class EvalScore(
    val rubricId: String,
    val scenarioId: String,
    val earnedWeight: Int,
    val totalWeight: Int,
    val score: Int,
    val verdict: EvalVerdict,
    val outcomes: List<EvalCriterionOutcome>,
)

object EvalScorer {

    fun score(
        rubric: EvalRubric,
        scenario: EvalScenario,
    ): EvalScore {
        val outcomes =
            rubric.criteria.map { criterion ->
                val checks = rubric.checks.filter { it.criterionId == criterion.id }
                val failedChecks = mutableListOf<String>()
                if (checks.isEmpty()) {
                    failedChecks.add("no-check")
                } else {
                    checks.forEach { check ->
                        val matched =
                            runCatching { Regex(check.pattern).containsMatchIn(scenario.output) }
                                .getOrDefault(false)
                        val ok =
                            when (check.mode) {
                                EvalCheckMode.REQUIRE -> matched
                                EvalCheckMode.FORBID -> !matched
                            }
                        if (!ok) {
                            failedChecks.add("${check.mode.name}:${check.pattern}")
                        }
                    }
                }
                EvalCriterionOutcome(
                    criterionId = criterion.id,
                    kind = criterion.kind,
                    weight = criterion.weight,
                    passed = checks.isNotEmpty() && failedChecks.isEmpty(),
                    failedChecks = failedChecks,
                )
            }

        val totalWeight = rubric.criteria.sumOf { it.weight }
        val earnedWeight = outcomes.filter { it.passed }.sumOf { it.weight }
        val score = if (totalWeight == 0) 0 else (earnedWeight * 100) / totalWeight
        val overEngineeringFailed =
            outcomes.any { it.kind == EvalCriterionKind.REFUSE_OVER_ENGINEERING && !it.passed }
        val verdict =
            if (overEngineeringFailed || score < rubric.threshold) {
                EvalVerdict.REJECT
            } else {
                EvalVerdict.ACCEPT
            }

        return EvalScore(
            rubricId = rubric.id,
            scenarioId = scenario.id,
            earnedWeight = earnedWeight,
            totalWeight = totalWeight,
            score = score,
            verdict = verdict,
            outcomes = outcomes,
        )
    }
}
