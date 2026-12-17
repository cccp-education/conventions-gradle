package build.workspace

import build.sources.SourceLock
import build.sources.SourceManifest
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * GBL-017 US-2b — the affected-sources computation: lock vs `.git` HEAD, empty
 * lock = everything, explicit selection wins, unresolvable HEAD is conservative.
 */
class WorkspaceAffectedTest {

    @TempDir
    lateinit var root: File

    private val shaA = "a".repeat(40)
    private val shaB = "b".repeat(40)

    private fun gitRepo(name: String, sha: String, packed: Boolean = false) {
        val git = root.resolve(name).resolve(".git")
        git.mkdirs()
        File(git, "HEAD").writeText("ref: refs/heads/main\n")
        if (packed) {
            File(git, "packed-refs").writeText("# pack-refs with: peeled fully-peeled\n$sha refs/heads/main\n")
        } else {
            File(git, "refs/heads").mkdirs()
            File(git, "refs/heads/main").writeText("$sha\n")
        }
    }

    private fun manifest() =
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
          codebase-plugin:
            group: education.cccp
            name: codebase-plugin
            layer: N1
            repo: https://github.com/cccp-education/codebase-gradle
            subdir: codebase-plugin
            mode: auto
        """.trimIndent() + "\n"

    private fun lock(vararg refs: Pair<String, String>) =
        "version: 1\nartifacts:\n" +
            refs.joinToString("") { (alias, ref) -> "  $alias:\n    ref: $ref\n" }

    private fun compute(lockText: String, explicit: Set<String> = emptySet()) =
        WorkspaceAffected.compute(
            SourceManifest.parse(manifest()),
            SourceLock.parse(lockText),
            root,
            explicit,
        )

    @Test
    fun `reads a loose ref and a packed ref`() {
        gitRepo("codex-gradle", shaA)
        gitRepo("codebase-gradle", shaB, packed = true)

        assertEquals(shaA, GitHead.read(root.resolve("codex-gradle")))
        assertEquals(shaB, GitHead.read(root.resolve("codebase-gradle")))
    }

    @Test
    fun `an empty lock affects everything`() {
        gitRepo("codex-gradle", shaA)
        gitRepo("codebase-gradle", shaA)

        val result = compute("version: 1\nartifacts: {}\n")

        assertEquals(listOf("codebase-plugin", "codex-plugin"), result.affected)
        assertTrue(result.warnings.any { it.contains("empty") }, result.warnings.toString())
    }

    @Test
    fun `a moved source is affected, a stable one is not`() {
        gitRepo("codex-gradle", shaB)
        gitRepo("codebase-gradle", shaA)

        val result = compute(lock("codex-plugin" to shaA, "codebase-plugin" to shaA))

        assertEquals(listOf("codex-plugin"), result.affected)
        assertEquals("moved", result.entries.single { it.alias == "codex-plugin" }.reason)
        assertEquals("", result.entries.single { it.alias == "codebase-plugin" }.reason)
    }

    @Test
    fun `an unlockable source is conservatively affected`() {
        // no git checkout at all
        val result = compute(lock("codex-plugin" to shaA, "codebase-plugin" to shaA))

        assertEquals(listOf("codebase-plugin", "codex-plugin"), result.affected)
        assertEquals("no-git", result.entries.first().reason)
    }

    @Test
    fun `an explicit selection wins and is validated`() {
        gitRepo("codex-gradle", shaA)
        gitRepo("codebase-gradle", shaA)

        val result = compute(lock("codex-plugin" to shaA, "codebase-plugin" to shaA), explicit = setOf("codex-plugin"))

        assertEquals(listOf("codex-plugin"), result.affected)
        assertEquals("explicit", result.entries.single { it.alias == "codex-plugin" }.reason)

        val invalid = compute("version: 1\nartifacts: {}\n", explicit = setOf("nope"))
        assertTrue(invalid.errors.single().contains("not an artifact"), invalid.errors.toString())
    }

    @Test
    fun `the report round-trips its affected array`() {
        gitRepo("codex-gradle", shaB)
        gitRepo("codebase-gradle", shaA)
        val result = compute(lock("codex-plugin" to shaA, "codebase-plugin" to shaA))

        val json = result.toJson()

        assertEquals(setOf("codex-plugin"), WorkspaceAffected.parseStringArray(json, "affected"))
        assertEquals(setOf("codex-plugin"), WorkspaceAffected.parseStringArray(json, "closure"))
        assertTrue(json.contains("\"locked\": \"$shaA\""), json)
    }
}
