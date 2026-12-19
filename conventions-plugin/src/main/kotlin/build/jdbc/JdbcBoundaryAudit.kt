package build.jdbc

/**
 * GBL-034 US-1 — static audit of the JDBC boundary.
 *
 * The pilot decision (2026-12-19) makes R2DBC the only PostgreSQL access for
 * governed public code. The legacy `codebase.rag.VectorStore` still uses
 * `java.sql` / `DriverManager` / `jdbc:postgresql://`; this audit is the guard
 * that will fail once the migration is complete. It is a pure function (no
 * Gradle service, no I/O) so the policy is unit-testable on fixtures.
 *
 * Comments are masked before scanning: a JDBC token in a comment or KDoc is
 * documentation, not code. String literals are **not** masked — a JDBC URL is a
 * string, so `jdbc:postgresql://…` must be found there.
 *
 * Path exclusions are glob patterns applied to the relative path
 * (`**` crosses directories, `*` stays inside one segment, `?` is one character).
 */
data class JdbcBoundaryFinding(
    val path: String,
    val line: Int,
    val token: String,
) {
    fun render(): String = "$path:$line: $token"
}

object JdbcBoundaryAudit {

    private data class Token(
        val label: String,
        val pattern: Regex,
    )

    private val TOKENS =
        listOf(
            Token("import java.sql", Regex("""\bimport\s+java\.sql\b""")),
            Token("javax.sql", Regex("""\bjavax\.sql\b""")),
            Token("DriverManager", Regex("""\bDriverManager\b""")),
            Token("jdbc:postgresql", Regex("""jdbc:postgresql""")),
            Token("org.postgresql.", Regex("""\borg\.postgresql\.""")),
        )

    /**
     * Returns every forbidden token found in [content], sorted by path, line
     * then token and de-duplicated. A path matching one of [exclusions] yields
     * no finding.
     */
    fun audit(
        path: String,
        content: String,
        exclusions: List<String> = emptyList(),
    ): List<JdbcBoundaryFinding> {
        if (isExcluded(path, exclusions)) return emptyList()

        val masked = maskComments(content)
        return masked
            .lines()
            .flatMapIndexed { index, line ->
                TOKENS.mapNotNull { token ->
                    if (token.pattern.containsMatchIn(line)) {
                        JdbcBoundaryFinding(path = path, line = index + 1, token = token.label)
                    } else {
                        null
                    }
                }
            }.distinct()
            .sortedWith(compareBy({ it.path }, { it.line }, { it.token }))
    }

    fun isClean(
        content: String,
        exclusions: List<String> = emptyList(),
    ): Boolean = audit("<source>", content, exclusions).isEmpty()

    internal fun isExcluded(
        path: String,
        exclusions: List<String>,
    ): Boolean {
        val normalized = path.replace('\\', '/')
        return exclusions.any { glob -> matchesGlob(normalized, glob.replace('\\', '/')) }
    }

    /**
     * Replaces line and block comments by spaces while preserving newlines
     * (so line numbers stay exact) and string literals (so a JDBC URL is still
     * visible).
     */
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
                    out.append(' ')
                    out.append(' ')
                    index += 2
                    while (index < source.length && !(source[index] == '*' && source.getOrNull(index + 1) == '/')) {
                        out.append(if (source[index] == '\n') '\n' else ' ')
                        index++
                    }
                    if (index < source.length) {
                        out.append(' ')
                        out.append(' ')
                        index += 2
                    }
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

    private fun matchesGlob(
        path: String,
        glob: String,
    ): Boolean {
        val regex =
            buildString {
                append('^')
                var index = 0
                while (index < glob.length) {
                    val character = glob[index]
                    when {
                        character == '*' && glob.getOrNull(index + 1) == '*' -> {
                            index += 2
                            if (glob.getOrNull(index) == '/') {
                                append("(?:.*/)?")
                                index++
                            } else {
                                append(".*")
                            }
                        }
                        character == '*' -> {
                            append("[^/]*")
                            index++
                        }
                        character == '?' -> {
                            append("[^/]")
                            index++
                        }
                        character in ".()+|^$@%{}[]\\" -> {
                            append('\\').append(character)
                            index++
                        }
                        else -> {
                            append(character)
                            index++
                        }
                    }
                }
                append('$')
            }.toRegex()
        return regex.matches(path)
    }
}
