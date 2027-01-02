package build.publishing

/**
 * GBL-018 / CNV-20 US-1 — the one rule every component reimplemented by hand: a
 * build must not keep a **stale literal version** of an internal artefact after
 * the published version moved.
 *
 * The expected version is *injected* by Gradle (the consumer wires it from its
 * catalogue or a property); this object never reads a neighbour's working tree
 * (the D5-RACE lesson). Pure, so it is unit-testable without a build.
 */
object PublishedPinAudit {

    data class Finding(
        val file: String,
        val line: Int,
        val literal: String,
        val version: String,
    )

    /**
     * Every internal coordinate or plugin-id version literal for [artifact]
     * (and [pluginId]) whose version is not [expected].
     */
    fun audit(
        files: Map<String, String>,
        artifact: String,
        expected: String,
        pluginId: String? = null,
    ): List<Finding> {
        val patterns = patterns(artifact, pluginId)
        val findings = mutableListOf<Finding>()
        for ((name, content) in files) {
            content.lineSequence().forEachIndexed { index, line ->
                for (pattern in patterns) {
                    for (match in pattern.findAll(line)) {
                        val version = match.groupValues[1]
                        if (version != expected) {
                            findings += Finding(name, index + 1, match.value, version)
                        }
                    }
                }
            }
        }
        return findings
    }

    /** The next patch version, preserving a leading `v`; `null` when not a version. */
    fun nextPatch(version: String): String? {
        val prefix = if (version.startsWith("v")) "v" else ""
        val digits = version.removePrefix("v")
        val parts = digits.split(".")
        if (parts.size < 2 || parts.any { it.isEmpty() || !it.all(Char::isDigit) }) return null
        val last = parts.last().toIntOrNull() ?: return null
        return prefix + (parts.dropLast(1) + (last + 1).toString()).joinToString(".")
    }

    /** The value of `alias` in the `[versions]` section of a TOML catalogue. */
    fun versionOf(
        catalogue: String,
        alias: String,
    ): String? {
        var inVersions = false
        for (raw in catalogue.split("\n")) {
            val line = raw.removeSuffix("\r").trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (line.startsWith("[")) {
                inVersions = line == "[versions]"
                continue
            }
            if (!inVersions) continue
            val equals = line.indexOf('=')
            if (equals <= 0) continue
            if (line.substring(0, equals).trim() != alias) continue
            return line.substring(equals + 1).trim().trim('"')
        }
        return null
    }

    private fun patterns(
        artifact: String,
        pluginId: String?,
    ): List<Regex> {
        val name = Regex.escape(artifact)
        val tail = "([0-9][^\"'\\s<),;]*)"
        val patterns =
            mutableListOf(
                Regex("education\\.cccp:$name:$tail"),
                Regex("com\\.github\\.cccp-education\\.[a-z0-9-]+:$name:$tail"),
                Regex("useModule\\(\\s*\"[^\"]*:$name:$tail\"\\s*\\)"),
            )
        if (pluginId != null) {
            patterns += Regex("id\\(\\s*\"${Regex.escape(pluginId)}\"\\s*\\)\\s*version\\s*\"$tail\"")
        }
        return patterns
    }
}
