package build.hygiene

import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * CNV-HYG-1 — the hygiene convention through a real build: `verifyActionsPinned`
 * is wired to `check` by default, fails on unpinned references, and succeeds
 * when there are no workflow/action files.
 */
class HygieneConventionsFunctionalTest {

    @TempDir
    lateinit var testProjectDir: File

    private val buildFile: File get() = testProjectDir.resolve("build.gradle.kts")
    private val workflowFile: File get() = testProjectDir.resolve(".github/workflows/ci.yml")
    private val actionFile: File get() = testProjectDir.resolve(".github/actions/helper/action.yml")

    private val sha = "0123456789abcdef0123456789abcdef01234567"

    private fun writeBuild(
        enabled: Boolean = true,
    ) {
        testProjectDir.resolve("settings.gradle.kts").writeText("rootProject.name = \"hygiene-fixture\"")
        buildFile.writeText(
            """
            plugins {
                id("education.cccp.build.hygiene")
            }

            hygieneConventions {
                actionsPinned {
                    this.enabled = $enabled
                }
            }
            """.trimIndent(),
        )
    }

    private fun writeWorkflow(content: String) {
        workflowFile.parentFile.mkdirs()
        workflowFile.writeText(content)
    }

    private fun runner(vararg arguments: String): GradleRunner =
        GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments(*arguments)
            .withPluginClasspath()

    @Test
    fun `registers the task and wires it to check by default`() {
        writeBuild()
        writeWorkflow("      - uses: actions/checkout@$sha # v7")

        val result = runner("check", "--dry-run").build()

        assertTrue(result.output.contains(":verifyActionsPinned"), result.output)
    }

    @Test
    fun `does not wire the task to check when disabled`() {
        writeBuild(enabled = false)
        writeWorkflow("      - uses: actions/checkout@v7")

        val result = runner("check", "--dry-run").build()

        assertFalse(result.output.contains(":verifyActionsPinned"), result.output)
    }

    @Test
    fun `succeeds when no workflow or action file exists`() {
        writeBuild()

        val result = runner("verifyActionsPinned").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":verifyActionsPinned")?.outcome)
    }

    @Test
    fun `a pinned workflow passes`() {
        writeBuild()
        writeWorkflow(
            """
            name: ci
            jobs:
              build:
                steps:
                  - uses: actions/checkout@$sha # v7
                  - uses: ./.github/actions/verify-gradle-wrapper
                  - uses: docker://alpine:3.19
            """.trimIndent(),
        )

        val result = runner("verifyActionsPinned").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":verifyActionsPinned")?.outcome)
        assertTrue(result.output.contains("ACTIONS PIN OK"), result.output)
    }

    @Test
    fun `an unpinned workflow fails with the path line and value`() {
        writeBuild()
        writeWorkflow(
            """
            name: ci
            jobs:
              build:
                steps:
                  - uses: actions/checkout@v7
            """.trimIndent(),
        )

        val result = runner("verifyActionsPinned").buildAndFail()

        assertTrue(result.output.contains("GitHub Actions are not SHA-pinned"), result.output)
        assertTrue(result.output.contains(".github/workflows/ci.yml:5"), result.output)
        assertTrue(result.output.contains("uses=actions/checkout@v7"), result.output)
    }

    @Test
    fun `an unpinned composite action fails`() {
        writeBuild()
        actionFile.parentFile.mkdirs()
        actionFile.writeText(
            """
            name: helper
            runs:
              using: composite
              steps:
                - uses: actions/setup-java@v6
            """.trimIndent(),
        )

        val result = runner("verifyActionsPinned").buildAndFail()

        assertTrue(result.output.contains("GitHub Actions are not SHA-pinned"), result.output)
        assertTrue(result.output.contains(".github/actions/helper/action.yml:5"), result.output)
        assertTrue(result.output.contains("uses=actions/setup-java@v6"), result.output)
    }

    @Test
    fun `the task is skipped when disabled`() {
        writeBuild(enabled = false)
        writeWorkflow("      - uses: actions/checkout@v7")

        val result = runner("verifyActionsPinned").build()

        assertEquals(TaskOutcome.SKIPPED, result.task(":verifyActionsPinned")?.outcome)
    }

    @Test
    fun `the guard can be disabled from the command line`() {
        writeBuild()
        writeWorkflow("      - uses: actions/checkout@v7")

        val result = runner("verifyActionsPinned", "-PverifyActionsPinned.enabled=false").build()

        assertEquals(TaskOutcome.SKIPPED, result.task(":verifyActionsPinned")?.outcome)
    }
}
