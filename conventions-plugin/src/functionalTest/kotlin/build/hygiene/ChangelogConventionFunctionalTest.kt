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
 * CNV-HYG-4 — the CHANGELOG guard through a real build: `verifyChangelogEntry`
 * is wired to `check` by default, validates the file, fails on errors, logs
 * warnings, and can be disabled or parameterised from the DSL / CLI.
 */
class ChangelogConventionFunctionalTest {

    @TempDir
    lateinit var testProjectDir: File

    private val buildFile: File get() = testProjectDir.resolve("build.gradle.kts")
    private val changelogFile: File get() = testProjectDir.resolve("CHANGELOG.md")

    private val validChangelog =
        """
        # Changelog

        ## [Unreleased]

        ### Added
        - A feature.

        ### Validation
        - CI run 123 — 10 tests, commit abc.
        """.trimIndent()

    private val changelogWithoutValidation =
        """
        # Changelog

        ## [Unreleased]

        ### Added
        - A feature.
        """.trimIndent()

    private val releaseChangelog =
        """
        # Changelog

        ## [Unreleased]

        ### Added
        - Next.

        ## [0.1.0] - 2026-01-15

        ### Added
        - Initial release.

        ### Validation
        - CI run 123.
        """.trimIndent()

    private fun writeBuild(
        enabled: Boolean = true,
        file: String = "CHANGELOG.md",
        version: String = "",
        requireValidationSection: Boolean = false,
    ) {
        testProjectDir.resolve("settings.gradle.kts").writeText("rootProject.name = \"hygiene-fixture\"")
        buildFile.writeText(
            """
            plugins {
                id("education.cccp.build.hygiene")
            }

            hygieneConventions {
                changelog {
                    this.enabled = $enabled
                    this.file = "$file"
                    this.version = "$version"
                    this.requireValidationSection = $requireValidationSection
                }
            }
            """.trimIndent(),
        )
    }

    private fun writeChangelog(
        content: String,
        path: String = "CHANGELOG.md",
    ) {
        val target = testProjectDir.resolve(path)
        target.parentFile.mkdirs()
        target.writeText(content)
    }

    private fun runner(vararg arguments: String): GradleRunner =
        GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments(*arguments)
            .withPluginClasspath()

    @Test
    fun `registers the task and wires it to check by default`() {
        writeBuild()
        writeChangelog(validChangelog)

        val result = runner("check", "--dry-run").build()

        assertTrue(result.output.contains(":verifyChangelogEntry"), result.output)
    }

    @Test
    fun `does not wire the task to check when disabled`() {
        writeBuild(enabled = false)

        val result = runner("check", "--dry-run").build()

        assertFalse(result.output.contains(":verifyChangelogEntry"), result.output)
    }

    @Test
    fun `a valid changelog passes`() {
        writeBuild()
        writeChangelog(validChangelog)

        val result = runner("verifyChangelogEntry").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":verifyChangelogEntry")?.outcome)
        assertTrue(result.output.contains("CHANGELOG OK"), result.output)
    }

    @Test
    fun `a custom changelog path is resolved relative to the root directory`() {
        writeBuild(file = "docs/CHANGELOG.md")
        writeChangelog(validChangelog, path = "docs/CHANGELOG.md")

        val result = runner("verifyChangelogEntry").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":verifyChangelogEntry")?.outcome)
        assertTrue(result.output.contains("docs/CHANGELOG.md"), result.output)
    }

    @Test
    fun `a missing changelog file fails with a clear message`() {
        writeBuild()

        val result = runner("verifyChangelogEntry").buildAndFail()

        assertTrue(result.output.contains("CHANGELOG file not found"), result.output)
        assertTrue(result.output.contains("CHANGELOG.md"), result.output)
    }

    @Test
    fun `an invalid changelog fails with path line severity and code`() {
        writeBuild()
        writeChangelog("No title here\n")

        val result = runner("verifyChangelogEntry").buildAndFail()

        assertTrue(result.output.contains("[ERROR] missing-title"), result.output)
        assertTrue(result.output.contains("CHANGELOG is not compliant"), result.output)
    }

    @Test
    fun `a missing expected version fails when configured through the DSL`() {
        writeBuild(version = "2.0.0")
        writeChangelog(validChangelog)

        val result = runner("verifyChangelogEntry").buildAndFail()

        assertTrue(result.output.contains("missing-version-entry"), result.output)
        assertTrue(result.output.contains("2.0.0"), result.output)
    }

    @Test
    fun `an expected version passes when the release entry exists`() {
        writeBuild(version = "0.1.0")
        writeChangelog(releaseChangelog)

        val result = runner("verifyChangelogEntry").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":verifyChangelogEntry")?.outcome)
    }

    @Test
    fun `the command line expected version overrides the DSL`() {
        writeBuild(version = "0.1.0")
        writeChangelog(releaseChangelog)

        val result =
            runner("verifyChangelogEntry", "-PverifyChangelogEntry.version=9.9.9").buildAndFail()

        assertTrue(result.output.contains("missing-version-entry"), result.output)
        assertTrue(result.output.contains("9.9.9"), result.output)
    }

    @Test
    fun `a missing validation section fails when required`() {
        writeBuild(requireValidationSection = true)
        writeChangelog(changelogWithoutValidation)

        val result = runner("verifyChangelogEntry").buildAndFail()

        assertTrue(result.output.contains("[ERROR] missing-validation-section"), result.output)
    }

    @Test
    fun `a missing validation section is a warning when not required`() {
        writeBuild(requireValidationSection = false)
        writeChangelog(changelogWithoutValidation)

        val result = runner("verifyChangelogEntry").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":verifyChangelogEntry")?.outcome)
        assertTrue(result.output.contains("[WARNING] missing-validation-section"), result.output)
    }

    @Test
    fun `the task is skipped when disabled`() {
        writeBuild(enabled = false)

        val result = runner("verifyChangelogEntry").build()

        assertEquals(TaskOutcome.SKIPPED, result.task(":verifyChangelogEntry")?.outcome)
    }

    @Test
    fun `the guard can be disabled from the command line`() {
        writeBuild()

        val result = runner("verifyChangelogEntry", "-PverifyChangelogEntry.enabled=false").build()

        assertEquals(TaskOutcome.SKIPPED, result.task(":verifyChangelogEntry")?.outcome)
    }
}
