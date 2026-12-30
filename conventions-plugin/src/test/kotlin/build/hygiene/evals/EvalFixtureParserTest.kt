package build.hygiene.evals

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * CNV-HYG-6 — fixtures of the strict eval fixture parsers.
 */
class EvalFixtureParserTest {

    private fun validRubric(
        threshold: String? = "70",
        extraLines: List<String> = emptyList(),
    ): String =
        buildList {
            add("schemaVersion=1")
            add("id=example")
            add("title=Example rubric")
            if (threshold != null) add("threshold=$threshold")
            add("CRITERION\trefuse-over-engineering\trefuse-over-engineering\t3\tRefuse over-engineering")
            add("CHECK\trefuse-over-engineering\tFORBID\t(?i)\\b(microservice)\\b")
            add("CRITERION\tuses-existing-task\trequirement\t2\tReuse the existing task")
            add("CHECK\tuses-existing-task\tREQUIRE\t(?i)\\bverifySourceManifest\\b")
            addAll(extraLines)
        }.joinToString("\n")

    private fun validScenario(
        verdict: String = "ACCEPT",
        score: String = "100",
        output: String = "Reuse verifySourceManifest and add a focused test.",
    ): String =
        listOf(
            "schemaVersion=1",
            "id=minimal-fix",
            "rubric=example",
            "expectedVerdict=$verdict",
            "expectedScore=$score",
            "input<<",
            "Fix the guard.",
            ">>",
            "output<<",
            output,
            ">>",
        ).joinToString("\n")

    @Test
    fun `a valid rubric parses criteria checks and threshold`() {
        val parsed = EvalFixtureParser.parseRubric(".evals/rubrics/example.rubric", validRubric())

        assertTrue(parsed.findings.isEmpty(), parsed.findings.toString())
        val rubric = assertNotNull(parsed.rubric)
        assertEquals("example", rubric.id)
        assertEquals("Example rubric", rubric.title)
        assertEquals(70, rubric.threshold)
        assertEquals(2, rubric.criteria.size)
        assertEquals(EvalCriterionKind.REFUSE_OVER_ENGINEERING, rubric.criteria[0].kind)
        assertEquals(EvalCheckMode.FORBID, rubric.checks[0].mode)
        assertEquals(EvalCheckMode.REQUIRE, rubric.checks[1].mode)
    }

    @Test
    fun `the threshold defaults to 60 when omitted`() {
        val parsed = EvalFixtureParser.parseRubric(".evals/rubrics/example.rubric", validRubric(threshold = null))

        assertTrue(parsed.findings.isEmpty(), parsed.findings.toString())
        assertEquals(60, assertNotNull(parsed.rubric).threshold)
    }

    @Test
    fun `comments and blank lines are ignored`() {
        val content = "# header comment\n\n${validRubric()}\n# trailing comment\n"

        val parsed = EvalFixtureParser.parseRubric(".evals/rubrics/example.rubric", content)

        assertTrue(parsed.findings.isEmpty(), parsed.findings.toString())
        assertNotNull(parsed.rubric)
    }

    @Test
    fun `a missing schema version is reported`() {
        val content = validRubric().removePrefix("schemaVersion=1\n")

        val parsed = EvalFixtureParser.parseRubric(".evals/rubrics/example.rubric", content)

        assertNull(parsed.rubric)
        val finding = parsed.findings.single { it.code == "missing-schema-version" }
        assertEquals(EvalSeverity.ERROR, finding.severity)
        assertEquals(".evals/rubrics/example.rubric", finding.file)
    }

    @Test
    fun `an unsupported schema version is reported`() {
        val content = validRubric().replaceFirst("schemaVersion=1", "schemaVersion=2")

        val parsed = EvalFixtureParser.parseRubric(".evals/rubrics/example.rubric", content)

        assertNull(parsed.rubric)
        assertTrue(parsed.findings.any { it.code == "unsupported-schema-version" })
    }

    @Test
    fun `a missing id and title are reported`() {
        val content =
            listOf(
                "schemaVersion=1",
                "CRITERION\trefuse-over-engineering\trefuse-over-engineering\t3\tRefuse over-engineering",
                "CHECK\trefuse-over-engineering\tFORBID\tmicroservice",
            ).joinToString("\n")

        val parsed = EvalFixtureParser.parseRubric(".evals/rubrics/example.rubric", content)

        assertNull(parsed.rubric)
        assertTrue(parsed.findings.any { it.code == "missing-id" })
        assertTrue(parsed.findings.any { it.code == "missing-title" })
    }

