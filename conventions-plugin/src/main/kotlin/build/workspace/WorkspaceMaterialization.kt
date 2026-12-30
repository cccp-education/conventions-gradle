package build.workspace

import build.sources.SourceLock
import build.sources.SourceManifest
import java.io.File

/**
 * CNV-22.2 — pure domain of source materialization (D2).
 *
 * The domain owns the policies; the process invocations live in
 * [GitRepositoryMaterializer] and the Gradle wiring in
 * [MaterializeWorkspaceSourcesTask]. No Gradle type is referenced here, so every
 * decision is unit-testable without a build or a network.
 *
 * Responsibilities:
 *  * derive the cache key of a repository from its URL (`sources.yml` `repo`);
 *  * group aliases by repository (contracts share `workspace-bom`) and refuse
 *    conflicting refs for the same repository;
 *  * validate supplied refs (40-hex SHA or `vX.Y.Z` tag — never a branch);
 *  * parse `git ls-remote <url> HEAD` (and a dereferenced tag lookup);
 *  * describe the repository-local cache layout and decide whether a cached
 *    checkout is reusable or must be reassigned to the remote SHA;
 *  * render the run lock (`sources.ci.lock.yml`, canonical [SourceLock] shape).
 */
object WorkspaceMaterialization {

    private val SHA = Regex("^[0-9a-f]{40}$")
    private val TAG = Regex("^v\\d+\\.\\d+\\.\\d+$")
    private val REPO_KEY = Regex("^[A-Za-z0-9._-]+$")
    private val VALID_MODES = setOf("source", "artifact", "auto")

    /** A repository grouped from one or several `sources.yml` aliases. */
    data class RepositoryPlan(
        val key: String,
        val url: String,
        val aliases: List<String>,
        /** Explicit pinned ref (lock or override); `null` means resolve remote HEAD. */
        val ref: String?,
    )

    data class Plan(
        val repositories: List<RepositoryPlan>,
        val errors: List<String>,
        val warnings: List<String> = emptyList(),
    )

