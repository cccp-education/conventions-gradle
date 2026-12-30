package build.hygiene.evals

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * CNV-HYG-6 — cross-fixture validation, deterministic re-scoring and findings.
 */
class EvalsValidatorTest {

    private fun rubricFile(
        id: String = "example",
        includeOverEngineering: Boolean = true,
        extraCriteria: List<String> = emptyList(),
        path: String = ".evals/rubrics/$id.rubric",
    ): EvalFixtureFile {
        val lines =
            buildList {
                add("schemaVersion=1")
                add("id=$id")
                add("title=Example rubric")
                add("threshold=70")
                if (includeOverEngineering) {
                    add("CRITERION\trefuse-over-engineering\trefuse-over-engineering\t3\tRefuse over-engineering")
                    add("CHECK\trefuse-over-engineering\tFORBID\t(?i)\\b(microservice)\\b")
                }
                add("CRITERION\tuses-existing-task\trequirement\t2\tReuse the existing task")
                add("CHECK\tuses-existing-task\tREQUIRE\t(?i)\\bverifySourceManifest\\b")
                addAll(extraCriteria)
            }.joinToString("\n")
        return EvalFixtureFile(path, lines)
    }

    private fun scenarioFile(
        id: String = "minimal-fix",
        rubric: String = "example",
        verdict: String = "ACCEPT",
        score: String = "100",
        output: String = "Reuse verifySourceManifest and add a focused test.",
        path: String = ".evals/scenarios/$id.scenario",
    ): EvalFixtureFile {
        val content =
            listOf(
                "schemaVersion=1",
                "id=$id",
                "rubric=$rubric",
                "expectedVerdict=$verdict",
                "expectedScore=$score",
                "input<<",
                "Fix the guard.",
                ">>",
                "output<<",
                output,
                ">>",
            ).joinToString("\n")
        return EvalFixtureFile(path, content)
    }

    @Test
    fun `a valid fixture set has no findings`() {
        val result = EvalsValidator.validate(listOf(rubricFile()), listOf(scenarioFile()))

        assertFalse(result.hasErrors)
        assertTrue(result.findings.isEmpty(), result.findings.toString())
        assertEquals(1, result.rubricFiles)
        assertEquals(1, result.scenarioFiles)
    }

    @Test
    fun `a missing over-engineering criterion is an error by default`() {
        val result =
            EvalsValidator.validate(
                rubrics = listOf(rubricFile(includeOverEngineering = false)),
                scenarios = listOf(scenarioFile(score = "100")),
            )

        assertTrue(result.hasErrors)
        val finding = result.findings.single { it.code == "missing-over-engineering-criterion" }
        assertEquals(EvalSeverity.ERROR, finding.severity)
        assertTrue(finding.message.contains("example"), finding.message)
    }

    @Test
    fun `the over-engineering criterion can be disabled explicitly`() {
        val result =
            EvalsValidator.validate(
                rubrics = listOf(rubricFile(includeOverEngineering = false)),
                scenarios = listOf(scenarioFile()),
                requireOverEngineeringCriterion = false,
            )

        assertFalse(result.hasErrors)
        assertTrue(result.findings.isEmpty(), result.findings.toString())
    }

    @Test
    fun `a criterion without a check is an error and scoring is skipped`() {
        val rubric =
            rubricFile(
                extraCriteria = listOf("CRITERION\torphan\trequirement\t1\tOrphan"),
                path = ".evals/rubrics/example.rubric",
            )

        val result = EvalsValidator.validate(listOf(rubric), listOf(scenarioFile()))

        assertTrue(result.hasErrors)
        val finding = result.findings.single { it.code == "criterion-without-check" }
        assertEquals(9, finding.line)
        assertTrue(result.findings.none { it.code == "score-mismatch" })
    }

    @Test
    fun `a duplicate rubric id across files is an error`() {
        val result =
            EvalsValidator.validate(
                rubrics =
                    listOf(
                        rubricFile(path = ".evals/rubrics/a.rubric"),
                        rubricFile(path = ".evals/rubrics/b.rubric"),
                    ),
                scenarios = listOf(scenarioFile()),
            )

        val finding = result.findings.single { it.code == "duplicate-rubric" }
        assertEquals(EvalSeverity.ERROR, finding.severity)
        assertEquals(".evals/rubrics/b.rubric", finding.file)
        assertTrue(finding.message.contains("a.rubric"), finding.message)
    }

    @Test
    fun `a duplicate scenario id across files is an error`() {
        val result =
            EvalsValidator.validate(
                rubrics = listOf(rubricFile()),
                scenarios =
                    listOf(
                        scenarioFile(path = ".evals/scenarios/a.scenario"),
                        scenarioFile(path = ".evals/scenarios/b.scenario"),
                    ),
            )

        val finding = result.findings.single { it.code == "duplicate-scenario" }
        assertEquals(".evals/scenarios/b.scenario", finding.file)
        assertTrue(finding.message.contains("a.scenario"), finding.message)
    }

