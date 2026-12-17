package build.workspace

import build.sources.SourceManifest
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * GBL-017 US-3 — the internal dependency graph (edges from the build files), the
 * two-way closure and the graph guards.
 */
class WorkspaceGraphTest {

    @TempDir
    lateinit var root: File

    private fun entry(alias: String, layer: String) =
        buildString {
            appendLine("  $alias:")
            appendLine("    group: education.cccp")
            appendLine("    name: $alias")
            appendLine("    layer: $layer")
            appendLine("    repo: https://github.com/cccp-education/$alias-gradle")
            appendLine("    subdir: $alias")
            appendLine("    mode: auto")
        }

    private fun build(alias: String, body: String) {
        val dir = root.resolve("$alias-gradle/$alias")
        dir.mkdirs()
        File(dir, "build.gradle.kts").writeText(body)
        File(dir, "settings.gradle.kts").writeText("rootProject.name = \"$alias\"\n")
    }

    private fun manifest(vararg entries: String) = SourceManifest.parse("version: 1\nartifacts:\n" + entries.joinToString(""))

    @Test
    fun `edges are derived from catalogue accessors and coordinates`() {
        build("codebase-plugin", "dependencies { api(libs.agent.contracts) }\n")
        build("codex-plugin", "dependencies { implementation(libs.codebase.plugin) }\n")
        build("agent-contracts", "plugins { `java-library` }\n")

        val graph = WorkspaceGraph.scan(manifest(entry("codebase-plugin", "N1"), entry("codex-plugin", "N2"), entry("agent-contracts", "N0")), root)

        assertEquals(setOf(WorkspaceGraph.Edge("codebase-plugin", "agent-contracts"), WorkspaceGraph.Edge("codex-plugin", "codebase-plugin")), graph.edges)
    }

    @Test
    fun `the closure follows dependencies and dependents`() {
        build("codebase-plugin", "dependencies { api(libs.agent.contracts) }\n")
        build("codex-plugin", "dependencies { implementation(libs.codebase.plugin) }\n")
        build("agent-contracts", "plugins { `java-library` }\n")
        build("bakery-plugin", "dependencies { implementation(\"education.cccp:document-plugin:0.0.46\") }\n")
        val graph = WorkspaceGraph.scan(manifest(entry("codebase-plugin", "N1"), entry("codex-plugin", "N2"), entry("agent-contracts", "N0"), entry("bakery-plugin", "N2")), root)

        val closure = graph.closureOf(setOf("codebase-plugin"))

        assertEquals(setOf("agent-contracts", "codebase-plugin", "codex-plugin"), closure)
    }

    @Test
    fun `a comment mentioning another artefact is not an edge`() {
        build("codebase-plugin", "// historical: libs.codex.plugin was removed\ndependencies { api(libs.agent.contracts) }\n")
        build("codex-plugin", "dependencies { implementation(libs.codebase.plugin) }\n")
        build("agent-contracts", "")

        val graph =
            WorkspaceGraph.scan(
                manifest(entry("codebase-plugin", "N1"), entry("codex-plugin", "N2"), entry("agent-contracts", "N0")),
                root,
            )

        assertTrue(WorkspaceGraph.Edge("codebase-plugin", "codex-plugin") !in graph.edges, graph.edges.toString())
    }

    @Test
    fun `the closure does not pull the consumers of a dependency`() {
        build("a-plugin", "dependencies { api(libs.b.plugin) }\n")
        build("b-plugin", "")
        build("c-plugin", "dependencies { implementation(libs.b.plugin) }\n")
        val graph =
            WorkspaceGraph.scan(
                manifest(entry("a-plugin", "N2"), entry("b-plugin", "N1"), entry("c-plugin", "N2")),
                root,
            )

        // a needs b; c also needs b but c does not consume a: it is not integrated.
        assertEquals(setOf("a-plugin", "b-plugin"), graph.closureOf(setOf("a-plugin")))
    }

    @Test
    fun `the closure builds the consumers, so it includes their dependencies`() {
        build("b-plugin", "")
        build("c-plugin", "dependencies { implementation(libs.b.plugin) + implementation(libs.d.plugin) }")
        build("d-plugin", "")
        val graph =
            WorkspaceGraph.scan(
                manifest(entry("b-plugin", "N1"), entry("c-plugin", "N2"), entry("d-plugin", "N1")),
                root,
            )

        assertEquals(setOf("b-plugin", "c-plugin", "d-plugin"), graph.closureOf(setOf("b-plugin")))
    }

    @Test
    fun `layer inversion is a finding`() {
        build("a", "")
        build("b", "")
        val manifest = manifest(entry("a", "N1"), entry("b", "N2"))
        val graph = WorkspaceGraph.Graph(setOf(WorkspaceGraph.Edge("a", "b")), emptyList())

        val findings = WorkspaceGraph.monotonicityFindings(graph, graph.layers(manifest))

        assertTrue(findings.single().contains("layer inversion"), findings.toString())
    }

    @Test
    fun `a cycle is a finding`() {
        val graph =
            WorkspaceGraph.Graph(
                setOf(WorkspaceGraph.Edge("a", "b"), WorkspaceGraph.Edge("b", "a")),
                emptyList(),
            )

        assertTrue(WorkspaceGraph.cycleFindings(graph).isNotEmpty())
    }
}
