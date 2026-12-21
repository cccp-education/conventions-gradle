package build.release

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** GBL-030 — OSV query body, response parsing, allowlist and blocking verdict. */
class CveProbeTest {

    private val component = Sbom.Component("com.fasterxml.jackson.core", "jackson-databind", "2.9.8")

    /** A trimmed real OSV response (one advisory, severity in database_specific). */
    private val response =
        """
        {"vulns":[{"id":"GHSA-27xj-rqx5-2255","aliases":["CVE-2020-11619"],
        "database_specific":{"cwe_ids":["CWE-502"],"severity":"HIGH"},"references":[]},
        {"id":"GHSA-288c-cq4h-88gq","database_specific":{"severity":"MODERATE"}}]}
        """.trimIndent()

    @Test
    fun `the query body is the OSV Maven shape`() {
        assertEquals(
            """{"package":{"name":"com.fasterxml.jackson.core:jackson-databind","ecosystem":"Maven"},"version":"2.9.8"}""",
            CveProbe.queryBody(component),
        )
    }

    @Test
    fun `the response yields one finding per advisory with its severity`() {
        val findings = CveProbe.parseResponse(response)

        assertEquals(listOf("GHSA-27xj-rqx5-2255", "GHSA-288c-cq4h-88gq"), findings.map { it.id })
        assertEquals(listOf("HIGH", "MODERATE"), findings.map { it.severity })
    }

    @Test
    fun `an advisory without severity is UNKNOWN, never invented`() {
        val findings = CveProbe.parseResponse("""{"vulns":[{"id":"GHSA-x","database_specific":{}}]}""")

        assertEquals("UNKNOWN", findings.single().severity)
    }

    @Test
    fun `an empty response yields nothing`() {
        assertTrue(CveProbe.parseResponse("{}").isEmpty())
    }

    @Test
    fun `the allowlist ignores comments and blank lines`() {
        val allowlist = CveProbe.parseAllowlist("# accepted\n\nghsa-1\n CVE-2 \n")

        assertEquals(setOf("GHSA-1", "CVE-2"), allowlist)
    }

    @Test
    fun `blocking keeps advisories that are not allowlisted`() {
        val findings =
            mapOf(
                "g:a:1" to listOf(CveProbe.Finding("GHSA-1", "HIGH"), CveProbe.Finding("GHSA-2", "LOW")),
            )

        assertEquals(listOf("g:a:1: GHSA-2 (LOW)"), CveProbe.blocking(findings, setOf("GHSA-1")))
    }

    @Test
    fun `the report is deterministic and flags allowlisted advisories`() {
        val findings = mapOf("g:a:1" to listOf(CveProbe.Finding("GHSA-1", "HIGH")))

        val first = CveProbe.render(3, findings, setOf("GHSA-1"))
        val second = CveProbe.render(3, findings, setOf("GHSA-1"))

        assertEquals(first, second)
        assertTrue(first.contains("\"components\": 3"), first)
        assertTrue(first.contains("\"allowlisted\": true"), first)
        assertTrue(!first.contains("timestamp"), first)
    }

    @Test
    fun `the threshold is opt-in`() {
        assertTrue(!CveProbe.failOn("NONE"))
        assertTrue(CveProbe.failOn("any"))
    }
}
