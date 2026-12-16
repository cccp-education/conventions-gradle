package build

/**
 * GBL-019 — the durable proof that the `USAGE` stage ran: the artefact was
 * produced and a set of usage properties was asserted on it.
 *
 * The [verdict] is **derived**, never supplied: an empty check list is a
 * failure, so a silently skipped smoke can never look green. [toJson] is
 * deterministic (checks sorted by id, versions sorted by key, no timestamp) so
 * a diff between two reports always means a real change — the artefact and the
 * versions that produced it are part of the report.
 */
data class SmokeReport(
    val artifact: String,
    val checks: List<SmokeCheck>,
    val durationMs: Long = 0L,
    val versions: Map<String, String> = emptyMap(),
) {
    init {
        require(artifact.isNotBlank()) { "SmokeReport artifact must not be blank" }
        require(checks.map { it.id }.toSet().size == checks.size) {
            "SmokeReport check ids must be unique"
        }
    }

    val verdict: Verdict
        get() = if (checks.isNotEmpty() && checks.all { it.passed }) Verdict.PASS else Verdict.FAIL

    val failed: List<SmokeCheck>
        get() = checks.filterNot { it.passed }

    enum class Verdict { PASS, FAIL }

    fun toJson(): String =
        buildString {
            appendLine("{")
            appendLine("""  "artifact": ${quote(artifact)},""")
            appendLine("""  "verdict": "${verdict.name}",""")
            appendLine("""  "durationMs": $durationMs,""")
            appendLine("""  "versions": {""")
            val versionEntries = versions.toSortedMap()
            versionEntries.entries.forEachIndexed { index, entry ->
                val comma = if (index == versionEntries.size - 1) "" else ","
                appendLine("""    ${quote(entry.key)}: ${quote(entry.value)}$comma""")
            }
            appendLine("  },")
            appendLine("""  "checks": [""")
            checks.sortedBy { it.id }.forEachIndexed { index, check ->
                val comma = if (index == checks.size - 1) "" else ","
                append("    {")
                append(""""id": ${quote(check.id)}, """)
                append(""""passed": ${check.passed}, """)
                append(""""detail": ${quote(check.detail)}""")
                appendLine("}$comma")
            }
            appendLine("  ]")
            append("}")
            appendLine()
        }

    private fun quote(value: String): String = buildString {
        append('"')
        value.forEach { character ->
            when (character) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(character)
            }
        }
        append('"')
    }
}
