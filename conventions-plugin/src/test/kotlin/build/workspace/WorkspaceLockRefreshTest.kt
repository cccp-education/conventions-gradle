package build.workspace

import build.sources.SourceManifest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WorkspaceLockRefreshTest {

    private val baseLines: List<String> =
        listOf(
            "version: 1",
            "artifacts:",
            "  codex-plugin:",
            "    group: education.cccp",
            "    name: codex-plugin",
            "    layer: N2",
            "    repo: https://github.com/cccp-education/codex-gradle",
            "    subdir: codex-plugin",
            "    mode: auto",
            "  codex-plugin-alias:",
            "    group: education.cccp",
            "    name: codex-plugin",
            "    layer: N2",
            "    repo: https://github.com/cccp-education/codex-gradle",
            "    subdir: codex-plugin",
            "    mode: auto",
            "  agent-contracts:",
            "    group: education.cccp",
            "    name: agent-contracts",
            "    layer: N0",
            "    repo: https://github.com/cccp-education/workspace-bom",
            "    subdir: agent-contracts",
            "    mode: source",
            "  skipped-plugin:",
            "    group: education.cccp",
            "    name: skipped-plugin",
            "    layer: N2",
            "    repo: https://github.com/cccp-education/skipped-gradle",
            "    subdir: skipped-plugin",
            "    mode: artifact",
        )

    private fun manifest(extraEntries: List<String> = emptyList()): SourceManifest =
        SourceManifest.parse((baseLines + extraEntries).joinToString("\n") + "\n")

    @Test
    fun `plan derives one build per repository subdir with the authority first`() {
        val plan = WorkspaceLockRefresh.plan(manifest())

        assertTrue(plan.errors.isEmpty(), plan.errors.joinToString())
        assertEquals(
            listOf(
                "workspace-bom",
                "codex-gradle/codex-plugin",
                "workspace-bom/agent-contracts",
            ),
            plan.builds.map { it.path },
        )
        val codex = plan.builds.single { it.path == "codex-gradle/codex-plugin" }
        assertTrue(codex.plugin)
        assertEquals(listOf("codex-plugin", "codex-plugin-alias"), codex.aliases)
        assertEquals("codex-gradle", codex.repo)
        assertEquals("codex-plugin", codex.subdir)
        val contracts = plan.builds.single { it.path == "workspace-bom/agent-contracts" }
        assertFalse(contracts.plugin)
        val authority = plan.builds.first()
        assertEquals(listOf("workspace-bom"), authority.aliases)
    }

    @Test
    fun `plan skips artifact mode entries`() {
        val plan = WorkspaceLockRefresh.plan(manifest())

        assertTrue(plan.builds.none { it.path.contains("skipped") })
    }

    @Test
    fun `plan reports an unsafe subdir and cannot derive a repo key`() {
        val extra =
            listOf(
                "  escape-plugin:",
                "    group: education.cccp",
                "    name: escape-plugin",
                "    layer: N2",
                "    repo: https://github.com/cccp-education/escape-gradle",
                "    subdir: ../outside",
                "    mode: auto",
                "  broken-repo:",
                "    group: education.cccp",
                "    name: broken-repo",
                "    layer: N2",
                "    repo: https://github.com/cccp-education/..",
                "    subdir: broken-repo",
                "    mode: auto",
            )

        val plan = WorkspaceLockRefresh.plan(manifest(extra))

        assertTrue(plan.errors.any { it.contains("unsafe subdir") }, plan.errors.joinToString())
        assertTrue(plan.errors.any { it.contains("cannot derive a repository key") }, plan.errors.joinToString())
    }

    @Test
    fun `command uses bash for posix wrapper and direct execution for windows`() {
        assertEquals(
            listOf("bash", "/tmp/build/gradlew"),
            WorkspaceLockRefresh.wrapperCommand("/tmp/build/gradlew"),
        )
        assertEquals(
            listOf("C:\\build\\gradlew.bat"),
            WorkspaceLockRefresh.wrapperCommand("C:\\build\\gradlew.bat"),
        )
        val command = WorkspaceLockRefresh.command("/tmp/build/gradlew")
        assertTrue(command.containsAll(listOf("dependencies", "--write-locks")))
        assertFalse(command.any { it.contains("publish") || it.contains("test") })
    }
}
