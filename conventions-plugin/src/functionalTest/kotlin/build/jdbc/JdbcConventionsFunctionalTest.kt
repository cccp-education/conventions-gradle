package build.jdbc

import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * GBL-034 US-1 — the JDBC boundary convention through a real build: the guard
 * is opt-in, skipped when absent, and wired to `check` only when enabled.
 */
class JdbcConventionsFunctionalTest {

    @TempDir
    lateinit var testProjectDir: File

    private val buildFile: File get() = testProjectDir.resolve("build.gradle.kts")
    private val sourceFile: File get() = testProjectDir.resolve("src/main/kotlin/demo/Legacy.kt")

    private fun writeBuild(
        enabled: Boolean,
        exclusions: String = "emptyList()",
    ) {
        testProjectDir.resolve("settings.gradle.kts").writeText("rootProject.name = \"jdbc-fixture\"")
        buildFile.writeText(
            """
            plugins {
                id("education.cccp.build.jdbc")
            }

            jdbcConventions {
                this.enabled = $enabled
                this.exclusions = $exclusions
            }
            """.trimIndent(),
        )
    }

    private fun writeSource(content: String) {
        sourceFile.parentFile.mkdirs()
        sourceFile.writeText(content)
    }

    private fun runner(vararg arguments: String): GradleRunner =
        GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments(*arguments)
            .withPluginClasspath()

    @Test
    fun `registers the task and wires it to check when enabled`() {
        writeBuild(enabled = true)
        writeSource("class Legacy")

        val result = runner("check", "--dry-run").build()

        assertTrue(result.output.contains(":verifyNoJdbc"), result.output)
    }

    @Test
    fun `does not wire the task to check when disabled`() {
        writeBuild(enabled = false)
        writeSource("class Legacy")

        val result = runner("check", "--dry-run").build()

        assertFalse(result.output.contains(":verifyNoJdbc"), result.output)
    }

    @Test
    fun `a clean source passes`() {
        writeBuild(enabled = true)
        writeSource(
            """
            package demo
            import io.r2dbc.spi.ConnectionFactory
            class Legacy(private val factory: ConnectionFactory)
            """.trimIndent(),
        )

        val result = runner("verifyNoJdbc").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":verifyNoJdbc")?.outcome)
    }

    @Test
    fun `a DriverManager use fails with the path and token`() {
        writeBuild(enabled = true)
        writeSource(
            """
            package demo
            import java.sql.DriverManager
            class Legacy {
                fun connection(url: String) = DriverManager.getConnection(url)
            }
            """.trimIndent(),
        )

        val result = runner("verifyNoJdbc").buildAndFail()

        assertTrue(result.output.contains("JDBC usage found"), result.output)
        assertTrue(result.output.contains("src/main/kotlin/demo/Legacy.kt"), result.output)
        assertTrue(result.output.contains("DriverManager"), result.output)
        assertTrue(result.output.contains("import java.sql"), result.output)
    }

    @Test
    fun `the task is skipped when the opt-in is absent`() {
        writeBuild(enabled = false)
        writeSource("package demo\nimport java.sql.DriverManager")

        val result = runner("verifyNoJdbc").build()

        assertEquals(TaskOutcome.SKIPPED, result.task(":verifyNoJdbc")?.outcome)
    }

    @Test
    fun `an excluded path yields no finding`() {
        writeBuild(enabled = true, exclusions = "listOf(\"**/legacy/**\")")
        sourceFile.parentFile.resolve("legacy").mkdirs()
        sourceFile.parentFile.resolve("legacy/Quarantined.kt").writeText(
            "package demo.legacy\nimport java.sql.DriverManager",
        )

        val result = runner("verifyNoJdbc").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":verifyNoJdbc")?.outcome)
    }

    @Test
    fun `the opt-in can be enabled from the command line`() {
        writeBuild(enabled = false)
        writeSource("package demo\nimport java.sql.DriverManager")

        val result = runner("verifyNoJdbc", "-PverifyNoJdbc.enabled=true").buildAndFail()

        assertTrue(result.output.contains("JDBC usage found"), result.output)
    }
}
