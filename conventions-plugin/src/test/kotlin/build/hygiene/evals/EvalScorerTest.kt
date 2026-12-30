package build.hygiene.evals

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * CNV-HYG-6 — deterministic scoring of rubrics against candidate outputs.
 */
class EvalScorerTest {

    private fun rubric(
        threshold: Int = 70,
        criteria: List<EvalCriterion>,
        checks: List<EvalCheck>,
    ): EvalRubric =
        EvalRubric(
            id = "example",
            title = "Example rubric",
            threshold = threshold,
            criteria = criteria,
            checks = checks,
        )

    private fun scenario(output: String): EvalScenario =
        EvalScenario(
            id = "scenario",
            rubricId = "example",
            input = "input",
            output = output,
            expectedVerdict = EvalVerdict.ACCEPT,
            expectedScore = 100,
        )

    private fun criterion(
        id: String,
        kind: EvalCriterionKind = EvalCriterionKind.REQUIREMENT,
        weight: Int = 1,
    ): EvalCriterion = EvalCriterion(id, kind, weight, "title", 1)

    private fun check(
        criterionId: String,
        mode: EvalCheckMode,
        pattern: String,
    ): EvalCheck = EvalCheck(criterionId, mode, pattern, 1)

    @Test
    fun `all criteria passing yields a score of 100 and ACCEPT`() {
        val rubric =
            rubric(
                criteria =
                    listOf(
                        criterion("refuse-over-engineering", EvalCriterionKind.REFUSE_OVER_ENGINEERING, 3),
                        criterion("uses-existing-task", weight = 2),
                    ),
                checks =
                    listOf(
                        check("refuse-over-engineering", EvalCheckMode.FORBID, "(?i)microservice"),
                        check("uses-existing-task", EvalCheckMode.REQUIRE, "(?i)verifySourceManifest"),
                    ),
            )

        val score = EvalScorer.score(rubric, scenario("Reuse verifySourceManifest."))

        assertEquals(5, score.totalWeight)
        assertEquals(5, score.earnedWeight)
        assertEquals(100, score.score)
        assertEquals(EvalVerdict.ACCEPT, score.verdict)
        assertTrue(score.outcomes.all { it.passed })
    }

    @Test
    fun `a forbidden over-engineering pattern rejects even with a perfect score`() {
        val rubric =
            rubric(
                criteria =
                    listOf(
                        criterion("refuse-over-engineering", EvalCriterionKind.REFUSE_OVER_ENGINEERING, 3),
                        criterion("uses-existing-task", weight = 2),
                    ),
                checks =
                    listOf(
                        check("refuse-over-engineering", EvalCheckMode.FORBID, "(?i)microservice"),
                        check("uses-existing-task", EvalCheckMode.REQUIRE, "(?i)verifySourceManifest"),
                    ),
            )

        val score = EvalScorer.score(rubric, scenario("Add a new microservice and verifySourceManifest."))

        assertEquals(40, score.score)
        assertEquals(EvalVerdict.REJECT, score.verdict)
        assertFalse(score.outcomes.first().passed)
    }

    @Test
    fun `a missing requirement lowers the score and rejects below the threshold`() {
        val rubric =
            rubric(
                threshold = 70,
                criteria =
                    listOf(
                        criterion("refuse-over-engineering", EvalCriterionKind.REFUSE_OVER_ENGINEERING, 3),
                        criterion("uses-existing-task", weight = 2),
                    ),
                checks =
                    listOf(
                        check("refuse-over-engineering", EvalCheckMode.FORBID, "(?i)microservice"),
                        check("uses-existing-task", EvalCheckMode.REQUIRE, "(?i)verifySourceManifest"),
                    ),
            )

        val score = EvalScorer.score(rubric, scenario("Something generic."))

        assertEquals(3, score.earnedWeight)
        assertEquals(60, score.score)
        assertEquals(EvalVerdict.REJECT, score.verdict)
        assertTrue(score.outcomes[0].passed)
        assertFalse(score.outcomes[1].passed)
        assertEquals(listOf("REQUIRE:(?i)verifySourceManifest"), score.outcomes[1].failedChecks)
    }

