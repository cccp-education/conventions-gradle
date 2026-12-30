package build.workspace

import java.io.File
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * GBL-021 D21.2 — `workspaceTrain` local-only through a real build: a remote
 * target is refused explicitly, a dry-run plans without publishing, and an
 * artefact already present in a local Maven repository is skipped (resume)
 * without invoking any nested build.
 */
class WorkspaceTrainLocalFunctionalTest {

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
        File(authority, "build/workspace").mkdirs()
        File(authority, "build/workspace/release.lock.yml").writeText(
            """
            version: 1
            train: local
            artifacts:
              codex-plugin:
                layer: N2
                coordinate: education.cccp:codex-plugin:0.0.14
                tag: v0.0.14
                ref: ${"c".repeat(40)}
            """.trimIndent() + "\n",
        )
    }

    private fun runner(vararg arguments: String): GradleRunner =
        GradleRunner.create()
            .withProjectDir(authority)
            .withArguments(*arguments)
            .withPluginClasspath()

    @Test
    fun `a remote target is refused explicitly`() {
        writeProject()

        val result =
            runner("workspaceTrain", "-Pworkspace.train.target=central").buildAndFail()

        assertTrue(result.output.contains("workspaceTrain is local-only"), result.output)
        assertTrue(result.output.contains("refused"), result.output)
    }

    @Test
    fun `a dry-run writes the report and the state is not mutated`() {
        writeProject()
        val m2 = root.resolve("m2")

        val result =
            runner(
                "workspaceTrain",
                "-Pworkspace.train.mavenLocal=${m2.absolutePath}",
                "-Pworkspace.train.dryRun=true",
            ).build()

        assertTrue(result.output.contains("WORKSPACE TRAIN PLAN OK (dry-run, target=local)"), result.output)
        assertTrue(authority.resolve("build/workspace/train-report.md").isFile)
        assertFalse(authority.resolve("build/workspace/train-state.json").isFile)
    }

    @Test
    fun `an artefact already present in mavenLocal is skipped and recorded`() {
        writeProject()
        val m2 = root.resolve("m2")
        val pom =
            m2.resolve("education/cccp/codex-plugin/0.0.14/codex-plugin-0.0.14.pom")
        pom.parentFile.mkdirs()
        pom.writeText("<project/>")

        val result =
            runner(
                "workspaceTrain",
                "-Pworkspace.train.mavenLocal=${m2.absolutePath}",
            ).build()

        assertTrue(result.output.contains("WORKSPACE TRAIN OK (target=local): 0 published, 1 already local"), result.output)
        val state = authority.resolve("build/workspace/train-state.json").readText()
        assertTrue(state.contains("\"status\": \"already-local\""), state)
        val report = authority.resolve("build/workspace/train-report.md").readText()
        assertTrue(report.contains("already-local"), report)
    }

    @Test
    fun `the task is registered in the workspace group`() {
        writeProject()

        val result = runner("tasks", "--all").build()

        assertTrue(result.output.contains("workspaceTrain"), result.output)
        assertTrue(result.output.contains("workspaceTrainPlan"), result.output)
    }
}
