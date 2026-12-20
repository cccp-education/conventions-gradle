package build.workspace

import build.sources.SourceManifest
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** GBL-017 US-3/US-5 — the lock and the ordered train plan. */
class WorkspaceTrainTest {

    @TempDir
    lateinit var root: File

    private val sha = "c".repeat(40)

    private fun source(alias: String, layer: String) =
        buildString {
            appendLine("  $alias:")
            appendLine("    group: education.cccp")
            appendLine("    name: $alias")
            appendLine("    layer: $layer")
            appendLine("    repo: https://github.com/cccp-education/$alias-gradle")
            appendLine("    subdir: $alias")
            appendLine("    mode: auto")
        }

    private fun gitRepo(alias: String) {
        val git = root.resolve("$alias-gradle/.git")
        git.mkdirs()
        File(git, "HEAD").writeText("ref: refs/heads/main\n")
        File(git, "refs/heads").mkdirs()
        File(git, "refs/heads/main").writeText("$sha\n")
    }

    private fun manifest(vararg entries: String) = SourceManifest.parse("version: 1\nartifacts:\n" + entries.joinToString(""))

    @Test
    fun `the lock pins resolvable heads and omits the others`() {
        gitRepo("b")
        val rendered = WorkspaceLock.render(manifest(source("a", "N0"), source("b", "N2")), root)

        assertEquals(1, rendered.pinned)
        assertTrue(rendered.content.contains("  b:\n    ref: $sha"), rendered.content)
        assertTrue(!rendered.content.contains("  a:"), rendered.content)
        assertTrue(rendered.warnings.single().contains("'a'"), rendered.warnings.toString())
    }

    @Test
    fun `the train is ordered by layer then alias`() {
        gitRepo("n2b")
        gitRepo("n0a")
        gitRepo("n1a")
        val plan =
            WorkspaceTrain.plan(
                manifest(source("n2b", "N2"), source("n0a", "N0"), source("n1a", "N1")),
                mapOf("n0a" to "0.0.1", "n1a" to "0.0.2", "n2b" to "0.0.3"),
                root,
            )

        assertTrue(plan.errors.isEmpty(), plan.errors.toString())
        assertEquals(listOf("n0a", "n1a", "n2b"), plan.steps.map { it.alias })
        assertTrue(WorkspaceTrain.render(plan, "2026-12-17.1").contains("coordinate: education.cccp:n1a:0.0.2"))
    }

    @Test
    fun `the lock prefers the tagged commit over a drifted head`() {
        gitRepo("b")
        val tagged = "d".repeat(40)
        val plan =
            WorkspaceTrain.plan(
                manifest(source("b", "N2")),
                mapOf("b" to "0.0.1"),
                root,
                mapOf("https://github.com/cccp-education/b-gradle" to mapOf("v0.0.1" to tagged)),
            )

        assertEquals(tagged, plan.steps.single().ref)
        assertTrue(plan.warnings.isEmpty(), plan.warnings.toString())
    }

    @Test
    fun `an untagged version falls back to the head with a warning`() {
        gitRepo("b")
        val plan = WorkspaceTrain.plan(manifest(source("b", "N2")), mapOf("b" to "0.0.2"), root)

        assertEquals(sha, plan.steps.single().ref)
        assertTrue(plan.warnings.single().contains("not pushed yet"), plan.warnings.toString())
    }

    @Test
    fun `the train refuses a missing catalogue version`() {
        val plan = WorkspaceTrain.plan(manifest(source("a", "N0")), emptyMap(), root)

        assertTrue(plan.errors.any { it.contains("no version") }, plan.errors.toString())
    }

    @Test
    fun `the lock matches the pushed tags`() {
        val lock =
            """
            version: 1
            train: t1
            artifacts:
              a:
                layer: N0
                coordinate: education.cccp:a:0.0.1
                tag: v0.0.1
                ref: ${"a".repeat(40)}
            """.trimIndent() + "\n"

        assertTrue(WorkspaceTrain.verifyLock(lock, mapOf("a" to "v0.0.1")).isEmpty())
    }

    @Test
    fun `a missing, mismatching or unresolved tag is a finding`() {
        val lock =
            """
            version: 1
            train: t1
            artifacts:
              a:
                tag: v0.0.1
                ref: to-resolve
              b:
                tag: v0.0.2
                ref: ${"b".repeat(40)}
            """.trimIndent() + "\n"

        val findings = WorkspaceTrain.verifyLock(lock, mapOf("b" to "v9.9.9"))

        assertTrue(findings.any { it.contains("'a': ref is still") }, findings.toString())
        assertTrue(findings.any { it.contains("'a': no pushed tag") }, findings.toString())
        assertTrue(findings.any { it.contains("'b': lock says v0.0.2, pushed v9.9.9") }, findings.toString())
    }

    @Test
    fun `the runbook orders the layers and names the publication commands`() {
        gitRepo("n2b")
        gitRepo("n0a")
        val plan =
            WorkspaceTrain.plan(
                manifest(source("n2b", "N2"), source("n0a", "N0")),
                mapOf("n0a" to "0.0.1", "n2b" to "0.0.3"),
                root,
            )

        val runbook = WorkspaceTrain.renderRunbook(plan, "t1")

        assertTrue(runbook.indexOf("## N0") < runbook.indexOf("## N2"), runbook)
        assertTrue(runbook.contains("### n0a — v0.0.1"), runbook)
        assertTrue(runbook.contains("publishAggregationToCentralPortal"), runbook)
        assertTrue(runbook.contains("publishPlugins"), runbook)
    }
}
