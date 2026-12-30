package build.hygiene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * CNV-HYG-1 — fixtures of the GitHub Actions SHA-pinning scanner.
 */
class ActionsPinningScannerTest {

    private val sha = "0123456789abcdef0123456789abcdef01234567"

    @Test
    fun `a pinned SHA with a version comment has no violation or warning`() {
        val content = "      - uses: actions/checkout@$sha # v7"

        val scan = ActionsPinningScanner.scan(".github/workflows/ci.yml", content)

        assertTrue(scan.ok)
        assertTrue(scan.violations.isEmpty())
        assertTrue(scan.warnings.isEmpty())
        assertEquals(1, scan.usesCount)
    }

    @Test
    fun `a pinned SHA without a version comment passes with a warning`() {
        val content = "      - uses: actions/checkout@$sha"

        val scan = ActionsPinningScanner.scan(".github/workflows/ci.yml", content)

        assertTrue(scan.ok)
        assertTrue(scan.violations.isEmpty())
        val warning = scan.warnings.single()
        assertEquals(1, warning.line)
        assertEquals("actions/checkout@$sha", warning.uses)
        assertTrue(warning.reason.contains("version comment"), warning.reason)
    }

    @Test
    fun `a mutable tag is a violation`() {
        val content = "      - uses: actions/checkout@v7 # v7"

        val scan = ActionsPinningScanner.scan(".github/workflows/ci.yml", content)

        assertFalse(scan.ok)
        val violation = scan.violations.single()
        assertEquals(".github/workflows/ci.yml", violation.file)
        assertEquals(1, violation.line)
        assertEquals("actions/checkout@v7", violation.uses)
        assertTrue(violation.reason.contains("mutable reference"), violation.reason)
        assertEquals(
            ".github/workflows/ci.yml:1 uses=actions/checkout@v7 — " + violation.reason,
            violation.render(),
        )
    }

    @Test
    fun `a mutable branch is a violation`() {
        val content = "      - uses: cccp-education/conventions-gradle/.github/actions/verify-gradle-wrapper@main"

        val scan = ActionsPinningScanner.scan(".github/workflows/ci.yml", content)

        assertFalse(scan.ok)
        assertTrue(scan.violations.single().reason.contains("mutable reference"))
    }

    @Test
    fun `an abbreviated SHA is a violation`() {
        val content = "      - uses: actions/checkout@d54b69c"

        val scan = ActionsPinningScanner.scan(".github/workflows/ci.yml", content)

        assertFalse(scan.ok)
        val violation = scan.violations.single()
        assertEquals("actions/checkout@d54b69c", violation.uses)
        assertTrue(violation.reason.contains("abbreviated SHA"), violation.reason)
    }

    @Test
    fun `an uppercase 40-hex SHA is a violation`() {
        val content = "      - uses: actions/checkout@${sha.uppercase()} # v7"

        val scan = ActionsPinningScanner.scan(".github/workflows/ci.yml", content)

        assertFalse(scan.ok)
        assertTrue(scan.violations.single().reason.contains("lowercase"), scan.violations.single().reason)
    }

    @Test
    fun `a missing reference is a violation`() {
        val content = "      - uses: actions/checkout"

        val scan = ActionsPinningScanner.scan(".github/workflows/ci.yml", content)

        assertFalse(scan.ok)
        assertTrue(scan.violations.single().reason.contains("missing reference"))
    }

    @Test
    fun `a local action reference is allowed`() {
        val content = "      - uses: ./.github/actions/verify-gradle-wrapper"

        val scan = ActionsPinningScanner.scan(".github/workflows/ci.yml", content)

        assertTrue(scan.ok)
        assertTrue(scan.violations.isEmpty())
        assertTrue(scan.warnings.isEmpty())
        assertEquals(1, scan.usesCount)
    }

    @Test
    fun `a docker reference is allowed`() {
        val content = "      - uses: docker://alpine:3.19"

        val scan = ActionsPinningScanner.scan(".github/workflows/ci.yml", content)

        assertTrue(scan.ok)
        assertTrue(scan.violations.isEmpty())
        assertEquals(1, scan.usesCount)
    }

    @Test
    fun `a quoted uses value is parsed`() {
        val content =
            """
            steps:
              - uses: "actions/checkout@$sha" # v7
              - uses: 'actions/setup-java@$sha'
            """.trimIndent()

        val scan = ActionsPinningScanner.scan(".github/workflows/ci.yml", content)

        assertTrue(scan.ok)
        assertEquals(2, scan.usesCount)
        assertEquals(1, scan.warnings.size)
        assertEquals("actions/setup-java@$sha", scan.warnings.single().uses)
    }

    @Test
    fun `comments and blank lines are ignored and line numbers stay exact`() {
        val content =
            """
            # uses: actions/checkout@v7
            name: ci

            jobs:
              build:
                steps:
                  - uses: actions/checkout@v7
            """.trimIndent()

        val scan = ActionsPinningScanner.scan(".github/workflows/ci.yml", content)

        val violation = scan.violations.single()
        assertEquals(7, violation.line)
        assertEquals(1, scan.usesCount)
    }

    @Test
    fun `an inline comment after a mutable ref is not mistaken for the value`() {
        val content = "      - uses: actions/checkout@v7 # v7 # comment"

        val scan = ActionsPinningScanner.scan(".github/workflows/ci.yml", content)

        assertEquals("actions/checkout@v7", scan.violations.single().uses)
    }

    @Test
    fun `multiple files are reported in path then line order`() {
        val files =
            listOf(
                ActionsPinnedFile(
                    path = ".github/workflows/z.yml",
                    content = "      - uses: actions/checkout@v7\n      - uses: actions/cache@v6",
                ),
                ActionsPinnedFile(
                    path = ".github/actions/helper/action.yml",
                    content = "      - uses: actions/setup-java@v6",
                ),
                ActionsPinnedFile(
                    path = ".github/workflows/a.yml",
                    content = "      - uses: actions/upload-artifact@$sha # v7",
                ),
            )

        val report = ActionsPinningScanner.scan(files)

        assertFalse(report.ok)
        assertEquals(3, report.scannedFiles)
        assertEquals(4, report.scannedUses)
        assertEquals(
            listOf(
                ".github/actions/helper/action.yml",
                ".github/workflows/z.yml",
                ".github/workflows/z.yml",
            ),
            report.violations.map { it.file },
        )
        assertEquals(listOf(1, 1, 2), report.violations.map { it.line })
    }

    @Test
    fun `an empty file list is clean`() {
        val report = ActionsPinningScanner.scan(emptyList())

        assertTrue(report.ok)
        assertEquals(0, report.scannedFiles)
        assertEquals(0, report.scannedUses)
    }
}
