package build.cucumber

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * GBL-018 / CNV-20.7 — functional shard partition and ktlint baseline audit.
 */
class FunctionalShardCoverageTest {

    @Test
    fun `accepts an exhaustive disjoint workflow-tests partition`() {
        val sources =
            listOf(
                FunctionalShardCoverage.SourceFile("AaaFunctionalTest.kt", "package demo\nclass AaaFunctionalTest"),
                FunctionalShardCoverage.SourceFile("BbbFunctionalTest.kt", "package demo\nclass BbbFunctionalTest"),
            )
        val workflow =
            """
            tests: "--tests demo.AaaFunctionalTest --tests demo.BbbFunctionalTest"
            """.trimIndent()

        val findings =
            FunctionalShardCoverage.audit(
                mode = FunctionalShardCoverage.MODE_WORKFLOW_TESTS,
                sources = sources,
                buildScript = null,
                ciWorkflow = workflow,
                classSuffix = "FunctionalTest.kt",
                packagePrefix = "demo.",
                excludeSmokeTag = false,
                taskPattern = "",
                minTasks = 0,
            )

        assertTrue(findings.isEmpty(), findings.toString())
    }

    @Test
    fun `reports an unassigned and a duplicated functional class`() {
        val sources =
            listOf(
                FunctionalShardCoverage.SourceFile("AaaFunctionalTest.kt", "package demo\nclass AaaFunctionalTest"),
                FunctionalShardCoverage.SourceFile("BbbFunctionalTest.kt", "package demo\nclass BbbFunctionalTest"),
            )
        val workflow = "tests: \"--tests demo.AaaFunctionalTest --tests demo.AaaFunctionalTest\""

        val findings =
            FunctionalShardCoverage.audit(
                mode = FunctionalShardCoverage.MODE_WORKFLOW_TESTS,
                sources = sources,
                buildScript = null,
                ciWorkflow = workflow,
                classSuffix = "FunctionalTest.kt",
                packagePrefix = "demo.",
                excludeSmokeTag = false,
                taskPattern = "",
                minTasks = 0,
            )

        assertTrue(findings.any { it.rule == FunctionalShardCoverage.RULE_DUPLICATE })
        assertTrue(findings.any { it.rule == FunctionalShardCoverage.RULE_UNASSIGNED })
    }

    @Test
    fun `audits the ktlint baseline emptiness`() {
        assertTrue(FunctionalShardCoverage.auditKtlintBaseline("baseline.xml", null).isNotEmpty())
        assertTrue(
            FunctionalShardCoverage
                .auditKtlintBaseline("baseline.xml", "<baseline><file name=\"A.kt\"/></baseline>")
                .isNotEmpty(),
        )
        assertTrue(
            FunctionalShardCoverage
                .auditKtlintBaseline("baseline.xml", "<baseline version=\"1.0\"></baseline>")
                .isEmpty(),
        )
    }
}
