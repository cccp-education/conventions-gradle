package build.workspace

import build.sources.SourceManifest
import java.io.File

/**
 * GBL-017 US-3 — the resolution lock: the commit each source was last integrated
 * from (D3). Produced by a **green** integration run; the commit of the file is a
 * CI/manual step, never a Gradle task side effect (§15.4).
 *
 * A source whose `.git` HEAD cannot be resolved is **omitted** with a warning: a
 * fabricated ref would silently make the diff wrong.
 */
object WorkspaceLock {

    data class Rendered(val content: String, val pinned: Int, val warnings: List<String>)

    fun render(manifest: SourceManifest, root: File): Rendered {
        val warnings = mutableListOf<String>()
        val lines = StringBuilder()
        lines.appendLine("version: 1")
        lines.appendLine("# GBL-017 D3 — resolution lock: the commit each internal artefact's source was")
        lines.appendLine("# last integrated from (the base of the affected-subgraph diff).")
        lines.appendLine("# A ref is a 40-hex commit SHA or an annotated tag vX.Y.Z. A branch name is refused.")
        lines.appendLine("artifacts:")
        var pinned = 0
        manifest.entries.values.sortedBy { it.alias }.forEach { source ->
            val repoDir = File(root, source.repo.substringAfterLast('/'))
            val head = GitHead.read(repoDir)
            if (head == null) {
                warnings += "'${source.alias}': no resolvable git HEAD — omitted from the lock"
            } else {
                lines.appendLine("  ${source.alias}:")
                lines.appendLine("    ref: $head")
                pinned++
            }
        }
        if (pinned == 0) lines.appendLine("  {}")
        return Rendered(lines.toString(), pinned, warnings)
    }
}