    @Test
    fun `an out of range threshold is reported and falls back to default`() {
        val parsed = EvalFixtureParser.parseRubric(".evals/rubrics/example.rubric", validRubric(threshold = "101"))

        val finding = parsed.findings.single { it.code == "invalid-threshold" }
        assertTrue(finding.message.contains("101"), finding.message)
        assertEquals(60, assertNotNull(parsed.rubric).threshold)
    }

    @Test
    fun `a malformed criterion line is reported with its line`() {
        val parsed =
            EvalFixtureParser.parseRubric(
                ".evals/rubrics/example.rubric",
                validRubric(extraLines = listOf("CRITERION\ttoo-few\tfields")),
            )

        val finding = parsed.findings.single { it.code == "malformed-criterion" }
        assertEquals(9, finding.line)
    }

    @Test
    fun `an unknown criterion kind is reported`() {
        val parsed =
            EvalFixtureParser.parseRubric(
                ".evals/rubrics/example.rubric",
                validRubric(extraLines = listOf("CRITERION\tx\tmystery\t1\tMystery")),
            )

        val finding = parsed.findings.single { it.code == "unknown-criterion-kind" }
        assertTrue(finding.message.contains("mystery"), finding.message)
    }

    @Test
    fun `a non positive weight is reported`() {
        val parsed =
            EvalFixtureParser.parseRubric(
                ".evals/rubrics/example.rubric",
                validRubric(extraLines = listOf("CRITERION\tx\trequirement\t0\tZero weight")),
            )

        assertTrue(parsed.findings.any { it.code == "invalid-weight" })
    }

    @Test
    fun `a duplicate criterion id is reported`() {
        val parsed =
            EvalFixtureParser.parseRubric(
                ".evals/rubrics/example.rubric",
                validRubric(extraLines = listOf("CRITERION\tuses-existing-task\trequirement\t1\tDuplicate")),
            )

        assertTrue(parsed.findings.any { it.code == "duplicate-criterion" })
    }

    @Test
    fun `an unknown check mode is reported`() {
        val parsed =
            EvalFixtureParser.parseRubric(
                ".evals/rubrics/example.rubric",
                validRubric(extraLines = listOf("CHECK\tuses-existing-task\tMAYBE\tfoo")),
            )

        assertTrue(parsed.findings.any { it.code == "unknown-check-mode" })
    }

    @Test
    fun `a blank pattern is reported`() {
        val parsed =
            EvalFixtureParser.parseRubric(
                ".evals/rubrics/example.rubric",
                validRubric(extraLines = listOf("CHECK\tuses-existing-task\tREQUIRE\t")),
            )

        assertTrue(parsed.findings.any { it.code == "blank-pattern" })
    }

    @Test
    fun `an invalid regex pattern is reported and the check is dropped`() {
        val parsed =
            EvalFixtureParser.parseRubric(
                ".evals/rubrics/example.rubric",
                validRubric(extraLines = listOf("CHECK\tuses-existing-task\tREQUIRE\t(")),
            )

        assertTrue(parsed.findings.any { it.code == "invalid-pattern" })
        assertFalse(assertNotNull(parsed.rubric).checks.any { it.pattern == "(" })
    }

    @Test
    fun `a check referencing an unknown criterion is reported`() {
        val parsed =
            EvalFixtureParser.parseRubric(
                ".evals/rubrics/example.rubric",
                validRubric(extraLines = listOf("CHECK\tghost\tREQUIRE\tfoo")),
            )

        assertTrue(parsed.findings.any { it.code == "unknown-criterion" })
    }

    @Test
    fun `an unknown directive and unknown header are reported with line numbers`() {
        val parsed =
            EvalFixtureParser.parseRubric(
                ".evals/rubrics/example.rubric",
                validRubric(extraLines = listOf("nonsense line", "owner=team")),
            )

        assertEquals(9, parsed.findings.single { it.code == "unknown-line" }.line)
        assertEquals(10, parsed.findings.single { it.code == "unknown-header" }.line)
    }

    @Test
    fun `a rubric without criteria is rejected`() {
        val content =
            """
            schemaVersion=1
            id=empty
            title=Empty rubric
            """.trimIndent()

        val parsed = EvalFixtureParser.parseRubric(".evals/rubrics/empty.rubric", content)

        assertNull(parsed.rubric)
        assertTrue(parsed.findings.any { it.code == "missing-criteria" })
    }

    @Test
    fun `a valid scenario parses headers and heredoc blocks`() {
        val parsed = EvalFixtureParser.parseScenario(".evals/scenarios/minimal-fix.scenario", validScenario())

        assertTrue(parsed.findings.isEmpty(), parsed.findings.toString())
        val scenario = assertNotNull(parsed.scenario)
        assertEquals("minimal-fix", scenario.id)
        assertEquals("example", scenario.rubricId)
        assertEquals(EvalVerdict.ACCEPT, scenario.expectedVerdict)
        assertEquals(100, scenario.expectedScore)
        assertEquals("Fix the guard.", scenario.input)
        assertEquals("Reuse verifySourceManifest and add a focused test.", scenario.output)
    }

