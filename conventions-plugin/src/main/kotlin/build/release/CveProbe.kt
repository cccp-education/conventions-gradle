package build.release

/**
 * GBL-030 (US G8) — does the **published POM's dependency set** carry known
 * vulnerabilities?
 *
 * The SBOM (GBL-028 US-5) is the input: its components are exactly the POM
 * dependencies. Each unique component is queried against **OSV.dev** (free, no
 * key, the reference database for `GHSA-*`/`CVE-*` aliases). v1 is a
 * **report** with an opt-in threshold — a red train is decided by the pilot
 * (`-Pworkspace.cve.failOn=any`), never by surprise.
 *
 * Pure: the query body, the response parsing and the verdict are testable
 * offline; the HTTP call lives in the task.
 */
object CveProbe {

    data class Finding(val id: String, val severity: String)

    /** OSV `/v1/query` body for a Maven component. */
    fun queryBody(component: Sbom.Component): String =
        """{"package":{"name":"${component.group}:${component.name}","ecosystem":"Maven"},""" +
            """"version":"${component.version}"}"""

    /**
     * OSV single-vulnerability response → findings. Severity is read from
     * `database_specific.severity` when the advisory carries it (`UNKNOWN`
     * otherwise): a report must never invent a level it did not read.
     */
    fun parseResponse(text: String): List<Finding> {
        val findings = mutableListOf<Finding>()
        val ids = ID.findAll(text).toList()
        ids.forEachIndexed { index, match ->
            val start = match.range.last + 1
            val end = ids.getOrNull(index + 1)?.range?.first ?: text.length
            val window = text.substring(start, minOf(end, start + 8_000))
            val severity = SEVERITY.find(window)?.groupValues?.get(1)?.uppercase() ?: "UNKNOWN"
            findings += Finding(match.groupValues[1], severity)
        }
        return findings.distinctBy { it.id }
    }

    private val ID = Regex(""""id"\s*:\s*"([^"]+)"""")
    private val SEVERITY = Regex(""""severity"\s*:\s*"([A-Za-z]+)"""")

    val ALLOWLIST_COMMENT = '#'

    /** Blank lines and `#` comments ignored; the file lists advisory ids/aliases. */
    fun parseAllowlist(text: String): Set<String> =
        text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith(ALLOWLIST_COMMENT) }
            .map { it.uppercase() }
            .toSet()

    /** `NONE` (report only), `ANY` (fail on the first non-allowlisted advisory). */
    fun failOn(value: String): Boolean = value.trim().equals("any", ignoreCase = true)

    /**
     * Findings that must fail the train: every advisory not allowlisted. The
     * allowlist is compared on the advisory id (aliases are listed explicitly).
     */
    fun blocking(
        findings: Map<String, List<Finding>>,
        allowlist: Set<String>,
    ): List<String> =
        findings.entries
            .flatMap { (component, items) ->
                items
                    .filter { it.id.uppercase() !in allowlist }
                    .map { "${component}: ${it.id} (${it.severity})" }
            }.sorted()

    /** Deterministic report (no timestamp: two runs on the same data are identical). */
    fun render(
        components: Int,
        findings: Map<String, List<Finding>>,
        allowlist: Set<String>,
    ): String =
        buildString {
            appendLine("{")
            appendLine("  \"version\": 1,")
            appendLine("  \"source\": \"OSV.dev (Maven)\",")
            appendLine("  \"components\": $components,")
            appendLine("  \"allowlist\": [${allowlist.sorted().joinToString(", ") { "\"$it\"" }}],")
            appendLine("  \"findings\": [")
            val rows =
                findings.entries
                    .sortedBy { it.key }
                    .flatMap { (component, items) ->
                        items.sortedBy { it.id }.map { Triple(component, it.id, it.severity) }
                    }
            rows.forEachIndexed { index, (component, id, severity) ->
                append(
                    "    {\"component\": \"$component\", \"id\": \"$id\", \"severity\": \"$severity\", " +
                        "\"allowlisted\": ${id.uppercase() in allowlist}}",
                )
                appendLine(if (index == rows.lastIndex) "" else ",")
            }
            appendLine("  ]")
            appendLine("}")
        }
}
