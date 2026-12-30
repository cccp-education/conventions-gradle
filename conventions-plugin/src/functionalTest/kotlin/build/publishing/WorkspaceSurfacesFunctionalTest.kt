package build.publishing

import java.io.File
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * GBL-021 D21.3 — `workspaceSurfaces` through a real build: the plan is written in
 * dry-run without invoking any source build, and the authority surface is
 * collected from the current build's own `printSurface` output into the indexed
 * directory (no version written, no publication).
 */
class WorkspaceSurfacesFunctionalTest {

    @TempDir
    lateinit var root: File

    private val authority: File get() = root.resolve("workspace-bom")

    private fun writeProject() {
        authority.mkdirs()
        File(authority, "settings.gradle.kts").writeText("rootProject.name = \"workspace-bom\"\n")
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
        File(authority, "gradle/libs.versions.toml").writeText("[versions]\ncodex-plugin = \"0.0.14\"\n")
        File(authority, "gradle/central/libs.versions.toml").writeText("[versions]\ncodex-plugin = \"0.0.14\"\n")
    }

    private fun runner(vararg arguments: String): GradleRunner =
        GradleRunner.create()
            .withProjectDir(authority)
            .withArguments(*arguments)
            .withPluginClasspath()

    @Test
    fun `a dry-run writes the plan index without invoking source builds`() {
        writeProject()

        val result = runner("workspaceSurfaces", "-Pworkspace.surfaces.dryRun=true").build()

        assertTrue(result.output.contains("WORKSPACE SURFACES PLAN OK"), result.output)
        val index = authority.resolve("build/workspace/surfaces/index.txt").readText()
        assertTrue(index.contains("codex-plugin"), index)
        assertTrue(index.contains("\tplanned"), index)
        assertTrue(index.contains("workspace-bom"), index)
    }

    @Test
    fun `the authority surface is collected from printSurface`() {
        writeProject()

        val result =
            runner(
                "workspaceSurfaces",
                "-Pworkspace.surfaces.aliases=workspace-bom",
            ).build()

        assertTrue(result.output.contains("WORKSPACE SURFACES OK: 1 surface(s)"), result.output)
        val surface = authority.resolve("build/workspace/surfaces/workspace-bom.surface.txt").readText()
        assertTrue(surface.contains("# GBL-021 — consumer surface"), surface)
        assertTrue(surface.contains("artifact:"), surface)
        val index = authority.resolve("build/workspace/surfaces/index.txt").readText()
        assertTrue(index.contains("workspace-bom\tworkspace-bom"), index)
        assertTrue(index.contains("\tgenerated"), index)
    }

    @Test
    fun `the task is registered in the workspace group`() {
        writeProject()

        val result = runner("tasks", "--all").build()

        assertTrue(result.output.contains("workspaceSurfaces"), result.output)
    }
}
