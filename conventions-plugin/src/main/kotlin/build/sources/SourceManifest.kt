package build.sources

/**
 * GBL-017 D2 — strict parser for `sources.yml`, the provenance manifest of the
 * internal artefacts.
 *
 * The file is a deliberately restricted YAML subset (two-space entry, four-space
 * fields, scalar values only). Anything else is an error: a manifest that can be
 * half-understood is worse than no manifest. A `version` field inside an entry is
 * refused — versions live in the version catalogue, never here.
 *
 * Pure: no Gradle type, so it is unit-testable and configuration-cache safe.
 */
data class SourceManifest(
    val version: Int,
    val entries: Map<String, SourceEntry>,
    val errors: List<String>,
) {
    data class SourceEntry(
        val alias: String,
        val group: String,
        val name: String,
        val layer: String,
        val repo: String,
        val subdir: String,
        val mode: String,
    )

    companion object {
        const val SUPPORTED_VERSION = 1
        private val REQUIRED_FIELDS = listOf("group", "name", "layer", "repo", "subdir", "mode")

        fun parse(text: String): SourceManifest {
            var version = -1
            val entries = linkedMapOf<String, SourceEntry>()
            val errors = mutableListOf<String>()
            var current: String? = null
            var fields = linkedMapOf<String, String>()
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
                        trimmed == "artifacts:" -> inArtifacts = true
                        else -> errors += "line $lineNumber: expected 'version:' or 'artifacts:' at top level"
                    }
                    return@forEachIndexed
                }

                when {
                    line.startsWith("    ") -> {
                        if (current == null) {
                            errors += "line $lineNumber: field '$trimmed' without an entry"
                            return@forEachIndexed
                        }
                        val colon = trimmed.indexOf(':')
                        if (colon <= 0) {
                            errors += "line $lineNumber: field must be 'key: value'"
                            return@forEachIndexed
                        }
                        val key = trimmed.substring(0, colon).trim()
                        val value = trimmed.substring(colon + 1).trim()
                        if (key == "version") {
                            errors += "line $lineNumber: 'version' is forbidden in a manifest entry " +
                                "(GBL-017 D2: the catalogue owns versions)"
                            return@forEachIndexed
                        }
                        if (fields.put(key, value) != null) {
                            errors += "line $lineNumber: duplicate field '$key'"
                        }
                    }
                    line.startsWith("  ") -> {
                        flush(current, fields, entries, errors)
                        if (!trimmed.endsWith(":")) {
                            errors += "line $lineNumber: entry must be 'alias:' (got '$trimmed')"
                            current = null
                        } else {
                            val alias = trimmed.removeSuffix(":").trim()
                            if (alias.isEmpty()) {
                                errors += "line $lineNumber: blank entry alias"
                                current = null
                            } else {
                                if (entries.containsKey(alias)) {
                                    errors += "line $lineNumber: duplicate entry '$alias'"
                                }
                                current = alias
                            }
                        }
                        fields = linkedMapOf()
                    }
                    else -> errors += "line $lineNumber: indentation must be 2 spaces (entry) or 4 spaces (field)"
                }
            }

            flush(current, fields, entries, errors)
            if (version < 0) errors += "missing top-level 'version:'"
            if (!inArtifacts) errors += "missing top-level 'artifacts:'"
            return SourceManifest(version, entries, errors)
        }

        private fun flush(
            alias: String?,
            fields: Map<String, String>,
            entries: MutableMap<String, SourceEntry>,
            errors: MutableList<String>,
        ) {
            if (alias == null) return
            for (required in REQUIRED_FIELDS) {
                if (fields[required].isNullOrEmpty()) {
                    errors += "$alias: missing required field '$required'"
                }
            }
            for (key in fields.keys) {
                if (key !in REQUIRED_FIELDS) errors += "$alias: unknown field '$key'"
            }
            if (entries.containsKey(alias)) return
            entries[alias] =
                SourceEntry(
                    alias = alias,
                    group = fields["group"] ?: "",
                    name = fields["name"] ?: "",
                    layer = fields["layer"] ?: "",
                    repo = fields["repo"] ?: "",
                    subdir = fields["subdir"] ?: "",
                    mode = fields["mode"] ?: "",
                )
        }
    }
}
