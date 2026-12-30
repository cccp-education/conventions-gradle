package build.hygiene.evals

import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * CNV-HYG-6 — the deterministic offline `evals` stage through a real build:
 * `verifyEvals` is wired to `check` by default, validates rubric/scenario
 * fixtures, fails on errors, logs warnings, and can be disabled or
 * parameterised from the DSL / CLI.
 */
class EvalsConventionFunctionalTest {

    @TempDir
    lateinit var testProjectDir: File

    private val buildFile: File get() = testProjectDir.resolve("build.gradle.kts")

    private val validRubric =
        listOf(
            "schemaVersion=1",
            "id=example",
            "title=Example rubric",
            "threshold=70",
            "CRITERION\trefuse-over-engineering\trefuse-over-engineering\t3\tRefuse over-engineering",
            "CHECK\trefuse-over-engineering\tFORBID\t(?i)\\b(microservice)\\b",
            "CRITERION\tuses-existing-task\trequirement\t2\tReuse the existing task",
            "CHECK\tuses-existing-task\tREQUIRE\t(?i)\\bverifySourceManifest\\b",
        ).joinToString("\n")

    private val validScenario =
        listOf(
            "schemaVersion=1",
            "id=minimal-fix",
            "rubric=example",
            "expectedVerdict=ACCEPT",
            "expectedScore=100",
            "input<<",
            "Fix the guard.",
            ">>",
            "output<<",
            "Reuse verifySourceManifest and add a focused test.",
            ">>",
        ).joinToString("\n")

    private fun writeBuild(
        enabled: Boolean = true,
        fixturesDir: String = ".evals",
        requireOverEngineeringCriterion: Boolean = true,
    ) {
        testProjectDir.resolve("settings.gradle.kts").writeText("rootProject.name = \"evals-fixture\"")
        val evalsBlock =
            """
            evals {
                this.enabled = $enabled
                this.fixturesDir = "$fixturesDir"
                this.requireOverEngineeringCriterion = $requireOverEngineeringCriterion
            }
            """.trimIndent()
        buildFile.writeText(
            """
            plugins {
                id("education.cccp.build.hygiene")
            }

            hygieneConventions {
                actionsPinned {
                    this.enabled = false
                }
                changelog {
                    this.enabled = false
                }
                $evalsBlock
            }
            """.trimIndent(),
        )
    }

    private fun writeFixture(
        relativePath: String,
        content: String,
    ) {
        val target = testProjectDir.resolve(relativePath)
        target.parentFile.mkdirs()
        target.writeText(content)
    }

    private fun writeRubric(
        content: String = validRubric,
        fixturesDir: String = ".evals",
        id: String = "example",
    ) {
        writeFixture("$fixturesDir/rubrics/$id.rubric", content)
    }

    private fun writeScenario(
        content: String = validScenario,
        fixturesDir: String = ".evals",
        id: String = "minimal-fix",
    ) {
        writeFixture("$fixturesDir/scenarios/$id.scenario", content)
    }

    private fun runner(vararg arguments: String): GradleRunner =
        GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments(*arguments)
            .withPluginClasspath()

    @Test
    fun `registers the task and wires it to check by default`() {
        writeBuild()
        writeRubric()
        writeScenario()

        val result = runner("check", "--dry-run").build()

        assertTrue(result.output.contains(":verifyEvals"), result.output)
    }

    @Test
    fun `does not wire the task to check when disabled`() {
        writeBuild(enabled = false)
        writeRubric()
        writeScenario()

        val result = runner("check", "--dry-run").build()

        assertFalse(result.output.contains(":verifyEvals"), result.output)
    }

