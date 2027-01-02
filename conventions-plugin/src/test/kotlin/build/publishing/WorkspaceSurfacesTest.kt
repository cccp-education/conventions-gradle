package build.publishing

import build.sources.SourceManifest
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** GBL-021 D21.3 — generation plan and index of the per-component consumer surfaces. */
class WorkspaceSurfacesTest {

    @TempDir
    lateinit var root: File

    private fun manifest(vararg entries: String) =
        SourceManifest.parse("version: 1\nartifacts:\n" + entries.joinToString(""))

    private fun source(
        alias: String,
        layer: String,
        mode: String = "auto",
        repo: String = "https://github.com/cccp-education/$alias-gradle",
        subdir: String = alias,
    ) = buildString {
        appendLine("  $alias:")
        appendLine("    group: education.cccp")
        appendLine("    name: $alias")
        appendLine("    layer: $layer")
        appendLine("    repo: $repo")
        appendLine("    subdir: $subdir")
        appendLine("    mode: $mode")
    }

    @Test
    fun `the plan includes the authority first then layers and aliases`() {
        val plan =
            WorkspaceSurfaces.plan(
                manifest(
                    source("n2b", "N2"),
                    source("n0a", "N0"),
                    source("n1a", "N1"),
                    source("skipped", "N0", mode = "artifact"),
                ),
            )

        assertTrue(plan.errors.isEmpty(), plan.errors.toString())
        assertEquals(listOf("workspace-bom", "n0a", "n1a", "n2b"), plan.targets.map { it.alias })
        assertTrue(plan.targets.first().authority)
        assertEquals("./n0a-gradle/n0a".removePrefix("./"), plan.targets.first { it.alias == "n0a" }.path)
    }

    @Test
    fun `the plan shares one path per workspace-bom contract subdir`() {
        val plan =
            WorkspaceSurfaces.plan(
                manifest(
                    source(
                        "agent-contracts",
                        "N0",
                        repo = "https://github.com/cccp-education/workspace-bom",
                        subdir = "agent-contracts",
                    ),
                ),
            )

        val target = plan.targets.first { it.alias == "agent-contracts" }
        assertEquals("workspace-bom/agent-contracts", target.path)
    }

    @Test
    fun `selection filters targets and refuses an unknown alias`() {
        val m = manifest(source("n2b", "N2"), source("n0a", "N0"))

        val selected = WorkspaceSurfaces.plan(m, setOf("n0a"))
        assertTrue(selected.errors.isEmpty(), selected.errors.toString())
        assertEquals(listOf("n0a"), selected.targets.map { it.alias })

        val unknown = WorkspaceSurfaces.plan(m, setOf("nope"))
        assertTrue(unknown.errors.any { it.contains("unknown alias") }, unknown.errors.toString())
    }

    @Test
    fun `artifact files and index use deterministic names`() {
        val output = root.resolve("surfaces")
        val pom = WorkspaceSurfaces.outputFile(output, "codex-plugin")
        val index = WorkspaceSurfaces.indexFile(output)

        assertEquals("codex-plugin.surface.txt", pom.name)
        assertEquals("index.txt", index.name)
        assertEquals(WorkspaceSurfaces.sha256("abc"), WorkspaceSurfaces.sha256("abc"))
        assertEquals(64, WorkspaceSurfaces.sha256("abc").length)
    }

    @Test
    fun `artifactOf reads the coordinate line of a generated surface`() {
        val surface =
            """
            # GBL-021 — consumer surface (sorted, byte-stable)
            artifact: education.cccp:codex-plugin
            task: ingest
            """.trimIndent() + "\n"

        assertEquals("education.cccp:codex-plugin", WorkspaceSurfaces.artifactOf(surface))
        assertEquals("", WorkspaceSurfaces.artifactOf("# empty\n"))
    }

    @Test
    fun `renderIndex is sorted and marks planned entries`() {
        val entries =
            listOf(
                WorkspaceSurfaces.Collected("b", "b-gradle/b", "b.surface.txt", "2"),
                WorkspaceSurfaces.Collected("a", "a-gradle/a", "a.surface.txt", "1"),
            )

        val rendered = WorkspaceSurfaces.renderIndex(entries, planned = false)

        assertTrue(rendered.indexOf("a\t") < rendered.indexOf("b\t"), rendered)
        assertTrue(rendered.contains("# alias\tbuild\tsurface\tsha256\tstatus"), rendered)
        assertTrue(rendered.contains("\tgenerated"), rendered)
        assertTrue(WorkspaceSurfaces.renderIndex(entries, planned = true).contains("\tplanned"), rendered)
    }
}
