package build.workspace

import java.io.File
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * GBL-017 US-2 — `workspaceComposite` through a real build: the plugin id is
 * resolved, the three files are generated from the manifest shape, and the task
 * is configuration-cache reusable (store then reuse).
 */
class WorkspaceCompositeFunctionalTest {

    @TempDir
    lateinit var root: File

    private val authority: File get() = root.resolve("workspace-bom")

    private fun build(relative: String) {
        val directory = root.resolve(relative)
        directory.mkdirs()
        File(directory, "settings.gradle.kts").writeText("rootProject.name = \"${directory.name}\"\n")
    }

    private fun writeProject() {
        build("workspace-bom")
        build("codex-gradle/codex-plugin")
        File(authority, "build.gradle.kts").writeText(
            """
            plugins {
                id("education.cccp.build.sources")
            }
            """.trimIndent(),
        )
        File(authority, "sources.yml").writeText(
            """
            version: 1
            artifacts:
              codex-plugin:
                group: education.cccp
                name: codex-plugin
                layer: N2
                repo: https://github.com/cccp-education/codex-gradle
                subdir: codex-plugin
                mode: auto
            """.trimIndent() + "\n",
        )
        File(authority, "sources.lock.yml").writeText("version: 1\nartifacts: {}\n")
        File(authority, "gradle/central").mkdirs()
        File(authority, "gradle/libs.versions.toml").writeText("[versions]\n")
        File(authority, "gradle/central/libs.versions.toml").writeText("[versions]\n")
    }

    private fun runner(vararg arguments: String): GradleRunner =
        GradleRunner.create()
            .withProjectDir(authority)
            .withArguments(*arguments)
            .withPluginClasspath()

    @Test
    fun `generates settings build and init from the manifest`() {
        writeProject()

        val result = runner("workspaceComposite").build()

        assertTrue(result.output.contains("WORKSPACE COMPOSITE OK"), result.output)
        val output = authority.resolve("build/workspace-composite")
        val settings = File(output, "settings.gradle.kts").readText()
        assertTrue(settings.contains("excludeGroup(\"education.cccp\")"), settings)
        assertTrue(settings.contains("from(files(\"${authority.resolve("gradle/central/libs.versions.toml").absolutePath}\"))"), settings)
        assertTrue(settings.contains("includeBuild(\"${authority.absolutePath}\")"), settings)
        assertTrue(settings.contains("includeBuild(\"${root.resolve("codex-gradle/codex-plugin").absolutePath}\")"), settings)
        assertTrue(File(output, "build.gradle.kts").readText().contains("\"codex-plugin\","))
        assertTrue(File(output, "workspace-init.gradle.kts").readText().contains("workspace.mode"))
    }

    @Test
    fun `is configuration cache reusable`() {
        writeProject()

        runner("workspaceComposite", "--configuration-cache").build()
        val second = runner("workspaceComposite", "--configuration-cache").build()

        assertTrue(second.output.contains("Configuration cache entry reused"), second.output)
    }
}
