package build

/**
 * GBL-019 US-1 — static coverage of the deliverable smoke.
 *
 * A component that declares a deliverable must carry at least one
 * `@Tag("<tag>")` test; otherwise a future refactor can drop the smoke
 * silently. The scan is textual and **local to the consuming project** — it
 * never reads another repository's tree (the D5-RACE lesson: a guard must not
 * depend on a sibling working tree). Comments are masked so a documented
 * example cannot satisfy the guard.
 */
object SmokeCoverage {

    data class Finding(
        val rule: Rule,
        val message: String,
        val source: String?,
    ) {
        enum class Rule { NO_SMOKE_TEST }
    }

    fun evaluate(
        sources: Map<String, String>,
        tag: String,
    ): Finding? {
        val needle = Regex("""@Tag\(\s*(?:value\s*=\s*)?"${Regex.escape(tag)}"\s*\)""")
        val hit = sources.entries.firstOrNull { (_, content) -> needle.containsMatchIn(maskComments(content)) }
        if (hit != null) return null

        val names = sources.keys.sorted()
        val where = if (names.isEmpty()) "<empty source set>" else names.joinToString(", ")
        return Finding(
            rule = Finding.Rule.NO_SMOKE_TEST,
            message = "no @Tag(\"$tag\") test found in $where",
            source = names.firstOrNull(),
        )
    }

    /** Replaces `//` and `/* */` comments by spaces, preserving string literals. */
    internal fun maskComments(source: String): String {
        val out = StringBuilder(source.length)
        var index = 0
        while (index < source.length) {
            val current = source[index]
            when {
                current == '/' && source.getOrNull(index + 1) == '/' -> {
                    while (index < source.length && source[index] != '\n') index++
                }
                current == '/' && source.getOrNull(index + 1) == '*' -> {
                    index += 2
                    while (index < source.length && !(source[index] == '*' && source.getOrNull(index + 1) == '/')) {
                        index++
                    }
                    index = minOf(index + 2, source.length)
                }
                current == '"' -> {
                    out.append(current)
                    index++
                    while (index < source.length) {
                        val character = source[index]
                        out.append(character)
                        index++
                        if (character == '\\') {
                            if (index < source.length) {
                                out.append(source[index])
                                index++
                            }
                        } else if (character == '"') {
                            break
                        }
                    }
                }
                else -> {
                    out.append(current)
                    index++
                }
            }
        }
        return out.toString()
    }
}
