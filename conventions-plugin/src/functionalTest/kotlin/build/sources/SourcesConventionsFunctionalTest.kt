package build.sources

import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * GBL-017 US-1 — the provenance convention, exercised through a real build: the
 * real `sources.yml` shape is validated against a real `[versions]` catalogue, and
 * the guards fail loudly on a forbidden version, a branch ref and a missing alias.
 */
class SourcesConventionsFunctionalTest {

    @TempDir
    lateinit var testProjectDir: File

    private val settingsFile: File get() = testProjectDir.resolve("settings.gradle.kts")
    private val buildFile: File get() = testProjectDir.resolve("build.gradle.kts")
    private val manifestFile: File get() = testProjectDir.resolve("sources.yml")
    private val lockFile: File get() = testProjectDir.resolve("sources.lock.yml")
    private val catalogueFile: File get() = testProjectDir.resolve("gradle/libs.versions.toml")

    private fun writeProject(
        manifest: String = manifest(),
        lock: String = "version: 1\nartifacts: {}\n",
        catalogue: String = catalogue(),
    ) {
        settingsFile.writeText("rootProject.name = \"sources-fixture\"")
        buildFile.writeText(
            """
            plugins {
                id("education.cccp.build.sources")
            }
            """.trimIndent(),
        )
        catalogueFile.parentFile.mkdirs()
        catalogueFile.writeText(catalogue)
        manifestFile.writeText(manifest)
        lockFile.writeText(lock)
    }

    private fun catalogue() =
        """
        [versions]
        agent-contracts = "0.0.136"
        codex-plugin = "0.0.12"
        codex = "ignored"
        """.trimIndent() + "\n"

    private fun manifest(
        layer: String = "N0",
        mode: String = "source",
    ) = """
        version: 1
        artifacts:
          agent-contracts:
            group: education.cccp
            name: agent-contracts
            layer: $layer
            repo: https://github.com/cccp-education/workspace-bom
            subdir: agent-contracts
            mode: $mode
          codex-plugin:
            group: education.cccp
            name: codex-plugin
            layer: N2
            repo: https://github.com/cccp-education/codex-gradle
            subdir: codex-plugin
            mode: auto
        """.trimIndent() + "\n"

    private fun runner(vararg arguments: String): GradleRunner =
        GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments(*arguments)
            .withPluginClasspath()

    @Test
    fun `registers the provenance guards`() {
        writeProject()

        val result = runner("tasks", "--all").build()

        assertTrue(result.output.contains("verifySourceManifest"), result.output)
        assertTrue(result.output.contains("verifySourceRefsPinned"), result.output)
    }

    @Test
    fun `accepts a coherent manifest and an empty lock`() {
        writeProject()

        val result = runner("verifySourceManifest", "verifySourceRefsPinned").build()

        assertTrue(result.output.contains("SOURCES OK"), result.output)
        assertTrue(result.output.contains("SOURCES LOCK OK"), result.output)
    }

    @Test
    fun `fails on a version inside an entry`() {
        writeProject(manifest = manifest().replace("    mode: source\n", "    mode: source\n    version: 1.0.0\n"))

        val result = runner("verifySourceManifest").buildAndFail()

        assertTrue(result.output.contains("forbidden"), result.output)
    }

    @Test
    fun `fails on a branch ref`() {
        writeProject(lock = "version: 1\nartifacts:\n  codex-plugin:\n    ref: main\n")

        val result = runner("verifySourceRefsPinned").buildAndFail()

        assertTrue(result.output.contains("not reproducible"), result.output)
    }

    @Test
    fun `fails when an internal alias is missing from the manifest`() {
        writeProject(manifest = manifest().replace("  codex-plugin:", "  other-plugin:"))

        val result = runner("verifySourceManifest").buildAndFail()

        assertTrue(result.output.contains("missing from sources.yml"), result.output)
    }
}