    /**
     * Repository cache key: the last URL segment without `.git`
     * (`https://github.com/cccp-education/workspace-bom` → `workspace-bom`).
     * Returns `null` when no safe key can be derived.
     */
    fun repoKey(repoUrl: String): String? {
        val trimmed = repoUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) return null
        val segment = trimmed.substringAfterLast('/').substringAfterLast(':')
        val key = segment.removeSuffix(".git")
        if (key.isEmpty() || key == "." || key == ".." || !REPO_KEY.matches(key)) return null
        return key
    }

    fun isSha(ref: String): Boolean = SHA.matches(ref)

    fun isTag(ref: String): Boolean = TAG.matches(ref)

    /** Only a 40-hex commit SHA or a `vX.Y.Z` tag is pinned; a branch is not. */
    fun isPinnedRef(ref: String): Boolean = isSha(ref) || isTag(ref)

    /**
     * Builds the materialization plan from the provenance manifest and optional
     * refs sources.
     *
     * Ref precedence per alias: [overrides] (explicit per-alias) then [lock].
     * When a [lock] is supplied it is a complete refs source: an alias missing
     * from it is an error (omit the lock to resolve remote HEAD instead). Every
     * supplied ref must be a pinned SHA or tag; a branch is refused.
     *
     * `mode: artifact` aliases are skipped: they resolve from a published
     * artefact and are never materialized (same escape hatch as
     * [WorkspaceComposite.plan]). A supplied lock or override that targets an
     * `artifact` alias is an inconsistent request and is reported as an error.
     * Any mode outside `source|artifact|auto` is refused explicitly.
     */
    fun plan(
        manifest: SourceManifest,
        lock: SourceLock? = null,
        overrides: Map<String, String> = emptyMap(),
    ): Plan {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        errors += manifest.errors
        if (manifest.version >= 0 && manifest.version != SourceManifest.SUPPORTED_VERSION) {
            errors += "manifest version must be ${SourceManifest.SUPPORTED_VERSION} (was ${manifest.version})"
        }
        if (manifest.entries.isEmpty()) errors += "manifest declares no artefact"

        if (lock != null) {
            errors += lock.errors
            if (lock.version >= 0 && lock.version != SourceLock.SUPPORTED_VERSION) {
                errors += "lock version must be ${SourceLock.SUPPORTED_VERSION} (was ${lock.version})"
            }
            lock.refs.forEach { (alias, ref) ->
                val entry = manifest.entries[alias]
                if (entry == null) {
                    errors += "'$alias': lock entry is not declared in sources.yml"
                } else if (entry.mode == "artifact") {
                    errors +=
                        "'$alias': lock entry targets mode 'artifact', which is not materialized " +
                            "(remove it from the lock)"
                }
                if (ref.isNotBlank()) validatePinned(alias, ref.trim(), "lock ref", errors)
            }
        }

        overrides.forEach { (alias, rawRef) ->
            val entry = manifest.entries[alias]
            if (entry == null) {
                errors += "'$alias': ref override targets an alias not declared in sources.yml"
            } else if (entry.mode == "artifact") {
                errors +=
                    "'$alias': ref override targets mode 'artifact', which is not materialized " +
                        "(remove the override)"
            }
            val ref = rawRef.trim()
            if (ref.isEmpty()) {
                errors += "'$alias': blank ref override"
            } else {
                validatePinned(alias, ref, "ref override", errors)
            }
        }

        val groups = linkedMapOf<String, Group>()
        manifest.entries.values.sortedBy { it.alias }.forEach { entry ->
            if (entry.mode == "artifact") return@forEach
            if (entry.mode !in VALID_MODES) {
                errors +=
                    "'${entry.alias}': unsupported mode '${entry.mode}' " +
                        "(expected source, artifact or auto)"
                return@forEach
            }
            val key = repoKey(entry.repo)
            if (key == null) {
                errors += "'${entry.alias}': cannot derive a repository key from repo '${entry.repo}'"
                return@forEach
            }
            val normalizedUrl = normalizeUrl(entry.repo)
            val group =
                groups.getOrPut(key) {
                    Group(key = key, url = entry.repo.trim(), normalizedUrl = normalizedUrl)
                }
            if (group.normalizedUrl != normalizedUrl) {
                errors +=
                    "repository '$key' is declared with conflicting URLs: " +
                        "'${group.url}' and '${entry.repo}'"
            }
            group.aliases += entry.alias

            val override = overrides[entry.alias]?.trim()?.takeIf { it.isNotEmpty() }
            val locked = lock?.refs?.get(entry.alias)?.trim()?.takeIf { it.isNotEmpty() }
            val ref =
                when {
                    override != null -> override
                    lock != null -> {
                        if (locked != null) {
                            locked
                        } else {
                            errors +=
                                "'${entry.alias}': no ref in the provided lock " +
                                    "(add it or omit the lock to resolve remote HEAD)"
                            null
                        }
                    }
                    else -> null
                }
            if (ref != null) group.refByAlias[entry.alias] = ref
        }

        val repositories =
            groups.values.sortedBy { it.key }.map { group ->
                val distinct = group.refByAlias.values.toSet()
                val ref =
                    when (distinct.size) {
                        0 -> null
                        1 -> distinct.single()
                        else -> {
                            val detail =
                                group.refByAlias.entries.joinToString(", ") { (alias, ref) -> "$alias=$ref" }
                            errors += "repository '${group.key}' is requested at conflicting refs: $detail"
                            null
                        }
                    }
                RepositoryPlan(
                    key = group.key,
                    url = group.url,
                    aliases = group.aliases.sorted(),
                    ref = ref,
                )
            }
        return Plan(repositories = repositories, errors = errors, warnings = warnings)
    }

    /** Parses `git ls-remote <url> HEAD` (`<sha>\tHEAD`) into a lowercase SHA. */
    fun parseLsRemoteHead(output: String): String? {
        output.lineSequence().forEach { raw ->
            val parts = raw.trim().split(Regex("\\s+"), limit = 2)
            if (parts.size == 2 && parts[1] == "HEAD") {
                val sha = parts[0].lowercase()
                if (SHA.matches(sha)) return sha
            }
        }
        return null
    }

    /**
     * Resolves a full ref (e.g. `refs/tags/v1.2.3`) from a `git ls-remote`
     * output. The peeled `^{}` line (commit for an annotated tag) wins over the
     * tag object line.
     */
    fun parseLsRemoteRef(
        output: String,
        ref: String,
    ): String? {
        var direct: String? = null
        var peeled: String? = null
        output.lineSequence().forEach { raw ->
            val parts = raw.trim().split(Regex("\\s+"), limit = 2)
            if (parts.size != 2) return@forEach
            val sha = parts[0].lowercase().takeIf { SHA.matches(it) } ?: return@forEach
            when (parts[1]) {
                "$ref^{}" -> peeled = sha
                ref -> if (direct == null) direct = sha
            }
        }
        return peeled ?: direct
    }

    /**
     * Repository-local cache layout (CNV-22.2): mirrors, checkouts, SHA pointers.
     *
     * Concurrency limit (documented, not over-engineered): each repository owns
     * one shared slot (`checkouts/<repo>`, `repos/<repo>.git`, `refs/<repo>.sha`).
     * Two parallel materializations sharing the same cache root can race on that
     * slot; there is no cross-process lock. Parallel CI jobs must use distinct
     * workspaces/cache roots or serialize materialization.
     */
    data class CacheLayout(val root: File) {
        fun repositoryMirror(key: String): File = keyed(key, "repos", "$key.git")

        fun repositoryCheckout(key: String): File = keyed(key, "checkouts", key)

        fun repositoryShaPointer(key: String): File = keyed(key, "refs", "$key.sha")

        private fun keyed(
            key: String,
            directory: String,
            name: String,
        ): File {
            require(REPO_KEY.matches(key)) { "invalid repository cache key '$key'" }
            return File(File(root, directory), name)
        }
    }

    sealed interface CacheDecision {
        /** Remote SHA equals the cached pointer and the checkout is present. */
        data object Unchanged : CacheDecision

        /** No mirror yet: clone the repository and create the checkout. */
        data class Clone(val sha: String) : CacheDecision

        /** Mirror exists but the target moved or the checkout is missing. */
        data class Refresh(val sha: String, val previousSha: String?) : CacheDecision
    }

    /**
     * Decides whether the cache slot can be reused as is (`Unchanged`), needs a
     * fresh mirror/checkout (`Clone`), or must be fetched and reassigned to the
     * new remote SHA (`Refresh`).
     *
     * `Unchanged` requires the **actual checkout HEAD** ([checkoutHeadSha]) to
     * equal the target SHA, not only the cached SHA pointer: a desynchronized or
     * corrupted checkout (`checkoutHeadSha` null or different) is always
     * refreshed/reassigned to the target instead of being reused.
     */
    fun decide(
        targetSha: String,
        cachedSha: String?,
        checkoutPresent: Boolean,
        mirrorPresent: Boolean,
        checkoutHeadSha: String?,
    ): CacheDecision {
        val target = targetSha.trim().lowercase()
        require(SHA.matches(target)) { "target SHA must be a 40-hex commit id (was '$targetSha')" }
        val cached = cachedSha?.trim()?.lowercase()
        val head = checkoutHeadSha?.trim()?.lowercase()
        if (mirrorPresent && checkoutPresent && cached == target && head == target) {
            return CacheDecision.Unchanged
        }
        if (!mirrorPresent) return CacheDecision.Clone(target)
        return CacheDecision.Refresh(sha = target, previousSha = cached)
    }

    /** Reads a `<repo>.sha` pointer; invalid content is ignored (cache miss). */
    fun parseShaPointer(text: String): String? {
        val value = text.trim().lowercase()
        return value.takeIf { SHA.matches(it) }
    }

    /**
     * Renders the run lock (`sources.ci.lock.yml`) in the canonical [SourceLock]
     * shape (`version: 1` / `artifacts:` / `alias:` + `ref:`), so it can be fed
     * back through `-Pworkspace.sources.refs=<file>`.
     */
    fun renderLock(refs: Map<String, String>): String =
        buildString {
            appendLine("version: 1")
            appendLine("# CNV-22.2 — run lock of materialized sources: alias -> resolved commit SHA.")
            appendLine("# Generated by workspaceMaterializeSources; a branch is never written here.")
            if (refs.isEmpty()) {
                appendLine("artifacts: {}")
            } else {
                appendLine("artifacts:")
                refs.toSortedMap().forEach { (alias, sha) ->
                    appendLine("  $alias:")
                    appendLine("    ref: ${sha.trim().lowercase()}")
                }
            }
        }

    private fun validatePinned(
        alias: String,
        ref: String,
        source: String,
        errors: MutableList<String>,
    ) {
        if (!isPinnedRef(ref)) {
            errors +=
                "'$alias': $source '$ref' must be a 40-hex commit SHA or a vX.Y.Z tag " +
                    "(a branch is not reproducible)"
        }
    }

    private fun normalizeUrl(url: String): String =
        url.trim().trimEnd('/').removeSuffix(".git")

    private class Group(
        val key: String,
        val url: String,
        val normalizedUrl: String,
    ) {
        val aliases = mutableListOf<String>()
        val refByAlias = linkedMapOf<String, String>()
    }
}