    @Test
    fun `a multiline output preserves line breaks`() {
        val output = "line one\nline two\nline three"
        val parsed =
            EvalFixtureParser.parseScenario(
                ".evals/scenarios/multiline.scenario",
                validScenario(output = output),
            )

        assertEquals(output, assertNotNull(parsed.scenario).output)
    }

    @Test
    fun `missing scenario headers are reported`() {
        val content =
            """
            schemaVersion=1
            input<<
            x
            >>
            output<<
            y
            >>
            """.trimIndent()

        val parsed = EvalFixtureParser.parseScenario(".evals/scenarios/bad.scenario", content)

        assertNull(parsed.scenario)
        assertTrue(parsed.findings.any { it.code == "missing-id" })
        assertTrue(parsed.findings.any { it.code == "missing-rubric" })
        assertTrue(parsed.findings.any { it.code == "missing-expected-verdict" })
        assertTrue(parsed.findings.any { it.code == "missing-expected-score" })
    }

    @Test
    fun `an invalid scenario verdict and score are reported`() {
        val parsed =
            EvalFixtureParser.parseScenario(
                ".evals/scenarios/bad.scenario",
                validScenario(verdict = "MAYBE", score = "150"),
            )

        assertNull(parsed.scenario)
        assertTrue(parsed.findings.any { it.code == "invalid-expected-verdict" })
        assertTrue(parsed.findings.any { it.code == "invalid-expected-score" })
    }

    @Test
    fun `missing and blank blocks are reported`() {
        val missing =
            """
            schemaVersion=1
            id=bad
            rubric=example
            expectedVerdict=ACCEPT
            expectedScore=100
            """.trimIndent()
        val blank =
            """
            schemaVersion=1
            id=bad
            rubric=example
            expectedVerdict=ACCEPT
            expectedScore=100
            input<<
            >>
            output<<
            >>
            """.trimIndent()

        val missingParsed = EvalFixtureParser.parseScenario(".evals/scenarios/bad.scenario", missing)
        val blankParsed = EvalFixtureParser.parseScenario(".evals/scenarios/bad.scenario", blank)

        assertTrue(missingParsed.findings.any { it.code == "missing-input" })
        assertTrue(missingParsed.findings.any { it.code == "missing-output" })
        assertTrue(blankParsed.findings.any { it.code == "blank-input" })
        assertTrue(blankParsed.findings.any { it.code == "blank-output" })
    }

    @Test
    fun `an unclosed block is reported`() {
        val content =
            """
            schemaVersion=1
            id=bad
            rubric=example
            expectedVerdict=ACCEPT
            expectedScore=100
            input<<
            never closed
            """.trimIndent()

        val parsed = EvalFixtureParser.parseScenario(".evals/scenarios/bad.scenario", content)

        assertNull(parsed.scenario)
        val finding = parsed.findings.single { it.code == "unclosed-block" }
        assertEquals(6, finding.line)
    }

    @Test
    fun `a duplicate block is reported`() {
        val content = "${validScenario()}\noutput<<\nagain\n>>"

        val parsed = EvalFixtureParser.parseScenario(".evals/scenarios/bad.scenario", content)

        assertTrue(parsed.findings.any { it.code == "duplicate-block" })
    }

    @Test
    fun `unknown scenario headers and lines are reported with line numbers`() {
        val content = "${validScenario()}\nowner=team\nnot a directive"

        val parsed = EvalFixtureParser.parseScenario(".evals/scenarios/bad.scenario", content)

        assertEquals(12, parsed.findings.single { it.code == "unknown-header" }.line)
        assertEquals(13, parsed.findings.single { it.code == "unknown-line" }.line)
    }

    @Test
    fun `a duplicate scenario header is reported`() {
        val content = "${validScenario()}\nid=again"

        val parsed = EvalFixtureParser.parseScenario(".evals/scenarios/bad.scenario", content)

        assertTrue(parsed.findings.any { it.code == "duplicate-header" })
    }

    @Test
    fun `findings render file line severity code and message`() {
        val finding =
            EvalFinding(
                severity = EvalSeverity.ERROR,
                file = ".evals/rubrics/example.rubric",
                line = 9,
                code = "invalid-weight",
                message = "bad weight",
            )

        assertEquals(
            ".evals/rubrics/example.rubric:9 [ERROR] invalid-weight — bad weight",
            finding.render(),
        )
    }
}
