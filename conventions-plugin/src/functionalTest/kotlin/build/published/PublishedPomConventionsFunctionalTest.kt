package build.published

import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * GBL-018 / CNV-20 US-2 — the published-POM guard through a real build: the POM
 * Gradle is about to publish is read back and checked (coordinates, workspace BOM
 * import, plugin marker). The expected values are data of the fixture, injected
 * through the extension.
 */
class PublishedPomConventionsFunctionalTest {

    @TempDir
    lateinit var testProjectDir: File

    private val settingsFile: File get() = testProjectDir.resolve("settings.gradle.kts")
    private val buildFile: File get() = testProjectDir.resolve("build.gradle.kts")

    private val publishingBlock =
        """
        publishing {
            publications {
                register("maven", org.gradle.api.publish.maven.MavenPublication::class.java) {
                    from(components["java"])
                }
            }
        }
        """.trimIndent()

    private fun guardBlock(
        expectedVersion: String = "1.2.3",
        bomVersion: String = "9.9.9",
        pluginId: String? = null,
    ): String =
        """
        publishingConventions {
            publishedPomGroupId = "com.example"
            publishedPomArtifactId = "demo-plugin"
            publishedPomVersion = "$expectedVersion"
            publishedPomBomGroupId = "com.example"
            publishedPomBomArtifactId = "fake-bom"
            publishedPomBomVersion = "$bomVersion"
            ${pluginId?.let { "publishedPomPluginId = \"$it\"" } ?: ""}
        }
        """.trimIndent()

    private fun writeLibraryProject(
        guard: String,
        withPublication: Boolean = true,
    ) {
        settingsFile.writeText("rootProject.name = \"demo-plugin\"")
        buildFile.writeText(
            """
            plugins {
                id("java-library")
                id("education.cccp.build.publishing")
            }

            group = "com.example"
            version = "1.2.3"

            dependencies {
                implementation(platform("com.example:fake-bom:9.9.9"))
            }

            ${if (withPublication) publishingBlock else ""}

            $guard
            """.trimIndent(),
        )
    }

    private fun writePluginProject(guard: String) {
        settingsFile.writeText("rootProject.name = \"demo-plugin\"")
        buildFile.writeText(
            """
            plugins {
                id("java-gradle-plugin")
                id("education.cccp.build.publishing")
            }

            group = "com.example"
            version = "1.2.3"

            dependencies {
                implementation(platform("com.example:fake-bom:9.9.9"))
            }

            gradlePlugin {
                plugins {
                    create("demo") {
                        id = "com.example.demo"
                        implementationClass = "com.example.DemoPlugin"
                    }
                }
            }

            $guard
            """.trimIndent(),
        )
        val source = testProjectDir.resolve("src/main/java/com/example/DemoPlugin.java")
        source.parentFile.mkdirs()
        source.writeText(
            """
            package com.example;

            import org.gradle.api.Plugin;
            import org.gradle.api.Project;

            public class DemoPlugin implements Plugin<Project> {
                @Override
                public void apply(Project project) {
                }
            }
            """.trimIndent(),
        )
    }

    private fun runner(vararg arguments: String): GradleRunner =
        GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments(*arguments)
            .withPluginClasspath()

    @Test
    fun `registers the published POM guard when the coordinates are set`() {
        writeLibraryProject(guardBlock())

        val result = runner("tasks", "--all").build()

        assertTrue(result.output.contains("verifyPublishedPom"), result.output)
    }

    @Test
    fun `accepts a generated POM that imports the expected BOM`() {
        writeLibraryProject(guardBlock())

        val result = runner("verifyPublishedPom").build()

        assertTrue(result.output.contains("PUBLISHED POM OK"), result.output)
        assertTrue(result.output.contains("com.example:demo-plugin:1.2.3"), result.output)
    }

    @Test
    fun `fails when the expected BOM version is stale`() {
        writeLibraryProject(guardBlock(bomVersion = "9.9.8"))

        val result = runner("verifyPublishedPom").buildAndFail()

        assertTrue(result.output.contains("stale-bom"), result.output)
        assertTrue(result.output.contains("9.9.9"), result.output)
    }

    @Test
    fun `fails when the published version does not match the expectation`() {
        writeLibraryProject(guardBlock(expectedVersion = "1.2.4"))

        val result = runner("verifyPublishedPom").buildAndFail()

        assertTrue(result.output.contains("coordinates"), result.output)
        assertTrue(result.output.contains("1.2.3"), result.output)
    }

    @Test
    fun `fails when no publication exists`() {
        writeLibraryProject(guardBlock(), withPublication = false)

        val result = runner("verifyPublishedPom").buildAndFail()

        assertTrue(result.output.contains("no generated POM found"), result.output)
    }

    @Test
    fun `accepts a plugin build whose marker points back at the artefact`() {
        writePluginProject(guardBlock(pluginId = "com.example.demo"))

        val result = runner("verifyPublishedPom").build()

        assertTrue(result.output.contains("PUBLISHED POM OK"), result.output)
        assertTrue(result.output.contains("marker com.example.demo"), result.output)
    }

    @Test
    fun `fails when only part of the coordinates is configured`() {
        writeLibraryProject(
            """
            publishingConventions {
                publishedPomGroupId = "com.example"
            }
            """.trimIndent(),
        )

        val result = runner("verifyPublishedPom").buildAndFail()

        assertTrue(result.output.contains("must be set together"), result.output)
    }

    @Test
    fun `fails when the BOM version is not injected`() {
        writeLibraryProject(
            """
            publishingConventions {
                publishedPomGroupId = "com.example"
                publishedPomArtifactId = "demo-plugin"
                publishedPomVersion = "1.2.3"
            }
            """.trimIndent(),
        )

        val result = runner("verifyPublishedPom").buildAndFail()

        assertTrue(result.output.contains("publishedPomBomVersion must be injected"), result.output)
    }

    @Test
    fun `is wired to check`() {
        writeLibraryProject(guardBlock())

        val result = runner("check", "--dry-run").build()

        assertTrue(result.output.contains(":verifyPublishedPom"), result.output)
    }

    @Test
    fun `fails when the marker is expected but absent`() {
        writeLibraryProject(guardBlock(pluginId = "com.example.demo"))

        val result = runner("verifyPublishedPom").buildAndFail()

        assertTrue(result.output.contains("missing-marker"), result.output)
    }
}
