package build

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * GBL-019 US-1 — the smoke report is the durable proof of the `USAGE` stage.
 * The verdict is derived, never supplied; an empty report is a failure, not a
 * pass; the JSON is deterministic so a diff means a real change.
 */
class SmokeReportTest {

    private val passing = SmokeCheck("pdf-pages", passed = true, detail = "pages=12")
    private val failing = SmokeCheck("epub-valid", passed = false, detail = "epubcheck: 2 errors")

    @Test
    fun `verdict is PASS when every check passes`() {
        val report = SmokeReport("pdf", listOf(passing))

        assertEquals(SmokeReport.Verdict.PASS, report.verdict)
        assertTrue(report.failed.isEmpty())
    }

    @Test
    fun `verdict is FAIL when one check fails`() {
        val report = SmokeReport("pdf", listOf(passing, failing))

        assertEquals(SmokeReport.Verdict.FAIL, report.verdict)
        assertEquals(listOf(failing), report.failed)
    }

    @Test
    fun `verdict is FAIL when there is no check`() {
        val report = SmokeReport("pdf", emptyList())

        assertEquals(SmokeReport.Verdict.FAIL, report.verdict)
    }

    @Test
    fun `a blank artifact is rejected`() {
        assertThrows(IllegalArgumentException::class.java) { SmokeReport(" ", listOf(passing)) }
    }

    @Test
    fun `duplicate check ids are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            SmokeReport("pdf", listOf(passing, passing))
        }
    }

    @Test
    fun `a blank check id is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            SmokeCheck(" ", passed = true)
        }
    }

    @Test
    fun `json is deterministic and sorted by check id`() {
        val report =
            SmokeReport(
                artifact = "pdf",
                checks = listOf(passing, failing),
                durationMs = 1234L,
                versions = mapOf("conventions" to "0.0.32"),
            )

        val once = report.toJson()
        val twice = report.toJson()

        assertEquals(once, twice)
        assertTrue(once.indexOf("epub-valid") < once.indexOf("pdf-pages"), once)
        val reordered =
            SmokeReport(
                artifact = "pdf",
                checks = listOf(failing, passing),
                durationMs = 1234L,
                versions = mapOf("conventions" to "0.0.32"),
            )
        assertEquals(reordered.toJson(), once)
    }

    @Test
    fun `json carries the derived verdict and versions`() {
        val json =
            SmokeReport(
                artifact = "pdf",
                checks = listOf(passing, failing),
                durationMs = 7L,
                versions = mapOf("conventions" to "0.0.32", "lockSha" to "abc123"),
            ).toJson()

        assertTrue(json.contains("\"verdict\": \"FAIL\""), json)
        assertTrue(json.contains("\"lockSha\": \"abc123\""), json)
        assertTrue(json.contains("\"durationMs\": 7"), json)
        assertFalse(json.contains("\"passed\": false") && json.contains("\"verdict\": \"PASS\""), json)
    }

    @Test
    fun `json escapes quotes backslashes and newlines`() {
        val json =
            SmokeReport(
                "pdf",
                listOf(SmokeCheck("weird", passed = false, detail = "a \"b\" \\ c\nd")),
            ).toJson()

        assertTrue(json.contains("""a \"b\" \\ c\nd"""), json)
    }
}
