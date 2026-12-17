package build.workspace

import build.sources.SourceManifest
import java.io.File

/**
 * GBL-017 US-3 — the dependency graph of the internal artefacts, derived from
 * each source's build files (the pins *are* the edges, D5), and the two graph
 * guards: layer monotonicity (an inversion N1→N2 is caught before the cycle) and
 * acyclicity.
 *
 * The scan is text-based on `build.gradle.kts`/`settings.gradle.kts` and matches
 * the two ways a build names another internal artefact:
 *  * catalogue accessors `libs.<alias dotted>` / `ws.<alias dotted>`
 *    (`codebase-plugin` → `libs.codebase.plugin`);
 *  * the published coordinate `education.cccp:<name>` (and `...build:`).
 *
 * A false negative is harmless: the generated umbrella's
 * `verifyNoRemoteInternalResolution` fails loudly when a needed source is
 * missing. A false positive only widens the subgraph (safe).
 */
object WorkspaceGraph {

    data class Edge(val from: String, val to: String)

    data class Graph(
        val edges: Set<Edge>,
        val warnings: List<String>,
    ) {
        fun dependencies(alias: String): Set<String> = edges.filter { it.from == alias }.map { it.to }.toSet()

        fun dependents(alias: String): Set<String> = edges.filter { it.to == alias }.map { it.from }.toSet()

        /**
         * Forward closure (what the seeds need to build) ∪ reverse closure (who
         * consumes the seeds, to integrate them), each direction taken
         * separately: the dependents of a *dependency* are not affected.
         */
        fun closureOf(seeds: Set<String>): Set<String> {
            // Integrate the consumers of what moved, then build everything those
            // consumers need: the subgraph must be closed under dependencies or the
            // umbrella cannot build (verifyNoRemoteInternalResolution is the proof).
            val integrated = seeds + directional(seeds, ::dependents)
            return integrated + directional(integrated, ::dependencies)
        }

        private fun directional(seeds: Set<String>, next: (String) -> Set<String>): Set<String> {
            val seen = linkedSetOf<String>()
            val queue = ArrayDeque(seeds)
            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                if (!seen.add(current)) continue
                next(current).forEach { if (it !in seen) queue.addLast(it) }
            }
            return seen
        }

        fun layers(manifest: SourceManifest): Map<String, Int> =
            manifest.entries.values.associate { it.alias to layerRank(it.layer) }
    }

    fun scan(manifest: SourceManifest, root: File): Graph {
        val warnings = mutableListOf<String>()
        val byAlias = manifest.entries
        val edges = linkedSetOf<Edge>()

        byAlias.values.forEach { source ->
            val repoDir = File(root, source.repo.substringAfterLast('/'))
            val directory =
                if (source.subdir.isBlank() || source.subdir == repoDir.name) repoDir else File(repoDir, source.subdir)
            val files = listOf(File(directory, "build.gradle.kts"), File(directory, "settings.gradle.kts"))
            val text =
                stripComments(files.filter { it.isFile }.joinToString("\n") { it.readText() })
            if (text.isEmpty()) {
                warnings += "no build file for '${source.alias}' at ${directory.path} — no edges derived"
                return@forEach
            }
            byAlias.values.forEach { candidate ->
                if (candidate.alias == source.alias) return@forEach
                if (mentions(text, candidate)) edges += Edge(source.alias, candidate.alias)
            }
        }
        return Graph(edges, warnings)
    }

    fun monotonicityFindings(graph: Graph, layers: Map<String, Int>): List<String> =
        graph.edges
            .mapNotNull { edge ->
                val from = layers[edge.from] ?: return@mapNotNull null
                val to = layers[edge.to] ?: return@mapNotNull null
                if (to > from) {
                    "layer inversion: '${edge.from}' (${layerName(from)}) depends on '${edge.to}' (${layerName(to)})"
                } else {
                    null
                }
            }.sorted()

    fun cycleFindings(graph: Graph): List<String> {
        val findings = mutableListOf<String>()
        val visiting = mutableSetOf<String>()
        val visited = mutableSetOf<String>()

        fun visit(alias: String, path: List<String>) {
            if (alias in visited) return
            if (!visiting.add(alias)) {
                findings += "dependency cycle: ${(path + alias).joinToString(" -> ")}"
                return
            }
            graph.dependencies(alias).sorted().forEach { visit(it, path + alias) }
            visiting.remove(alias)
            visited += alias
        }

        graph.edges.map { it.from }.toSortedSet().forEach { visit(it, emptyList()) }
        return findings.distinct().sorted()
    }

    fun layerRank(layer: String): Int = layer.removePrefix("N").toIntOrNull() ?: -1

    fun layerName(rank: Int): String = "N$rank"


    /** Comments mention other artefacts (history notes): they are not edges. */
    private fun stripComments(text: String): String =
        text.replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), " ")
            .lineSequence()
            .joinToString("\n") { it.substringBefore("//") }

    private fun mentions(text: String, candidate: SourceManifest.SourceEntry): Boolean {
        val dotted = candidate.alias.replace('-', '.')
        val tokens =
            listOf(
                "libs.$dotted",
                "ws.$dotted",
                "libs.plugins.$dotted",
                "${candidate.group}:${candidate.name}",
            )
        return tokens.any { token ->
            val index = text.indexOf(token)
            index >= 0 && !isIdentifierChar(text.getOrNull(index + token.length))
        }
    }

    private fun isIdentifierChar(char: Char?): Boolean = char != null && (char.isLetterOrDigit() || char == '_')
}