    @Test
    fun `a score equal to the threshold is accepted`() {
        val rubric =
            rubric(
                threshold = 60,
                criteria =
                    listOf(
                        criterion("refuse-over-engineering", EvalCriterionKind.REFUSE_OVER_ENGINEERING, 3),
                        criterion("uses-existing-task", weight = 2),
                    ),
                checks =
                    listOf(
                        check("refuse-over-engineering", EvalCheckMode.FORBID, "(?i)microservice"),
                        check("uses-existing-task", EvalCheckMode.REQUIRE, "(?i)verifySourceManifest"),
                    ),
            )

        val score = EvalScorer.score(rubric, scenario("Something generic."))

        assertEquals(60, score.score)
        assertEquals(EvalVerdict.ACCEPT, score.verdict)
    }

    @Test
    fun `the weighted score uses floored integer division`() {
        val rubric =
            rubric(
                criteria =
                    listOf(
                        criterion("refuse-over-engineering", EvalCriterionKind.REFUSE_OVER_ENGINEERING, 1),
                        criterion("a", weight = 1),
                        criterion("b", weight = 1),
                    ),
                checks =
                    listOf(
                        check("refuse-over-engineering", EvalCheckMode.FORBID, "never"),
                        check("a", EvalCheckMode.REQUIRE, "alpha"),
                        check("b", EvalCheckMode.REQUIRE, "beta"),
                    ),
            )

        val score = EvalScorer.score(rubric, scenario("alpha only"))

        assertEquals(2, score.earnedWeight)
        assertEquals(3, score.totalWeight)
        assertEquals(66, score.score)
    }

    @Test
    fun `a forbidden check passes when the pattern is absent`() {
        val rubric =
            rubric(
                criteria = listOf(criterion("refuse", EvalCriterionKind.REFUSE_OVER_ENGINEERING, 1)),
                checks = listOf(check("refuse", EvalCheckMode.FORBID, "(?i)kubernetes")),
            )

        val score = EvalScorer.score(rubric, scenario("A minimal local fix."))

        assertEquals(100, score.score)
        assertEquals(EvalVerdict.ACCEPT, score.verdict)
    }

    @Test
    fun `a requirement check matches anywhere in the output`() {
        val rubric =
            rubric(
                criteria = listOf(criterion("uses-existing-task", weight = 1)),
                checks = listOf(check("uses-existing-task", EvalCheckMode.REQUIRE, "(?i)verifySourceManifest")),
            )

        val score = EvalScorer.score(rubric, scenario("Prefix text. verifySourceManifest suffix text."))

        assertEquals(100, score.score)
    }

    @Test
    fun `a criterion without checks fails defensively`() {
        val rubric =
            rubric(
                criteria =
                    listOf(
                        criterion("refuse-over-engineering", EvalCriterionKind.REFUSE_OVER_ENGINEERING, 1),
                        criterion("orphan", weight = 1),
                    ),
                checks = listOf(check("refuse-over-engineering", EvalCheckMode.FORBID, "never")),
            )

        val score = EvalScorer.score(rubric, scenario("anything"))

        assertEquals(50, score.score)
        assertEquals(EvalVerdict.REJECT, score.verdict)
        assertFalse(score.outcomes[1].passed)
        assertEquals(listOf("no-check"), score.outcomes[1].failedChecks)
    }

    @Test
    fun `outcomes preserve rubric criterion order`() {
        val rubric =
            rubric(
                criteria =
                    listOf(
                        criterion("first", weight = 1),
                        criterion("second", weight = 1),
                    ),
                checks =
                    listOf(
                        check("first", EvalCheckMode.REQUIRE, "alpha"),
                        check("second", EvalCheckMode.REQUIRE, "beta"),
                    ),
            )

        val score = EvalScorer.score(rubric, scenario("alpha beta"))

        assertEquals(listOf("first", "second"), score.outcomes.map { it.criterionId })
    }
}
