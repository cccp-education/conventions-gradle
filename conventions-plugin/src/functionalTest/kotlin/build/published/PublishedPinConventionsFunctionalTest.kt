package build.published

import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * GBL-018 / CNV-20 US-1/US-3 — the published-pin guard and the next-version report
 * through a real build. The expected version is injected by the consumer (here a
 * literal), never read from a neighbour repository.
 */
class PublishedPinConventionsFunctionalTest {

    @TempDir
    lateinit var testProjectDir: File

    private val settingsFile: File get() = testProjectDir.resolve("settings.gradle.kts")
    private val buildFile: File get() = testProjectDir.resolve("build.gradle.kts")
    private val catalogueFile: File get() = testProjectDir.resolve("gradle/libs.versions.toml")

    private fun writeProject(
        expected: String = "1.2.3",
        dependency: String = "education.cccp:demo-plugin:1.2.3",
        withNextVersion: Boolean = false,
    ) {
        settingsFile.writeText("rootProject.name = \"pin-fixture\"")
        buildFile.writeText(
            """
            plugins {
                id("java-library")
                id("education.cccp.build.publishing")
            }

            group = "com.example"
            version = "1.0.0"

            dependencies {
                implementation("$dependency")
            }

            publishingConventions {
                publishedPinArtifact = "demo-plugin"
                publishedPinExpectedVersion = "$expected"
            }
            ${if (withNextVersion) "publishingConventions { nextVersionAlias = \"demo\" }" else ""}
            """.trimIndent(),
        )
        catalogueFile.parentFile.mkdirs()
        catalogueFile.writeText("[versions]\ndemo = \"1.2.3\"\n")
    }

    private fun runner(vararg arguments: String): GradleRunner =
        GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments(*arguments)
            .withPluginClasspath()

    @Test
    fun `registers the pin guard when both values are set`() {
        writeProject()

        val result = runner("tasks", "--all").build()

        assertTrue(result.output.contains("verifyPublishedPin"), result.output)
    }

    @Test
    fun `accepts a literal that matches the expected version`() {
        writeProject()

        val result = runner("verifyPublishedPin").build()

        assertTrue(result.output.contains("PUBLISHED PIN OK"), result.output)
    }

    @Test
    fun `fails on a stale literal`() {
        writeProject(expected = "1.2.4", dependency = "education.cccp:demo-plugin:1.2.3")

        val result = runner("verifyPublishedPin").buildAndFail()

        assertTrue(result.output.contains("stale published pin"), result.output)
        assertTrue(result.output.contains("1.2.3"), result.output)
    }

    @Test
    fun `prints the next patch version and the literals to change`() {
        writeProject(withNextVersion = true)

        val result = runner("printNextVersion").build()

        assertTrue(result.output.contains("demo 1.2.3 -> 1.2.4"), result.output)
        assertTrue(result.output.contains("build.gradle.kts"), result.output)
    }
}
