package build

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * GBL-019 US-1 — strict parsing of the smoke checks file written by a
 * `@Tag("smoke")` test. A malformed line is an error, never silently ignored:
 * a smoke that loses a check must fail, not pass.
 */
class SmokeChecksFileTest {

    @Test
    fun `parses artifact duration and checks`() {
        val content =
            """
            artifact=pdf
            durationMs=1234
            PASS	pdf-pages	pages=12
            FAIL	epub-valid	epubcheck: 2 errors
            """.trimIndent()

        val parsed = SmokeChecksFile.parse(content)

        assertTrue(parsed.errors.isEmpty(), "unexpected errors: ${parsed.errors}")
        assertEquals("pdf", parsed.artifact)
        assertEquals(1234L, parsed.durationMs)
        assertEquals(
            listOf(
                SmokeCheck("pdf-pages", passed = true, detail = "pages=12"),
                SmokeCheck("epub-valid", passed = false, detail = "epubcheck: 2 errors"),
            ),
            parsed.checks,
        )
    }

    @Test
    fun `ignores blank lines and comments`() {
        val content =
            """
            # smoke checks

            PASS	one	ok

            """.trimIndent()

        val parsed = SmokeChecksFile.parse(content)

        assertTrue(parsed.errors.isEmpty(), "unexpected errors: ${parsed.errors}")
        assertEquals(listOf(SmokeCheck("one", passed = true, detail = "ok")), parsed.checks)
    }

    @Test
    fun `tolerates CRLF line endings`() {
        val parsed = SmokeChecksFile.parse("PASS\tone\tok\r\nFAIL\ttwo\tko\r\n")

        assertTrue(parsed.errors.isEmpty(), "unexpected errors: ${parsed.errors}")
        assertEquals(2, parsed.checks.size)
    }

    @Test
    fun `reports a malformed line`() {
        val parsed = SmokeChecksFile.parse("PASS only-two-fields")

        assertEquals(1, parsed.errors.size)
        assertTrue(parsed.errors.single().contains("line 1"), parsed.errors.single())
        assertTrue(parsed.checks.isEmpty())
    }

    @Test
    fun `reports an unknown verdict token`() {
        val parsed = SmokeChecksFile.parse("MAYBE\tone\tok")

        assertEquals(1, parsed.errors.size)
        assertTrue(parsed.checks.isEmpty())
    }

    @Test
    fun `reports an unknown key`() {
        val parsed = SmokeChecksFile.parse("colour=red")

        assertEquals(1, parsed.errors.size)
        assertTrue(parsed.errors.single().contains("colour"))
    }

    @Test
    fun `reports a duplicate artifact line`() {
        val parsed = SmokeChecksFile.parse("artifact=a\nartifact=b\n")

        assertTrue(parsed.errors.any { it.contains("duplicate") }, parsed.errors.toString())
    }

    @Test
    fun `reports a non numeric duration`() {
        val parsed = SmokeChecksFile.parse("durationMs=fast\n")

        assertEquals(1, parsed.errors.size)
        assertTrue(parsed.errors.single().contains("durationMs"), parsed.errors.single())
    }

    @Test
    fun `empty content has no checks and no error`() {
        val parsed = SmokeChecksFile.parse("")

        assertTrue(parsed.errors.isEmpty())
        assertTrue(parsed.checks.isEmpty())
        assertEquals(null, parsed.artifact)
    }
}
