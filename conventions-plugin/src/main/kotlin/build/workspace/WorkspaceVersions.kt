package build.workspace

import build.catalogue.CatalogueProjection

/**
 * GBL-022 D22 — the version is **published state**, never a dev input.
 *
 * * `workspaceNextVersion` reads (patch +1), it never writes.
 * * `workspaceBump` is the **only** writer: it bumps the catalogue and declares the
 *   intent in `release/pending.yml`.
 * * `workspaceTrain` publishes, proves propagation, then updates the catalogue —
 *   a catalogue never declares a version Central does not serve.
 * * `verifyVersionPinned` refuses any catalogue difference not declared in the
 *   pending file.
 *
 * Pure: every rule is unit-tested without a build.
 */
object WorkspaceVersions {

    data class Pending(val reason: String, val artifacts: Map<String, Pair<String, String>>) {
        fun toVersions(): Map<String, String> = artifacts.mapValues { it.value.second }
    }

    /** `0.0.47 → 0.0.48`; a `v` prefix (JitPack tags) is preserved. `null` if not x.y.z. */
    fun nextPatch(version: String): String? {
        val prefix = if (version.startsWith("v")) "v" else ""
        val core = coreVersion(version) ?: return null
        val numbers = core.split('.').map { it.toInt() }
        return "$prefix${numbers[0]}.${numbers[1]}.${numbers[2] + 1}"
    }

    /** A plain `x.y.z` (an optional `v` prefix is accepted); `null` otherwise. */
    fun coreVersion(version: String): String? {
        val core = version.removePrefix("v").substringBefore('-')
        val parts = core.split('.')
        if (parts.size != 3) return null
        if (!parts.all { it.toIntOrNull() != null }) return null
        return core
    }

    /**
     * GBL-022 D22 — the raw value to write for an alias: an explicit target
     * (`-Pworkspace.bump.<alias>=x.y.z`) wins over the next patch, so the local
     * loop is never constrained by a fixed increment. The catalogue `v` prefix
     * (JitPack tags) is preserved. `null` when the explicit target is not x.y.z.
     */
    fun resolveTarget(currentRaw: String, explicit: String?): String? {
        val prefix = if (currentRaw.startsWith("v")) "v" else ""
        if (explicit == null) return nextPatch(currentRaw)
        return coreVersion(explicit)?.let { prefix + it }
    }

    /** Replaces the value of `alias = "…"` lines *inside `[versions]`*, and nothing else. */
    fun bump(text: String, bumps: Map<String, String>): String {
        var inVersions = false
        return text.lineSequence().joinToString("\n") { line ->
            val trimmed = line.trim()
            when {
                trimmed.startsWith("[") -> {
                    inVersions = trimmed == "[versions]"
                    line
                }
                inVersions && trimmed.isNotEmpty() && !trimmed.startsWith("#") -> {
                    val alias = trimmed.substringBefore('=').trim()
                    val replacement = bumps[alias]
                    if (replacement != null && line.contains('=')) {
                        val prefix = line.substringBefore('=') + "= \""
                        "$prefix$replacement\""
                    } else {
                        line
                    }
                }
                else -> line
            }
        }
    }

    fun renderPending(pending: Pending): String =
        buildString {
            appendLine("version: 1")
            appendLine("# GBL-022 — bump intent. The catalogue may declare these versions only")
            appendLine("# once the train has published them and awaitPropagation proved them (D22).")
            appendLine("reason: \"${pending.reason.replace("\"", "'")}\"")
            appendLine("artifacts:")
            pending.artifacts.toSortedMap().forEach { (alias, pair) ->
                appendLine("  $alias:")
                appendLine("    from: ${pair.first}")
                appendLine("    to: ${pair.second}")
            }
        }

    fun parsePending(text: String): Pending {
        var reason = ""
        val artifacts = linkedMapOf<String, Pair<String, String>>()
        var alias: String? = null
        var from: String? = null
        var to: String? = null
        fun flush() {
            val current = alias
            if (current != null && from != null && to != null) artifacts[current] = from!! to to!!
            alias = null
            from = null
            to = null
        }
        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            when {
                line.startsWith("reason:") -> reason = line.removePrefix("reason:").trim().trim('"')
                raw.startsWith("  ") && !raw.startsWith("    ") && line.endsWith(":") -> {
                    flush()
                    alias = line.removeSuffix(":")
                }
                line.startsWith("from:") -> from = line.removePrefix("from:").trim()
                line.startsWith("to:") -> to = line.removePrefix("to:").trim()
            }
        }
        flush()
        return Pending(reason, artifacts)
    }

    /**
     * Every catalogue version that differs from the last published lock must be
     * declared in the pending file. No lock ⇒ the guard is inactive (warning).
     */
    fun verifyPinned(
        current: Map<String, String>,
        locked: Map<String, String>?,
        pending: Map<String, String>,
    ): List<String> {
        if (locked == null) return emptyList()
        val findings = mutableListOf<String>()
        current.forEach { (alias, version) ->
            val published = locked[alias] ?: return@forEach
            val declared = pending[alias]
            if (version != published && declared != version) {
                findings +=
                    "'$alias' is $version but the last published version is $published " +
                        "and no release/pending.yml declares it (run workspaceBump)"
            }
        }
        pending.forEach { (alias, version) ->
            val declaredNow = current[alias]
            if (declaredNow != null && declaredNow != version) {
                findings += "'$alias' pending says $version, catalogue says $declaredNow (stale pending)"
            }
        }
        return findings.sorted()
    }

    /** Versions from a `release.lock.yml` (`coordinate: g:a:v` per artefact). */
    fun versionsFromLock(lockText: String): Map<String, String> =
        PropagationProbe.parseLock(lockText).associate { it.alias to it.coordinate.substringAfterLast(':') }

    /** Versions from a catalogue `[versions]`, `v` prefix removed (published coordinate). */
    fun versionsFromCatalogue(catalogueText: String): Map<String, String> =
        CatalogueProjection.versions(catalogueText).mapValues { (_, v) -> v.removePrefix("v") }
}
