package build.release

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** GBL-031 — the throw-away consumer scripts and the resolution verdict. */
class ReleaseSmokeTest {

    private val expectations =
        listOf(
            ReleaseSmoke.Expectation("a", "education.cccp:a:0.0.1"),
            ReleaseSmoke.Expectation("b", "education.cccp.build:b:0.0.2"),
        )

    @Test
    fun `the consumer settings declare Maven Central only`() {
        val settings = ReleaseSmoke.settingsScript()

        assertTrue(settings.contains("mavenCentral()"), settings)
        assertTrue(settings.contains("FAIL_ON_PROJECT_REPOS"), settings)
        assertTrue(!settings.contains("mavenLocal"), settings)
    }

    @Test
    fun `the build script carries every coordinate, non-transitively`() {
        val build = ReleaseSmoke.buildScript(expectations.map { it.coordinate })

        assertTrue(build.contains("\"served\"(\"education.cccp:a:0.0.1\")"), build)
        assertTrue(build.contains("\"served\"(\"education.cccp.build:b:0.0.2\")"), build)
        assertTrue(build.contains("isTransitive = false"), build)
    }

    @Test
    fun `the report maps a module to its resolved version`() {
        val report = "education.cccp:a=0.0.1\neducation.cccp.build:b=0.0.2\n"

        assertEquals(
            mapOf("education.cccp:a" to "0.0.1", "education.cccp.build:b" to "0.0.2"),
            ReleaseSmoke.parseReport(report),
        )
    }

    @Test
    fun `a complete and exact resolution has no finding`() {
        val resolved =
            mapOf(
                "education.cccp:a" to "0.0.1",
                "education.cccp.build:b" to "0.0.2",
            )

        assertTrue(ReleaseSmoke.verdict(expectations, resolved).isEmpty())
    }

    @Test
    fun `a missing module and a drifted version are findings`() {
        val findings = ReleaseSmoke.verdict(expectations, mapOf("education.cccp:a" to "9.9.9"))

        assertTrue(findings.any { it.contains("a: education.cccp:a resolved 9.9.9") }, findings.toString())
        assertTrue(findings.any { it.contains("b: education.cccp.build:b did not resolve") }, findings.toString())
    }
}
