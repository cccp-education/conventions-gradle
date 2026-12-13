package build

import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertTrue

class LintConventionsFunctionalTest {

    @TempDir
    lateinit var testProjectDir: File

    private val buildFile: File get() = testProjectDir.resolve("build.gradle.kts")
    private val settingsFile: File get() = testProjectDir.resolve("settings.gradle.kts")

    private fun writeSettings() {
        settingsFile.writeText("""
            rootProject.name = "test-project"
            pluginManagement {
                repositories {
                    mavenCentral()
                    gradlePluginPortal()
                }
            }
        """)
    }

    @Test
    fun `plugin applies without error`() {
        writeSettings()
        buildFile.writeText("""
            plugins {
                id("education.cccp.build.lint")
            }
        """)

        val result = GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments("tasks", "--all")
            .withPluginClasspath()
            .build()

        assertTrue(result.task(":tasks")?.outcome != null)
    }

    @Test
    fun `plugin registers ktlint tasks`() {
        writeSettings()
        buildFile.writeText("""
            plugins {
                id("education.cccp.build.lint")
            }
        """)

        val result = GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments("tasks", "--all")
            .withPluginClasspath()
            .build()

        assertTrue(result.output.contains("ktlint"))
    }

    @Test
    fun `plugin registers detekt task`() {
        writeSettings()
        buildFile.writeText("""
            plugins {
                id("education.cccp.build.lint")
                id("org.jetbrains.kotlin.jvm")
            }
        """)

        val result = GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments("tasks", "--all")
            .withPluginClasspath()
            .build()

        // detekt 2.x supports JDK 17+, so the task is always registered now.
        // Assert the substring (matches `detekt`, `detektMain`, …) because
        // `tasks --all` does not prefix task names with `:`.
        assertTrue(result.output.contains("detekt"))
    }

    @Test
    fun `check task depends on detekt`() {
        writeSettings()
        buildFile.writeText("""
            plugins {
                id("education.cccp.build.lint")
                id("org.jetbrains.kotlin.jvm")
            }
            repositories {
                mavenCentral()
            }
        """)

        val result = GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments("check", "--dry-run")
            .withPluginClasspath()
            .build()

        assertTrue(result.output.contains("detekt"))
    }
}