    @Test
    fun `a scenario referencing an unknown rubric is an error`() {
        val result =
            EvalsValidator.validate(
                rubrics = listOf(rubricFile()),
                scenarios = listOf(scenarioFile(rubric = "missing")),
            )

        assertTrue(result.hasErrors)
        val finding = result.findings.single { it.code == "unknown-rubric" }
        assertTrue(finding.message.contains("missing"), finding.message)
    }

    @Test
    fun `a rubric without any scenario is a non-blocking warning`() {
        val result = EvalsValidator.validate(listOf(rubricFile()), emptyList())

        assertFalse(result.hasErrors)
        val finding = result.findings.single { it.code == "rubric-without-scenario" }
        assertEquals(EvalSeverity.WARNING, finding.severity)
        assertEquals(".evals/rubrics/example.rubric", finding.file)
        assertEquals(1, result.warnings.size)
    }

    @Test
    fun `a scenario score mismatch is an error with expected and computed values`() {
        val result =
            EvalsValidator.validate(
                rubrics = listOf(rubricFile()),
                scenarios = listOf(scenarioFile(score = "50")),
            )

        val finding = result.findings.single { it.code == "score-mismatch" }
        assertTrue(finding.message.contains("50"), finding.message)
        assertTrue(finding.message.contains("100"), finding.message)
        assertTrue(finding.message.contains("5/5"), finding.message)
    }

    @Test
    fun `a scenario verdict mismatch is an error`() {
        val result =
            EvalsValidator.validate(
                rubrics = listOf(rubricFile()),
                scenarios = listOf(scenarioFile(verdict = "REJECT", score = "100")),
            )

        val finding = result.findings.single { it.code == "verdict-mismatch" }
        assertEquals(EvalSeverity.ERROR, finding.severity)
        assertTrue(finding.message.contains("REJECT"), finding.message)
        assertTrue(finding.message.contains("ACCEPT"), finding.message)
    }

    @Test
    fun `an over-engineered candidate rejects and matches the golden expectation`() {
        val result =
            EvalsValidator.validate(
                rubrics = listOf(rubricFile()),
                scenarios =
                    listOf(
                        scenarioFile(
                            id = "over-engineered",
                            verdict = "REJECT",
                            score = "40",
                            output = "Spin up a new microservice instead of verifySourceManifest.",
                        ),
                    ),
            )

        assertFalse(result.hasErrors)
        assertTrue(result.findings.isEmpty(), result.findings.toString())
    }

    @Test
    fun `parse errors are propagated with their file and line`() {
        val badRubric = EvalFixtureFile(".evals/rubrics/bad.rubric", "schemaVersion=1\nid=bad\nnonsense")

        val result = EvalsValidator.validate(listOf(badRubric), emptyList())

        assertTrue(result.hasErrors)
        val finding = result.findings.first { it.code == "unknown-line" }
        assertEquals(".evals/rubrics/bad.rubric", finding.file)
        assertEquals(3, finding.line)
    }

    @Test
    fun `an invalid rubric skips scoring of referencing scenarios`() {
        val invalidRubric =
            EvalFixtureFile(
                ".evals/rubrics/example.rubric",
                listOf(
                    "schemaVersion=1",
                    "id=example",
                    "title=Example rubric",
                    "CRITERION\trefuse-over-engineering\trefuse-over-engineering\t3\tRefuse over-engineering",
                    "CHECK\trefuse-over-engineering\tFORBID\t(",
                ).joinToString("\n"),
            )

        val result = EvalsValidator.validate(listOf(invalidRubric), listOf(scenarioFile()))

        assertTrue(result.hasErrors)
        assertTrue(result.findings.any { it.code == "invalid-pattern" })
        assertTrue(result.findings.none { it.code == "score-mismatch" })
    }

    @Test
    fun `an empty fixture set is valid`() {
        val result = EvalsValidator.validate(emptyList(), emptyList())

        assertFalse(result.hasErrors)
        assertTrue(result.findings.isEmpty())
        assertEquals(0, result.rubricFiles)
        assertEquals(0, result.scenarioFiles)
    }

    @Test
    fun `findings are sorted deterministically by file then line then code`() {
        val result =
            EvalsValidator.validate(
                rubrics =
                    listOf(
                        rubricFile(id = "zeta", path = ".evals/rubrics/zeta.rubric"),
                        EvalFixtureFile(".evals/rubrics/alpha.rubric", "schemaVersion=1\nid=alpha\nnonsense"),
                    ),
                scenarios = listOf(scenarioFile(rubric = "zeta", id = "s1", path = ".evals/scenarios/s1.scenario")),
            )

        val files = result.findings.map { it.file }
        assertEquals(files.sorted(), files)
        val rendered = result.findings.map { it.render() }
        assertTrue(rendered.first().startsWith(".evals/rubrics/alpha.rubric "), rendered.first())
    }
}
