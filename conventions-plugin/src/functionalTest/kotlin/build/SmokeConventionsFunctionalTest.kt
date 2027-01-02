package build

import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * GBL-019 US-1 — the smoke convention contract, exercised through a real build.
 *
 * No smoke test is compiled here: the report task is driven directly from a
 * `checks.tsv` fixture, which keeps the proof deterministic and fast (the real
 * deliverable smoke lives in each component's `functionalTest`).
 */
class SmokeConventionsFunctionalTest {

    @TempDir
    lateinit var testProjectDir: File

    private val buildFile: File get() = testProjectDir.resolve("build.gradle.kts")
    private val settingsFile: File get() = testProjectDir.resolve("settings.gradle.kts")
    private val reportFile: File get() = testProjectDir.resolve("build/smoke/report.json")
    private val checksFile: File get() = testProjectDir.resolve("build/smoke/checks.tsv")

    private fun writeProject(extra: String = "") {
        settingsFile.writeText("rootProject.name = \"smoke-fixture\"")
        buildFile.writeText(
            """
            plugins {
                id("education.cccp.build.smoke")
            }

            smoke {
                deliverable = "demo-pdf"
            }
            $extra
            """.trimIndent(),
        )
    }

    private fun runner(vararg arguments: String): GradleRunner =
        GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments(*arguments)
            .withPluginClasspath()

    @Test
    fun `registers the smoke tasks and keeps them out of check`() {
        writeProject()

        val result = runner("tasks", "--all").build()

        assertTrue(result.output.contains("smokeTest"), result.output)
        assertTrue(result.output.contains("writeSmokeReport"), result.output)
        assertTrue(result.output.contains("verifySmokeCoverage"), result.output)
        assertTrue(result.output.contains("smoke "), result.output)
    }

    @Test
    fun `coverage guard fails when no tagged smoke test exists`() {
        writeProject()

        val result = runner("verifySmokeCoverage").buildAndFail()

        assertTrue(result.output.contains("no @Tag(\"smoke\") test"), result.output)
    }

    @Test
    fun `writes a PASS report from the checks file`() {
        writeProject()
        checksFile.parentFile.mkdirs()
        checksFile.writeText(
            """
            artifact=demo-pdf
            durationMs=42
            PASS	pdf-pages	pages=12
            PASS	pdf-toc	entries=7
            """.trimIndent(),
        )

        runner("writeSmokeReport").build()

        assertTrue(reportFile.isFile, "report not written")
        val json = reportFile.readText()
        assertTrue(json.contains("\"verdict\": \"PASS\""), json)
        assertTrue(json.contains("\"artifact\": \"demo-pdf\""), json)
    }

    @Test
    fun `report carries the plugin and the lock sha`() {
        writeProject()
        checksFile.parentFile.mkdirs()
        checksFile.writeText(
            """
            artifact=demo-pdf
            durationMs=7
            PASS	pdf-pages	pages=3
            """.trimIndent(),
        )

        runner("writeSmokeReport", "-Psmoke.lockSha=deadbeef").build()

        val json = reportFile.readText()
        assertTrue(json.contains("\"plugin\": \"smoke-fixture\""), json)
        assertTrue(json.contains("\"lockSha\": \"deadbeef\""), json)
    }

    @Test
    fun `writes a FAIL report and fails the build`() {
        writeProject()
        checksFile.parentFile.mkdirs()
        checksFile.writeText(
            """
            artifact=demo-pdf
            PASS	pdf-pages	pages=12
            FAIL	epub-valid	epubcheck: 2 errors
            """.trimIndent(),
        )

        val result = runner("writeSmokeReport").buildAndFail()

        assertTrue(result.output.contains("smoke"), result.output)
        assertTrue(reportFile.isFile, "report must be written even on failure")
        val json = reportFile.readText()
        assertTrue(json.contains("\"verdict\": \"FAIL\""), json)
        assertTrue(json.contains("epub-valid"), json)
    }

    @Test
    fun `fails with an actionable message when no check was recorded`() {
        writeProject()

        val result = runner("writeSmokeReport").buildAndFail()

        assertTrue(result.output.contains("checks file"), result.output)
    }

    @Test
    fun `rejects a malformed checks file`() {
        writeProject()
        checksFile.parentFile.mkdirs()
        checksFile.writeText("PASS only-two-fields")

        val result = runner("writeSmokeReport").buildAndFail()

        assertTrue(result.output.contains("malformed"), result.output)
    }
}
