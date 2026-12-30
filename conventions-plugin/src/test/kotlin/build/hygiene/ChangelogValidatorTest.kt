package build.hygiene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * CNV-HYG-4 — fixtures of the Keep a Changelog 1.1.0 + SemVer validator.
 */
class ChangelogValidatorTest {

    private val validUnreleased =
        """
        # Changelog

        ## [Unreleased]

        ### Added
        - A new feature.

        ### Validation
        - CI run 123 — 10 tests, commit abc.
        """.trimIndent()

    @Test
    fun `a valid changelog with unreleased and validation has no findings`() {
        val result = ChangelogValidator.validate(validUnreleased)

        assertFalse(result.hasErrors)
        assertTrue(result.findings.isEmpty(), result.findings.toString())
    }

    @Test
    fun `a release entry with a valid semver and date passes`() {
        val markdown =
            """
            # Changelog

            ## [0.1.0] - 2026-01-15

            ### Fixed
            - A bug fix.

            ### Validation
            - CI run 123.
            """.trimIndent()

        val result = ChangelogValidator.validate(markdown)

        assertFalse(result.hasErrors)
        assertTrue(result.findings.isEmpty(), result.findings.toString())
    }

    @Test
    fun `a file without the changelog title reports missing-title`() {
        val markdown = validUnreleased.removePrefix("# Changelog")

        val result = ChangelogValidator.validate(markdown)

        assertTrue(result.hasErrors)
        val finding = result.findings.single { it.code == "missing-title" }
        assertEquals(ChangelogSeverity.ERROR, finding.severity)
        assertEquals(null, finding.line)
    }

    @Test
    fun `a top-level changelog heading after a leading comment is accepted`() {
        val markdown = "<!-- generated -->\n$validUnreleased"

        val result = ChangelogValidator.validate(markdown)

        assertFalse(result.hasErrors)
        assertTrue(result.findings.isEmpty(), result.findings.toString())
    }

    @Test
    fun `a malformed version heading is reported with its line`() {
        val markdown =
            """
            # Changelog

            ## [Unreleased]

            ### Added
            - A feature.

            ### Validation
            - CI run 123.

            ## [1.2] - 2026-01-15

            ### Added
            - Short semver.
            """.trimIndent()

        val result = ChangelogValidator.validate(markdown)

        assertTrue(result.hasErrors)
        val finding = result.findings.single { it.code == "malformed-version-heading" }
        assertEquals(ChangelogSeverity.ERROR, finding.severity)
        assertEquals(11, finding.line)
        assertTrue(finding.message.contains("[1.2]"), finding.message)
    }

    @Test
    fun `a version entry with a malformed date is reported as malformed`() {
        val markdown =
            """
            # Changelog

            ## [Unreleased]

            ### Added
            - A feature.

            ## [1.0.0] - 2026-1-1

            ### Added
            - Bad date.
            """.trimIndent()

        val result = ChangelogValidator.validate(markdown)

        assertTrue(result.hasErrors)
        val finding = result.findings.single { it.code == "malformed-version-heading" }
        assertEquals(8, finding.line)
    }

    @Test
    fun `an unreleased section without a category is empty`() {
        val markdown =
            """
            # Changelog

            ## [Unreleased]

            ### Validation
            - CI run 123.
            """.trimIndent()

        val result = ChangelogValidator.validate(markdown)

        assertTrue(result.hasErrors)
        val finding = result.findings.single { it.code == "empty-release-section" }
        assertEquals(3, finding.line)
        assertTrue(finding.message.contains("Unreleased"), finding.message)
    }

    @Test
    fun `a category heading with only blank lines is empty`() {
        val markdown =
            """
            # Changelog

            ## [Unreleased]

            ### Added

            ### Validation
            - CI run 123.
            """.trimIndent()

        val result = ChangelogValidator.validate(markdown)

        assertTrue(result.hasErrors)
        val finding = result.findings.single { it.code == "empty-release-section" }
        assertEquals(3, finding.line)
    }

    @Test
    fun `a document with neither unreleased nor version section is reported`() {
        val markdown =
            """
            # Changelog

            Nothing released yet.
            """.trimIndent()

        val result = ChangelogValidator.validate(markdown)

        assertTrue(result.hasErrors)
        val finding = result.findings.single { it.code == "missing-unreleased-or-version" }
        assertEquals(ChangelogSeverity.ERROR, finding.severity)
    }

