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
        val repo: String,
        val subdir: String,
    )

    data class Plan(
        val steps: List<Step>,
        val warnings: List<String>,
        val errors: List<String>,
    )

    /**
     * GBL-026 US-1 — the lock `ref` is the commit **the tag points at**, not the
     * working-tree HEAD. A repo keeps living after a release (docs commits), so
     * a HEAD-based ref made `verifyTagCommitIdentity` structurally red. When the
     * `git ls-remote --tags` snapshot knows the tag, its dereferenced commit
     * wins; a version not pushed yet (the artefact this train releases) falls
     * back to HEAD, as before.
     */
    fun plan(
        manifest: SourceManifest,
        versions: Map<String, String>,
        root: File,
        refsByRepo: Map<String, Map<String, String>> = emptyMap(),
    ): Plan {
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
            val tag = "v${version ?: "0"}"
            val head = GitHead.read(repoDir)
            val tagged = refsByRepo[source.repo]?.get(tag)
            val ref = tagged ?: head
            if (ref == null) {
                warnings += "'${source.alias}': no resolvable git HEAD — the train will refresh it"
            } else if (tagged == null) {
                warnings +=
                    "'${source.alias}': tag '$tag' is not pushed yet — ref falls back to the working-tree HEAD"
            }
            steps +=
                Step(
                    alias = source.alias,
                    layer = WorkspaceGraph.layerRank(source.layer),
                    coordinate = "${source.group}:${source.name}:${version ?: "0"}",
                    version = version ?: "0",
                    tag = tag,
                    ref = ref,
                    repo = source.repo,
                    subdir = source.subdir,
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
                raw.startsWith("  ") && line.endsWith(":") && !raw.startsWith("    ") ->
                    alias = line.removeSuffix(":")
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

    /** GBL-021 D21.2 — the ordered runbook a train executes (one block per artefact). */
    fun renderRunbook(plan: Plan, train: String): String =
        buildString {
            appendLine("# Release train $train — ordered runbook (N0 first)")
            appendLine()
            appendLine("Each artefact: publish to Central (nmcp) and, if it is a Gradle plugin,")
            appendLine("to the Plugin Portal — from *its* build, at the tagged commit.")
            appendLine()
            plan.steps
                .groupBy { it.layer }
                .toSortedMap()
                .forEach { (layer, steps) ->
                    appendLine("## ${WorkspaceGraph.layerName(layer)}")
                    steps.forEach { step ->
                        appendLine()
                        appendLine("### ${step.alias} — ${step.tag}")
                        appendLine("- repo: ${step.repo}")
                        appendLine("- subdir: ${step.subdir}")
                        appendLine("- coordinate: ${step.coordinate}")
                        appendLine("- ref: ${step.ref ?: "to-resolve"}")
                        appendLine("- publish: `./gradlew publishAggregationToCentralPortal --no-daemon`")
                        appendLine("  (plugins: also `./gradlew publishPlugins`)")
                    }
                    appendLine()
                }
        }
}
