package build.workspace

/**
 * GBL-026 US-1 — tag ↔ commit identity for a release train.
 *
 * `git ls-remote --tags` emits `<tagObject>\trefs/tags/vX` then
 * `<commit>\trefs/tags/vX^{}` for an annotated tag, and a single line for a
 * lightweight tag. The dereferenced `^{}` commit is the one consumers build
 * from; the lock's `ref` must match it. A moved tag is a release-integrity
 * failure even when the tag name still exists.
 */
object TagCommitIdentity {
    data class LockEntry(
        val alias: String,
        val tag: String,
        val ref: String,
    )

    /** Parses the `artifacts:` blocks of `release.lock.yml` (alias → tag/ref). */
    fun parseLock(lockText: String): List<LockEntry> {
        val entries = mutableListOf<LockEntry>()
        var alias: String? = null
        var tag: String? = null
        var ref: String? = null

        fun flush() {
            val currentAlias = alias ?: return
            val currentTag = tag ?: return
            entries += LockEntry(currentAlias, currentTag, ref ?: "to-resolve")
        }

        lockText.lineSequence().forEach { raw ->
            val line = raw.trim()
            when {
                raw.startsWith("  ") && !raw.startsWith("    ") && line.endsWith(":") -> {
                    flush()
                    alias = line.removeSuffix(":")
                    tag = null
                    ref = null
                }
                line.startsWith("tag:") -> tag = line.removePrefix("tag:").trim()
                line.startsWith("ref:") -> ref = line.removePrefix("ref:").trim()
            }
        }
        flush()
        return entries
    }

    /**
     * `git ls-remote --tags` output → `tag → commit`. The dereferenced `^{}`
     * line wins over the tag object for annotated tags; a lightweight tag keeps
     * its only line.
     */
    fun parseRemoteTags(text: String): Map<String, String> {
        val commits = linkedMapOf<String, String>()
        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty()) return@forEach
            val parts = line.split(Regex("\\s+"), limit = 2)
            if (parts.size != 2) return@forEach
            val sha = parts[0]
            val ref = parts[1]
            if (!ref.startsWith("refs/tags/")) return@forEach
            val name = ref.removePrefix("refs/tags/")
            if (name.endsWith("^{}")) {
                commits[name.removeSuffix("^{}")] = sha
            } else if (name !in commits) {
                commits[name] = sha
            }
        }
        return commits
    }

    /** Every lock entry must name a pushed tag whose dereferenced commit is `ref`. */
    fun verify(
        lockText: String,
        refs: Map<String, String>,
    ): List<String> {
        val findings = mutableListOf<String>()
        parseLock(lockText).forEach { entry ->
            val commit = refs[entry.tag]
            when {
                entry.ref == "to-resolve" ->
                    findings += "'${entry.alias}': ref is still 'to-resolve'"
                commit == null ->
                    findings += "'${entry.alias}': tag '${entry.tag}' is not pushed"
                !commit.equals(entry.ref, ignoreCase = true) ->
                    findings +=
                        "'${entry.alias}': tag '${entry.tag}' points to $commit, lock ref is ${entry.ref}"
            }
        }
        return findings.sorted()
    }
}
