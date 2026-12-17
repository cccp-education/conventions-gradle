package build.workspace

import build.sources.SourceManifest
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * GBL-017 US-2 — the umbrella generator: include derivation and deterministic
 * rendering of the three generated files. The manifest is read with the strict
 * [SourceManifest] (same model as `verifySourceManifest`).
 */
class WorkspaceCompositeTest {

    @TempDir
    lateinit var root: File

    private fun build(relative: String) {
        val directory = root.resolve(relative)
        directory.mkdirs()
        File(directory, "settings.gradle.kts").writeText("rootProject.name = \"fixture\"\n")
    }

    private fun manifest(vararg entries: String) = "version: 1\nartifacts:\n" + entries.joinToString("")

    private fun entry(
        alias: String,
        name: String = alias,
        repo: String = "https://github.com/cccp-education/$alias-gradle",
        subdir: String = alias,
        layer: String = "N2",
        mode: String = "auto",
    ) = buildString {
        appendLine("  $alias:")
        appendLine("    group: education.cccp")
        appendLine("    name: $name")
        appendLine("    layer: $layer")
        appendLine("    repo: $repo")
        appendLine("    subdir: $subdir")
        appendLine("    mode: $mode")
    }

    private fun plan(vararg entries: String): WorkspaceComposite.Plan =
        WorkspaceComposite.plan(SourceManifest.parse(manifest(*entries)), root)

    @Test
    fun `derives include paths from repo and subdir, authority first`() {
        build("workspace-bom")
        build("codex-gradle/codex-plugin")
        build("video-kernel-gradle/youtube-auth-plugin")

        val plan =
            plan(
                entry("youtube-auth-plugin", repo = "https://github.com/cccp-education/video-kernel-gradle"),
                entry("codex-plugin", repo = "https://github.com/cccp-education/codex-gradle"),
            )

        assertTrue(plan.errors.isEmpty(), plan.errors.toString())
        assertEquals(listOf("workspace-bom", "codex-plugin", "youtube-auth-plugin"), plan.includes.map { it.buildName })
        assertEquals(
            root.resolve("codex-gradle/codex-plugin").canonicalFile,
            plan.includes.first { it.buildName == "codex-plugin" }.directory.canonicalFile,
        )
        assertTrue(plan.includes.first { it.buildName == "codex-plugin" }.isPlugin)
        assertFalse(plan.includes.first { it.buildName == "workspace-bom" }.isPlugin)
    }

    @Test
    fun `includes the authority exactly once even when its contracts are declared`() {
        build("workspace-bom")
        build("workspace-bom/agent-contracts")

        val plan =
            plan(
                entry(
                    "agent-contracts",
                    repo = "https://github.com/cccp-education/workspace-bom",
                    subdir = "agent-contracts",
                    layer = "N0",
                ),
            )

        assertTrue(plan.errors.isEmpty(), plan.errors.toString())
        assertEquals(listOf("workspace-bom", "agent-contracts"), plan.includes.map { it.buildName })
    }

    @Test
    fun `a missing auto source is skipped with a warning`() {
        build("workspace-bom")

        val plan = plan(entry("codex-plugin"))

        assertTrue(plan.errors.isEmpty(), plan.errors.toString())
        assertEquals(listOf("workspace-bom"), plan.includes.map { it.buildName })
        assertTrue(plan.warnings.single().contains("not checked out"), plan.warnings.toString())
    }

    @Test
    fun `a missing source-mode artefact is a finding`() {
        build("workspace-bom")

        val plan = plan(entry("codex-plugin", mode = "source"))

        assertTrue(plan.errors.any { it.contains("no build at") }, plan.errors.toString())
    }

    @Test
    fun `artifact mode is the bisect escape hatch and is never included`() {
        build("workspace-bom")
        build("codex-gradle/codex-plugin")

        val plan = plan(entry("codex-plugin", mode = "artifact"))

        assertTrue(plan.errors.isEmpty(), plan.errors.toString())
        assertEquals(listOf("workspace-bom"), plan.includes.map { it.buildName })
    }

    @Test
    fun `a duplicate build name is refused`() {
        build("workspace-bom")
        build("a-gradle/dup")
        build("b-gradle/dup")

        val plan =
            plan(
                entry("dup-a", name = "dup-a-plugin", repo = "https://github.com/cccp-education/a-gradle", subdir = "dup"),
                entry("dup-b", name = "dup-b-plugin", repo = "https://github.com/cccp-education/b-gradle", subdir = "dup"),
            )

        assertTrue(plan.errors.any { it.contains("duplicate build name") }, plan.errors.toString())
    }

