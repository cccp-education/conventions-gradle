package build.components

import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * CNV-27 — the components facade composes the existing conventions through a real
 * build: one role id replaces the convention list, opt-ins stay explicit and
 * two roles cannot be combined.
 */
class FacadeFunctionalTest {

    @TempDir
    lateinit var testProjectDir: File

    private val buildFile: File get() = testProjectDir.resolve("build.gradle.kts")
    private val settingsFile: File get() = testProjectDir.resolve("settings.gradle.kts")

    private fun run(vararg arguments: String): String =
        GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments(*arguments)
            .withPluginClasspath()
            .build()
            .output

    @Test
    fun `library facade applies the library conventions`() {
        settingsFile.writeText("rootProject.name = \"facade-library\"")
        buildFile.writeText(
            """
            plugins {
                id("education.cccp.build.components.library")
            }
            """.trimIndent(),
        )

        val output = run("tasks", "--all")

        assertTrue(output.contains("compileKotlin"), "Expected kotlin-jvm\n$output")
        assertTrue(output.contains("sourcesJar"), "Expected library jars\n$output")
        assertTrue(output.contains("verifyGradleWrapper"), "Expected workspace guards\n$output")
        assertFalse(output.contains("validatePlugins"), "A library facade must not apply java-gradle-plugin\n$output")
        assertFalse(output.contains("verifyActionsPinned"), "Hygiene is opt-in for libraries\n$output")
    }

    @Test
    fun `plugin facade applies the plugin conventions`() {
        settingsFile.writeText("rootProject.name = \"facade-plugin\"")
        buildFile.writeText(
            """
            plugins {
                id("education.cccp.build.components.plugin")
            }
            """.trimIndent(),
        )

        val output = run("tasks", "--all")

        assertTrue(output.contains("validatePlugins"), "Expected java-gradle-plugin\n$output")
        assertTrue(output.contains("verifyGradleWrapper"), "Expected lint guards\n$output")
        assertTrue(output.contains("verifyActionsPinned"), "Expected hygiene guards\n$output")
        assertTrue(output.contains("verifyChangelogEntry"), "Expected hygiene guards\n$output")
        assertFalse(output.contains("verifyNoJdbc"), "JDBC stays opt-in\n$output")
        assertFalse(output.contains("smokeTest"), "Smoke stays opt-in\n$output")
    }

    @Test
    fun `opt-in conventions remain applicable alongside the facade`() {
        settingsFile.writeText("rootProject.name = \"facade-opt-in\"")
        buildFile.writeText(
            """
            plugins {
                id("education.cccp.build.components.plugin")
                id("education.cccp.build.jdbc")
            }
            """.trimIndent(),
        )

        val output = run("tasks", "--all")

        assertTrue(output.contains("verifyNoJdbc"), "Expected explicit opt-in to stay available\n$output")
    }

    @Test
    fun `combining two facade roles fails explicitly`() {
        settingsFile.writeText("rootProject.name = \"facade-conflict\"")
        buildFile.writeText(
            """
            plugins {
                id("education.cccp.build.components.library")
                id("education.cccp.build.components.plugin")
            }
            """.trimIndent(),
        )

        val result =
            GradleRunner.create()
                .withProjectDir(testProjectDir)
                .withArguments("tasks")
                .withPluginClasspath()
                .buildAndFail()

        assertTrue(
            result.output.contains("Components facade role conflict"),
            "Expected an explicit role-conflict failure\n${result.output}",
        )
    }
}