    @Test
    fun `a missing expected version entry is reported`() {
        val result = ChangelogValidator.validate(validUnreleased, expectedVersion = "2.0.0")

        assertTrue(result.hasErrors)
        val finding = result.findings.single { it.code == "missing-version-entry" }
        assertEquals(ChangelogSeverity.ERROR, finding.severity)
        assertTrue(finding.message.contains("2.0.0"), finding.message)
    }

    @Test
    fun `an expected version entry is found when present`() {
        val markdown =
            """
            # Changelog

            ## [Unreleased]

            ### Added
            - Next.

            ## [2.0.0] - 2026-03-01

            ### Added
            - Released.

            ### Validation
            - CI run 456.
            """.trimIndent()

        val result =
            ChangelogValidator.validate(
                markdown = markdown,
                expectedVersion = "2.0.0",
                requireValidationSection = true,
            )

        assertFalse(result.hasErrors)
        assertTrue(result.findings.isEmpty(), result.findings.toString())
    }

    @Test
    fun `a missing validation section is an error when required`() {
        val markdown =
            """
            # Changelog

            ## [Unreleased]

            ### Added
            - A feature.
            """.trimIndent()

        val result = ChangelogValidator.validate(markdown, requireValidationSection = true)

        assertTrue(result.hasErrors)
        val finding = result.findings.single { it.code == "missing-validation-section" }
        assertEquals(ChangelogSeverity.ERROR, finding.severity)
        assertEquals(3, finding.line)
    }

    @Test
    fun `a missing validation section is a non-blocking warning when not required`() {
        val markdown =
            """
            # Changelog

            ## [Unreleased]

            ### Added
            - A feature.
            """.trimIndent()

        val result = ChangelogValidator.validate(markdown, requireValidationSection = false)

        assertFalse(result.hasErrors)
        val finding = result.findings.single { it.code == "missing-validation-section" }
        assertEquals(ChangelogSeverity.WARNING, finding.severity)
        assertEquals(3, finding.line)
        assertEquals(1, result.warnings.size)
        assertTrue(result.errors.isEmpty())
    }

    @Test
    fun `multiple release sections are all validated`() {
        val markdown =
            """
            # Changelog

            ## [Unreleased]

            ### Changed
            - Next change.

            ### Validation
            - CI run 1.

            ## [0.2.0] - 2026-02-01

            ### Added
            - Second release.

            ## [0.1.0] - 2026-01-01

            ### Fixed
            - First release.
            """.trimIndent()

        val withoutExpected = ChangelogValidator.validate(markdown, requireValidationSection = true)

        assertFalse(withoutExpected.hasErrors)
        assertTrue(withoutExpected.findings.none { it.code == "missing-validation-section" })

        val withExpected = ChangelogValidator.validate(markdown, expectedVersion = "0.2.0", requireValidationSection = true)

        assertTrue(withExpected.hasErrors)
        val finding = withExpected.findings.single { it.code == "missing-validation-section" }
        assertEquals(ChangelogSeverity.ERROR, finding.severity)
        assertEquals(11, finding.line)
    }

    @Test
    fun `validation section content is informational and accepted`() {
        val markdown =
            """
            # Changelog

            ## [Unreleased]

            ### Security
            - Hardened input parsing.

            ### Validation
            Free-form notes are accepted: run id, test counts, commit.
            """.trimIndent()

        val result = ChangelogValidator.validate(markdown, requireValidationSection = true)

        assertFalse(result.hasErrors)
        assertTrue(result.findings.isEmpty(), result.findings.toString())
    }

    @Test
    fun `findings render the location severity code and message`() {
        val withLine =
            ChangelogFinding(
                severity = ChangelogSeverity.ERROR,
                line = 4,
                code = "empty-release-section",
                message = "empty",
            )
        val withoutLine =
            ChangelogFinding(
                severity = ChangelogSeverity.WARNING,
                line = null,
                code = "missing-validation-section",
                message = "missing",
            )

        assertEquals(
            "CHANGELOG.md:4 [ERROR] empty-release-section — empty",
            withLine.render("CHANGELOG.md"),
        )
        assertEquals(
            "CHANGELOG.md [WARNING] missing-validation-section — missing",
            withoutLine.render("CHANGELOG.md"),
        )
    }
}
