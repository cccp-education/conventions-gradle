package build.workspace

import build.sources.SourceLock
import build.sources.SourceManifest
import java.io.File

/**
 * GBL-017 D3/D5 — which sources moved since the last green run, and the
 * transitive **closure** (dependencies + dependents) that must be integrated.
 *
 * The base of the diff is the **lock** (`sources.lock.yml`), never `main`:
 * * an explicit selection (`-Pworkspace.affected=…`) wins;
 * * an empty lock means "nothing integrated yet" ⇒ **everything is affected**
 *   (never a silent fallback on `main`);
 * * otherwise a source is affected when its `.git` HEAD differs from the locked
 *   ref, or when it cannot be resolved (conservative).
 *
 * Pure: the git resolution is [GitHead] and the graph is [WorkspaceGraph], so
 * this is unit-tested without a repository.
 */
object WorkspaceAffected {

    data class Entry(
        val alias: String,
        val head: String?,
        val locked: String?,
        val reason: String,
    )

    data class Result(
        val entries: List<Entry>,
        val affected: List<String>,
        val closure: List<String>,
        val edges: List<WorkspaceGraph.Edge>,
        val warnings: List<String>,
        val errors: List<String>,
    ) {
        fun toJson(): String =
            buildString {
                appendLine("{")
                appendLine("  \"version\": 1,")
                appendLine("  \"affected\": [")
                appendLine(affected.joinToString(", ") { "\"" + escape(it) + "\"" }.let { "    $it" })
                appendLine("  ],")
                appendLine("  \"closure\": [")
                appendLine(closure.joinToString(", ") { "\"" + escape(it) + "\"" }.let { "    $it" })
                appendLine("  ],")
                appendLine("  \"edges\": [")
                edges.forEachIndexed { index, edge ->
                    append("    {\"from\": \"${escape(edge.from)}\", \"to\": \"${escape(edge.to)}\"}")
                    appendLine(if (index == edges.lastIndex) "" else ",")
                }
                appendLine("  ],")
                appendLine("  \"artifacts\": [")
                entries.forEachIndexed { index, entry ->
                    append("    {\"alias\": \"${escape(entry.alias)}\", \"head\": ")
                    append(if (entry.head == null) "null" else "\"${escape(entry.head)}\"")
                    append(", \"locked\": ")
                    append(if (entry.locked == null) "null" else "\"${escape(entry.locked)}\"")
                    append(", \"reason\": \"${escape(entry.reason)}\"}")
                    appendLine(if (index == entries.lastIndex) "" else ",")
                }
                appendLine("  ]")
                appendLine("}")
            }

        private fun escape(value: String): String = value.replace("\\", "\\\\").replace("\"", "\\\"")
    }

    fun compute(
        manifest: SourceManifest,
        lock: SourceLock,
        root: File,
        explicit: Set<String>,
    ): Result {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        val entries = mutableListOf<Entry>()

        explicit.forEach { alias ->
            if (alias !in manifest.entries) errors += "affected override '$alias' is not an artifact of sources.yml"
        }

        val noLock = lock.refs.isEmpty() && explicit.isEmpty()
        if (noLock && manifest.entries.isNotEmpty()) {
            warnings += "sources.lock.yml is empty: nothing is integrated yet, every source is affected (D3)"
        }

        manifest.entries.values.sortedBy { it.alias }.forEach { source ->
            val repoDir = File(root, source.repo.substringAfterLast('/'))
            val head = GitHead.read(repoDir)
            val locked = lock.refs[source.alias]
            val reason =
                when {
                    explicit.isNotEmpty() -> if (source.alias in explicit) "explicit" else ""
                    noLock -> "no-lock"
                    locked == null -> {
                        warnings += "'${source.alias}' has no lock entry — treated as affected"
                        "not-locked"
                    }
                    head == null -> {
                        warnings += "'${source.alias}' has no resolvable git HEAD — treated as affected"
                        "no-git"
                    }
                    head != locked -> "moved"
                    else -> ""
                }
            entries += Entry(source.alias, head, locked, reason)
        }

        val affected = entries.filter { it.reason.isNotEmpty() }.map { it.alias }
        val graph = WorkspaceGraph.scan(manifest, root)
        warnings += graph.warnings
        val closure = graph.closureOf(affected.toSet()).toList().sorted()

        return Result(entries, affected, closure, graph.edges.toList().sortedWith(compareBy({ it.from }, { it.to })), warnings, errors)
    }

    /** Reads a bare string array (`affected` or `closure`) of a generated report. */
    fun parseStringArray(text: String, key: String): Set<String> {
        val marker = "\"$key\""
        val start = text.indexOf(marker)
        require(start >= 0) { "affected.json has no '$key' array" }
        val open = text.indexOf('[', start)
        val close = text.indexOf(']', open)
        require(open >= 0 && close > open) { "affected.json: malformed '$key' array" }
        return Regex("\"([^\"]+)\"")
            .findAll(text.substring(open + 1, close))
            .map { it.groupValues[1] }
            .toSet()
    }

    /** Reads the `edges` array (`{"from": "...", "to": "..."}`). */
    fun parseEdges(text: String): List<WorkspaceGraph.Edge> {
        val start = text.indexOf("\"edges\"")
        if (start < 0) return emptyList()
        val open = text.indexOf('[', start)
        val close = text.indexOf(']', open)
        if (open < 0 || close <= open) return emptyList()
        return Regex("\"from\":\\s*\"([^\"]+)\",\\s*\"to\":\\s*\"([^\"]+)\"")
            .findAll(text.substring(open + 1, close))
            .map { WorkspaceGraph.Edge(it.groupValues[1], it.groupValues[2]) }
            .toList()
    }
}