    @Test
    fun `a manifest error is surfaced as a finding`() {
        build("workspace-bom")

        val plan =
            WorkspaceComposite.plan(
                SourceManifest.parse(manifest(entry("codex-plugin").replace("    mode: auto\n", ""))),
                root,
            )

        assertTrue(plan.errors.any { it.contains("missing required field") }, plan.errors.toString())
    }

    @Test
    fun `settings repoint the catalogue, exclude the internal group and include sources`() {
        build("workspace-bom")
        build("codex-gradle/codex-plugin")
        build("codebase-gradle/codebase-plugin")
        val plan =
            plan(
                entry("codex-plugin", repo = "https://github.com/cccp-education/codex-gradle"),
                entry("codebase-plugin", repo = "https://github.com/cccp-education/codebase-gradle", layer = "N1"),
            )
        val catalogue = root.resolve("workspace-bom/gradle/central/libs.versions.toml")

        val settings = WorkspaceComposite.renderSettings(plan, catalogue)

        assertTrue(settings.contains("excludeGroup(\"education.cccp\")"), settings)
        assertTrue(settings.contains("create(\"ws\")"), settings)
        assertTrue(settings.contains("from(files(\"${catalogue.absolutePath}\"))"), settings)
        assertTrue(settings.contains("includeBuild(\"${root.resolve("workspace-bom").absolutePath}\")"), settings)
        assertTrue(settings.contains("includeBuild(\"${root.resolve("codex-gradle/codex-plugin").absolutePath}\")"), settings)
        assertTrue(settings.contains("rootProject.name = \"workspace-composite\""), settings)
        assertFalse(settings.contains("mavenLocal()"), "integration mode must not read mavenLocal (S-226 race)")
        assertTrue(
            settings.indexOf("workspace-bom\")") < settings.indexOf("codebase-gradle/codebase-plugin\")"),
            settings,
        )
    }

    @Test
    fun `build wires check for plugin builds only, deterministically`() {
        build("workspace-bom")
        build("workspace-bom/agent-contracts")
        build("codex-gradle/codex-plugin")
        build("codebase-gradle/codebase-plugin")
        val plan =
            plan(
                entry(
                    "agent-contracts",
                    repo = "https://github.com/cccp-education/workspace-bom",
                    subdir = "agent-contracts",
                    layer = "N0",
                ),
                entry("codex-plugin", repo = "https://github.com/cccp-education/codex-gradle"),
                entry("codebase-plugin", repo = "https://github.com/cccp-education/codebase-gradle", layer = "N1"),
            )

        val buildScript = WorkspaceComposite.renderBuild(plan)

        assertTrue(buildScript.contains("workspaceIntegration"), buildScript)
        assertTrue(buildScript.contains("\"codebase-plugin\","), buildScript)
        assertTrue(buildScript.contains("\"codex-plugin\","), buildScript)
        assertFalse(buildScript.contains("\"agent-contracts\","), "contracts have no borough check: $buildScript")
        assertTrue(
            buildScript.indexOf("\"codebase-plugin\",") < buildScript.indexOf("\"codex-plugin\","),
            buildScript,
        )
    }

    @Test
    fun `init script guards publication in integration mode`() {
        val init = WorkspaceComposite.renderInit()

        assertTrue(init.contains("workspace.mode"), init)
        assertTrue(init.contains("gradle.taskGraph.whenReady"), init)
        assertTrue(init.contains("startsWith(\"publish\")"), init)
        assertTrue(init.contains("setOf(\"integration\", \"release\", \"artifact\")"), init)
        assertTrue(init.contains("\$workspaceMode"), "the generated script must interpolate at runtime: $init")
    }

    @Test
    fun `rendering is deterministic`() {
        build("workspace-bom")
        build("codex-gradle/codex-plugin")
        val plan = plan(entry("codex-plugin"))
        val catalogue = root.resolve("libs.versions.toml")

        assertEquals(WorkspaceComposite.renderSettings(plan, catalogue), WorkspaceComposite.renderSettings(plan, catalogue))
        assertEquals(WorkspaceComposite.renderBuild(plan), WorkspaceComposite.renderBuild(plan))
        assertEquals(WorkspaceComposite.renderInit(), WorkspaceComposite.renderInit())
    }
}
