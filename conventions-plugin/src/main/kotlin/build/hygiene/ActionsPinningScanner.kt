package build.hygiene

/**
 * CNV-HYG-1 — static audit of GitHub Actions `uses:` references.
 *
 * Every external action reference must be pinned to a full 40-hex lowercase
 * commit SHA (`@<40 hex>`). Mutable tags/branches (`@v7`, `@main`) and
 * abbreviated SHAs are violations. Local references (`./...`) and Docker
 * references (`docker://...`) are allowed as-is (images are pinned by digest
 * elsewhere).
 *
 * A trailing version comment (`# vX.Y.Z`) is recommended as a warning only:
 * it keeps the human-readable version next to the SHA without blocking a
 * pinned reference.
 *
 * The scanner is a pure function (no Gradle API, no I/O) so the policy is
 * unit-testable on fixtures.
 */
data class ActionsPinnedViolation(
    val file: String,
    val line: Int,
    val uses: String,
    val reason: String,
) {
    fun render(): String = "$file:$line uses=$uses — $reason"
}

data class ActionsPinnedWarning(
    val file: String,
    val line: Int,
    val uses: String,
    val reason: String,
) {
    fun render(): String = "$file:$line uses=$uses — $reason"
}

data class ActionsPinnedFile(
    val path: String,
    val content: String,
)

data class ActionsPinnedScan(
    val usesCount: Int,
    val violations: List<ActionsPinnedViolation>,
    val warnings: List<ActionsPinnedWarning>,
) {
    val ok: Boolean get() = violations.isEmpty()
}

data class ActionsPinnedReport(
    val scannedFiles: Int,
    val scannedUses: Int,
    val violations: List<ActionsPinnedViolation>,
    val warnings: List<ActionsPinnedWarning>,
) {
    val ok: Boolean get() = violations.isEmpty()
}

object ActionsPinningScanner {

    private const val SHA_LENGTH = 40

    private val SHA_PATTERN = Regex("^[0-9a-f]{$SHA_LENGTH}$")
    private val UPPERCASE_SHA_PATTERN = Regex("^[0-9a-fA-F]{$SHA_LENGTH}$")
    private val ABBREVIATED_SHA_PATTERN = Regex("^[0-9a-fA-F]{4,${SHA_LENGTH - 1}}$")
    private val VERSION_COMMENT_PATTERN = Regex("""^#\s*v\d""")
    private val USES_PATTERN = Regex("""^\s*(?:-\s+)?uses\s*:\s*(.*)$""")

    fun scan(
        path: String,
        content: String,
    ): ActionsPinnedScan = scanFile(ActionsPinnedFile(path, content))

    fun scan(files: List<ActionsPinnedFile>): ActionsPinnedReport {
        val results = files.sortedBy { it.path }.map { scanFile(it) }
        return ActionsPinnedReport(
            scannedFiles = files.size,
            scannedUses = results.sumOf { it.usesCount },
            violations = results.flatMap { it.violations },
            warnings = results.flatMap { it.warnings },
        )
    }

    private fun scanFile(file: ActionsPinnedFile): ActionsPinnedScan {
        val violations = mutableListOf<ActionsPinnedViolation>()
        val warnings = mutableListOf<ActionsPinnedWarning>()
        var usesCount = 0

        file.content.lines().forEachIndexed { index, line ->
            val lineNumber = index + 1
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEachIndexed

            val match = USES_PATTERN.matchEntire(line) ?: return@forEachIndexed
            val rest = match.groupValues[1].trim()
            if (rest.isEmpty() || rest.startsWith("#")) return@forEachIndexed

            val parsed = parseUse(rest)
            if (parsed.value.isEmpty()) return@forEachIndexed
            usesCount++

            val value = parsed.value
            if (isAllowedReference(value)) return@forEachIndexed

            val atIndex = value.lastIndexOf('@')
            if (atIndex <= 0 || atIndex == value.lastIndex) {
                violations.add(
                    ActionsPinnedViolation(
                        file = file.path,
                        line = lineNumber,
                        uses = value,
                        reason = "missing reference — expected @<40-hex commit SHA>",
                    ),
                )
                return@forEachIndexed
            }

            val ref = value.substring(atIndex + 1)
            if (SHA_PATTERN.matches(ref)) {
                val comment = parsed.comment
                if (comment == null || !VERSION_COMMENT_PATTERN.containsMatchIn(comment)) {
                    warnings.add(
                        ActionsPinnedWarning(
                            file = file.path,
                            line = lineNumber,
                            uses = value,
                            reason = "missing version comment (# vX...)",
                        ),
                    )
                }
                return@forEachIndexed
            }

            val reason =
                when {
                    UPPERCASE_SHA_PATTERN.matches(ref) ->
                        "SHA '$ref' must be lowercase 40-hex"
                    ABBREVIATED_SHA_PATTERN.matches(ref) ->
                        "abbreviated SHA '$ref' — expected full 40-hex commit SHA"
                    else ->
                        "mutable reference '$ref' — expected full 40-hex commit SHA"
                }
            violations.add(
                ActionsPinnedViolation(
                    file = file.path,
                    line = lineNumber,
                    uses = value,
                    reason = reason,
                ),
            )
        }

        return ActionsPinnedScan(
            usesCount = usesCount,
            violations = violations,
            warnings = warnings,
        )
    }

    private fun isAllowedReference(value: String): Boolean =
        value.startsWith("./") || value.startsWith("docker://")

    private data class ParsedUse(
        val value: String,
        val comment: String?,
    )

    private fun parseUse(rest: String): ParsedUse {
        val first = rest.first()
        if (first == '"' || first == '\'') {
            val closing = findClosingQuote(rest, first)
            if (closing > 0) {
                val value = rest.substring(1, closing)
                val remainder = rest.substring(closing + 1)
                return ParsedUse(value = value, comment = extractComment(remainder))
            }
        }
        val commentStart = findCommentStart(rest)
        val valuePart = if (commentStart >= 0) rest.substring(0, commentStart) else rest
        val value = valuePart.trim().takeWhile { !it.isWhitespace() }
        val comment = if (commentStart >= 0) rest.substring(commentStart).trim() else null
        return ParsedUse(value = value, comment = comment)
    }

    private fun findClosingQuote(
        text: String,
        quote: Char,
    ): Int {
        var index = 1
        while (index < text.length) {
            if (text[index] == quote) return index
            if (quote == '"' && text[index] == '\\') index++
            index++
        }
        return -1
    }

    private fun findCommentStart(text: String): Int {
        for (index in text.indices) {
            if (text[index] == '#' && (index == 0 || text[index - 1].isWhitespace())) {
                return index
            }
        }
        return -1
    }

    private fun extractComment(remainder: String): String? {
        val start = findCommentStart(remainder.trimStart())
        if (start < 0) return null
        return remainder.trimStart().substring(start).trim()
    }
}