    @Test
    fun `succeeds when no fixture file exists`() {
        writeBuild()

        val result = runner("verifyEvals").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":verifyEvals")?.outcome)
        assertTrue(result.output.contains("EVALS OK: 0 rubric(s), 0 scenario(s)"), result.output)
    }

    @Test
    fun `a valid fixture set passes`() {
        writeBuild()
        writeRubric()
        writeScenario()

        val result = runner("verifyEvals").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":verifyEvals")?.outcome)
        assertTrue(result.output.contains("EVALS OK: 1 rubric(s), 1 scenario(s)"), result.output)
    }

    @Test
    fun `a rubric missing the over-engineering criterion fails`() {
        writeBuild()
        writeRubric(
            content =
                listOf(
                    "schemaVersion=1",
                    "id=example",
                    "title=Example rubric",
                    "CRITERION\tuses-existing-task\trequirement\t2\tReuse the existing task",
                    "CHECK\tuses-existing-task\tREQUIRE\t(?i)\\bverifySourceManifest\\b",
                ).joinToString("\n"),
        )
        writeScenario()

        val result = runner("verifyEvals").buildAndFail()

        assertTrue(result.output.contains("Eval fixtures are not compliant"), result.output)
        assertTrue(result.output.contains("[ERROR] missing-over-engineering-criterion"), result.output)
    }

    @Test
    fun `a scenario score mismatch fails with the fixture path and code`() {
        writeBuild()
        writeRubric()
        writeScenario(content = validScenario.replace("expectedScore=100", "expectedScore=50"))

        val result = runner("verifyEvals").buildAndFail()

        assertTrue(result.output.contains("Eval fixtures are not compliant"), result.output)
        assertTrue(result.output.contains(".evals/scenarios/minimal-fix.scenario"), result.output)
        assertTrue(result.output.contains("[ERROR] score-mismatch"), result.output)
    }

    @Test
    fun `a scenario referencing an unknown rubric fails`() {
        writeBuild()
        writeRubric()
        writeScenario(content = validScenario.replace("rubric=example", "rubric=missing"))

        val result = runner("verifyEvals").buildAndFail()

        assertTrue(result.output.contains("[ERROR] unknown-rubric"), result.output)
    }

    @Test
    fun `a custom fixtures directory is resolved relative to the root directory`() {
        writeBuild(fixturesDir = "evals-fixtures")
        writeRubric(fixturesDir = "evals-fixtures")
        writeScenario(fixturesDir = "evals-fixtures")

        val result = runner("verifyEvals").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":verifyEvals")?.outcome)
        assertTrue(result.output.contains("EVALS OK: 1 rubric(s), 1 scenario(s)"), result.output)
    }

    @Test
    fun `the command line fixtures directory overrides the DSL`() {
        writeBuild()
        writeRubric(fixturesDir = "other")
        writeScenario(fixturesDir = "other")

        val result = runner("verifyEvals", "-PverifyEvals.fixturesDir=other").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":verifyEvals")?.outcome)
        assertTrue(result.output.contains("EVALS OK: 1 rubric(s), 1 scenario(s)"), result.output)
    }

    @Test
    fun `a rubric without a scenario is a non-blocking warning`() {
        writeBuild()
        writeRubric()

        val result = runner("verifyEvals").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":verifyEvals")?.outcome)
        assertTrue(result.output.contains("[WARNING] rubric-without-scenario"), result.output)
        assertTrue(result.output.contains("1 warning(s)"), result.output)
    }

    @Test
    fun `the over-engineering requirement can be disabled from the command line`() {
        writeBuild(requireOverEngineeringCriterion = false)
        writeRubric(
            content =
                listOf(
                    "schemaVersion=1",
                    "id=example",
                    "title=Example rubric",
                    "threshold=70",
                    "CRITERION\tuses-existing-task\trequirement\t2\tReuse the existing task",
                    "CHECK\tuses-existing-task\tREQUIRE\t(?i)\\bverifySourceManifest\\b",
                ).joinToString("\n"),
        )
        writeScenario()

        val result =
            runner("verifyEvals", "-PverifyEvals.requireOverEngineeringCriterion=false").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":verifyEvals")?.outcome)
        assertTrue(result.output.contains("EVALS OK: 1 rubric(s), 1 scenario(s)"), result.output)
    }

    @Test
    fun `the task is skipped when disabled`() {
        writeBuild(enabled = false)
        writeRubric()
        writeScenario()

        val result = runner("verifyEvals").build()

        assertEquals(TaskOutcome.SKIPPED, result.task(":verifyEvals")?.outcome)
    }

    @Test
    fun `the guard can be disabled from the command line`() {
        writeBuild()
        writeRubric()
        writeScenario()

        val result = runner("verifyEvals", "-PverifyEvals.enabled=false").build()

        assertEquals(TaskOutcome.SKIPPED, result.task(":verifyEvals")?.outcome)
    }
}
