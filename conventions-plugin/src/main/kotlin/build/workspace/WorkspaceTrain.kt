package build.workspace

import build.sources.SourceManifest
import java.io.File

/**
 * GBL-017 US-5 — the **train plan**: the ordered release ceremony, by layer
 * (N0 → N4), with one coordinate/version/tag/ref per artefact.
 *
 * This task **plans and writes the lock** (`release.lock.yml`, D11) but never
 * publishes: publication is the train's act, gated behind the release mode
 * (`workspace.mode`), and wired in a later step. Planning is what makes the
 * ceremony reviewable before anything leaves the workspace.
 */
object WorkspaceTrain {

    data class Step(
        val alias: String,
        val layer: Int,
        val coordinate: String,
        val version: String,
        val tag: String,
        val ref: String?,
    )

    data class Plan(
        val steps: List<Step>,
        val warnings: List<String>,
        val errors: List<String>,
    )

    fun plan(manifest: SourceManifest, versions: Map<String, String>, root: File): Plan {
        val errors = manifest.errors.toMutableList()
        val warnings = mutableListOf<String>()
        val steps = mutableListOf<Step>()

        manifest.entries.values.forEach { source ->
            if (source.mode == "artifact") return@forEach
            val version = versions[source.alias]
            if (version == null) {
                errors += "'${source.alias}' has no version in the catalogue [versions] block"
            }
            val repoDir = File(root, source.repo.substringAfterLast('/'))
            val ref = GitHead.read(repoDir)
            if (ref == null) warnings += "'${source.alias}': no resolvable git HEAD — the train will refresh it"
            steps +=
                Step(
                    alias = source.alias,
                    layer = WorkspaceGraph.layerRank(source.layer),
                    coordinate = "${source.group}:${source.name}:${version ?: "0"}",
                    version = version ?: "0",
                    tag = "v${version ?: "0"}",
                    ref = ref,
                )
        }
        if (steps.any { it.layer < 0 }) errors += "an artefact has an invalid layer"
        return Plan(
            steps.sortedWith(compareBy({ it.layer }, { it.alias })),
            warnings,
            errors,
        )
    }


    /**
     * GBL-021 D21.2 — `release.lock.yml` vs the tags actually pushed. The HTTP
     * proof (200 on POM/JAR) is a CI concern; here the lock must name a real tag
     * per artefact, and the ref must not be `to-resolve`.
     */
    fun verifyLock(lockText: String, tags: Map<String, String>): List<String> {
        val findings = mutableListOf<String>()
        var alias: String? = null
        val seen = mutableMapOf<String, String>()
        lockText.lineSequence().forEach { raw ->
            val line = raw.trim()
            when {
                line.startsWith("  ") && line.endsWith(":") -> alias = line.removePrefix("  ").removeSuffix(":")
                line.startsWith("tag:") -> alias?.let { seen[it] = line.removePrefix("tag:").trim() }
                line.startsWith("ref:") ->
                    if (line.removePrefix("ref:").trim() == "to-resolve") {
                        findings += "'$alias': ref is still 'to-resolve'"
                    }
            }
        }
        seen.forEach { (name, tag) ->
            val pushed = tags[name]
            if (pushed == null) findings += "'$name': no pushed tag recorded"
            else if (pushed != tag) findings += "'$name': lock says $tag, pushed $pushed"
        }
        return findings.sorted()
    }
    /** `release.lock.yml` — immutable manifest of the train (D11, §15.4). */
    fun render(plan: Plan, train: String): String =
        buildString {
            appendLine("version: 1")
            appendLine("# GBL-017 D11 — release train '$train'. One entry per artefact, in")
            appendLine("# publication order (N0 first). A train is green only when every tag is")
            appendLine("# pushed and every artefact answers 200 (verifyTrainLockMatchesTags).")
            appendLine("train: $train")
            appendLine("artifacts:")
            plan.steps.forEach { step ->
                appendLine("  ${step.alias}:")
                appendLine("    layer: ${WorkspaceGraph.layerName(step.layer)}")
                appendLine("    coordinate: ${step.coordinate}")
                appendLine("    tag: ${step.tag}")
                appendLine("    ref: ${step.ref ?: "to-resolve"}")
            }
        }
}
