package build.sources

/**
 * GBL-017 D3 — strict parser for `sources.lock.yml`, the resolution lock.
 *
 * ```
 * version: 1
 * artifacts:
 *   alias:
 *     ref: <40-hex-sha | vX.Y.Z>
 * ```
 *
 * A ref is a commit SHA or an annotated tag, never a branch: a branch makes the
 * integration non-reproducible and races with the parallel sessions.
 */
data class SourceLock(
    val version: Int,
    val refs: Map<String, String>,
    val errors: List<String>,
) {
    companion object {
        const val SUPPORTED_VERSION = 1

        fun parse(text: String): SourceLock {
            var version = -1
            val refs = linkedMapOf<String, String>()
            val errors = mutableListOf<String>()
            var current: String? = null
            var inArtifacts = false

            text.split("\n").forEachIndexed { index, raw ->
                val lineNumber = index + 1
                val line = raw.removeSuffix("\r")
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEachIndexed

                if (!inArtifacts) {
                    when {
                        trimmed.startsWith("version:") -> {
                            val value = trimmed.removePrefix("version:").trim()
                            version =
                                value.toIntOrNull() ?: run {
                                    errors += "line $lineNumber: version must be an integer (was '$value')"
                                    -1
                                }
                        }
                        trimmed == "artifacts:" || trimmed == "artifacts: {}" -> inArtifacts = true
                        else -> errors += "line $lineNumber: expected 'version:', 'artifacts:' or 'artifacts: {}'"
                    }
                    return@forEachIndexed
                }

                when {
                    line.startsWith("    ") -> {
                        if (current == null) {
                            errors += "line $lineNumber: 'ref' without an entry"
                            return@forEachIndexed
                        }
                        val colon = trimmed.indexOf(':')
                        if (colon <= 0) {
                            errors += "line $lineNumber: field must be 'ref: value'"
                            return@forEachIndexed
                        }
                        if (trimmed.substring(0, colon).trim() != "ref") {
                            errors += "line $lineNumber: only 'ref' is allowed in a lock entry"
                            return@forEachIndexed
                        }
                        val alias = current
                        refs[alias] = trimmed.substring(colon + 1).trim()
                    }
                    line.startsWith("  ") -> {
                        if (!trimmed.endsWith(":")) {
                            errors += "line $lineNumber: entry must be 'alias:' (got '$trimmed')"
                            current = null
                        } else {
                            val alias = trimmed.removeSuffix(":").trim()
                            current = alias
                            if (!refs.containsKey(alias)) refs[alias] = ""
                        }
                    }
                    else -> errors += "line $lineNumber: indentation must be 2 spaces (entry) or 4 spaces (ref)"
                }
            }

            for ((alias, ref) in refs) {
                if (ref.isEmpty()) errors += "$alias: missing 'ref'"
            }
            if (version < 0) errors += "missing top-level 'version:'"
            if (!inArtifacts) errors += "missing top-level 'artifacts:'"
            return SourceLock(version, refs, errors)
        }
    }
}
