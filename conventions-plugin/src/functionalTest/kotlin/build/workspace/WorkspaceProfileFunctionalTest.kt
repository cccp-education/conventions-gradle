package build.workspace

import java.io.File
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * CNV-22.1 — the workspace profile build property and its guards through a real
 * build: unknown values fail, source conventions are refused in release and
 * accepted in the ci profile, and a source profile refuses the release mode.
 */
class WorkspaceProfileFunctionalTest {

    @TempDir
    lateinit var root: File

    private fun writeProject() {
        File(root, "settings.gradle.kts").writeText("rootProject.name = \"profile-fixture\"\n")
        File(root, "build.gradle.kts").writeText(
            """
            plugins {
                id("education.cccp.build.sources")
            }
            """.trimIndent(),
        )
    }

    private fun runner(vararg arguments: String): GradleRunner =
        GradleRunner.create()
            .withProjectDir(root)
            .withArguments(*arguments)
            .withPluginClasspath()

    @Test
    fun `unknown workspace profile is rejected`() {
        writeProject()

        val result = runner("help", "-Pworkspace.profile=nope").buildAndFail()

        assertTrue(result.output.contains("Unknown workspace profile 'nope'"), result.output)
        assertTrue(result.output.contains("workspace.profile"), result.output)
    }

    @Test
    fun `source conventions are refused in the release profile`() {
        writeProject()

        val result =
            runner(
                "help",
                "-Pworkspace.profile=release",
                "-Pbuild.conventions=source",
            ).buildAndFail()

        assertTrue(result.output.contains("build.conventions=source is forbidden"), result.output)
    }

    @Test
    fun `source conventions are accepted in the ci profile`() {
        writeProject()

        val result =
            runner(
                "help",
                "-Pworkspace.profile=ci",
                "-Pbuild.conventions=source",
            ).build()

        assertTrue(result.output.contains("BUILD SUCCESSFUL"), result.output)
    }

    @Test
    fun `release workspace mode is refused in a source profile`() {
        writeProject()

        val result =
            runner(
                "help",
                "-Pworkspace.profile=ci",
                "-Pworkspace.mode=release",
            ).buildAndFail()

        assertTrue(result.output.contains("workspace.mode=release requires workspace.profile=release"), result.output)
    }

    @Test
    fun `the default local profile keeps a plain build working`() {
        writeProject()

        val result = runner("help").build()

        assertTrue(result.output.contains("BUILD SUCCESSFUL"), result.output)
    }
}
