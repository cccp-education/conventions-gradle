package build.catalogue

/**
 * GBL-014-3 — pure projection between the JitPack version catalogue and the
 * Central version catalogue (moved from `workspace-bom/buildSrc` in S-428: the
 * build logic of the workspace lives in the plugin, never in a `buildSrc`).
 *
 * No Gradle type is referenced, so the tasks that call it stay
 * configuration-cache safe and the projection is unit-tested here.
 */
object CatalogueProjection {

    private val MODULE_LINE =
        Regex("""^(\s*[A-Za-z0-9_.-]+\s*=\s*\{\s*module\s*=\s*)"([^"]+)"(.*)$""", RegexOption.MULTILINE)
    private val VERSION_LINE = Regex("""^(\s*[A-Za-z0-9_.-]+\s*=\s*)"v(\d[^"]*)"(\s*)$""", RegexOption.MULTILINE)

    /** The Central projection of the JitPack catalogue. */
    fun project(text: String): String {
        val versions =
            transformSection(text, "versions") { line ->
                transform(line, VERSION_LINE) { m ->
                    m.groupValues[1] + "\"" + m.groupValues[2] + "\"" + m.groupValues[3]
                }
            }
        return transformSection(versions, "libraries") { line ->
            transform(line, MODULE_LINE) { m ->
                m.groupValues[1] + "\"" + centralCoordinate(m.groupValues[2]) + "\"" + m.groupValues[3]
            }
        }
    }

    /** The `[versions]` block as a map (alias -> version). */
    fun versions(text: String): Map<String, String> =
        sectionText(text, "versions")
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && it.contains('=') }
            .associate { line ->
                line.substringBefore('=').trim() to line.substringAfter('=').trim().removeSurrounding("\"")
            }

    /** Every `module = "group:artifact"` coordinate, in file order. */
    fun moduleCoordinates(text: String): List<String> =
        MODULE_LINE.findAll(text).map { it.groupValues[2] }.toList()

    /** The lines of one `[section]`, up to the next section header. */
    fun sectionText(text: String, section: String): String {
        val lines = text.split("\n")
        val sectionLines = mutableListOf<String>()
        var inside = false
        for (line in lines) {
            val trimmed = line.trim()
            if (!inside) {
                if (trimmed == "[$section]") inside = true
                continue
            }
            if (trimmed.startsWith("[")) break
            sectionLines += line
        }
        return sectionLines.joinToString("\n")
    }

    /** Drift and coordinate-mixing findings between the two catalogue projections. */
    fun findings(jitpackText: String, centralText: String): List<String> {
        val findings = mutableListOf<String>()
        if (project(jitpackText) != centralText) {
            findings +=
                "gradle/central/libs.versions.toml drifts from gradle/libs.versions.toml " +
                "(run ./gradlew generateCentralCatalogue)"
        }
        for (coordinate in moduleCoordinates(jitpackText)) {
            if (coordinate.startsWith("education.cccp")) {
                findings += "JitPack catalogue contains a Central coordinate: $coordinate"
            }
        }
        for (coordinate in moduleCoordinates(centralText)) {
            if (coordinate.startsWith("com.github.cccp-education")) {
                findings += "Central catalogue contains a JitPack coordinate: $coordinate"
            }
        }
        if (sectionText(project(jitpackText), "versions") != sectionText(centralText, "versions")) {
            findings += "the [versions] blocks of the two catalogues differ (single source violated)"
        }
        return findings
    }

    private fun transformSection(text: String, section: String, transform: (String) -> String): String {
        val lines = text.split("\n").toTypedArray()
        var inside = false
        for (index in lines.indices) {
            val trimmed = lines[index].trim()
            if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                inside = trimmed == "[$section]"
                continue
            }
            if (inside && trimmed.isNotEmpty() && !trimmed.startsWith("#")) {
                lines[index] = transform(lines[index])
            }
        }
        return lines.joinToString("\n")
    }

    private fun transform(line: String, pattern: Regex, block: (MatchResult) -> String): String =
        pattern.matchEntire(line)?.let(block) ?: line

    private fun centralCoordinate(coordinate: String): String {
        val parts = coordinate.split(":")
        if (parts.size < 2) return coordinate
        val group = parts[0]
        val artifact = parts[1]
        if (!group.startsWith("com.github.cccp-education")) return coordinate
        return when {
            group == "com.github.cccp-education.workspace-bom" -> "education.cccp:$artifact"
            group == "com.github.cccp-education.conventions-gradle" -> "education.cccp.build:$artifact"
            group == "com.github.cccp-education" && artifact == "video-kernel-gradle" -> "education.cccp:video-kernel"
            group == "com.github.cccp-education" && artifact == "asciidoc-kernel-gradle" -> "education.cccp:asciidoc-kernel"
            group == "com.github.cccp-education" && artifact == "api-key-pool-gradle" -> "education.cccp:api-key-pool"
            else -> "education.cccp:$artifact"
        }
    }
}
