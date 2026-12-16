package build

/**
 * GBL-019 — strict parser for the checks file written by a `@Tag("smoke")` test.
 *
 * The file is a plain TSV so a test never needs a build-plugin class on its
 * compile classpath:
 *
 * ```
 * artifact=demo-pdf
 * durationMs=1234
 * PASS	pdf-pages	pages=12
 * FAIL	epub-valid	epubcheck: 2 errors
 * ```
 *
 * Everything else is reported in [Parsed.errors] — a smoke that loses a check
 * because of a typo must fail, never pass silently.
 */
object SmokeChecksFile {

    data class Parsed(
        val artifact: String?,
        val durationMs: Long,
        val checks: List<SmokeCheck>,
        val errors: List<String>,
    )

    fun parse(content: String): Parsed {
        var artifact: String? = null
        var durationMs: Long? = null
        val checks = mutableListOf<SmokeCheck>()
        val errors = mutableListOf<String>()

        content.lineSequence().forEachIndexed { index, raw ->
            val lineNumber = index + 1
            val line = raw.trimEnd()
            when {
                line.isBlank() || line.trimStart().startsWith("#") -> Unit
                line.startsWith(ARTIFACT_KEY) -> {
                    val value = line.removePrefix(ARTIFACT_KEY).trim()
                    when {
                        artifact != null -> errors += "line $lineNumber: duplicate artifact"
                        value.isBlank() -> errors += "line $lineNumber: blank artifact"
                        else -> artifact = value
                    }
                }
                line.startsWith(DURATION_KEY) -> {
                    val value = line.removePrefix(DURATION_KEY).trim()
                    val parsed = value.toLongOrNull()
                    when {
                        durationMs != null -> errors += "line $lineNumber: duplicate durationMs"
                        parsed == null || parsed < 0 ->
                            errors += "line $lineNumber: durationMs must be a non-negative integer (was '$value')"
                        else -> durationMs = parsed
                    }
                }
                else -> parseCheck(line, lineNumber, checks, errors)
            }
        }

        return Parsed(artifact, durationMs ?: 0L, checks, errors)
    }

    private fun parseCheck(
        line: String,
        lineNumber: Int,
        checks: MutableList<SmokeCheck>,
        errors: MutableList<String>,
    ) {
        val fields = line.split('\t')
        if (fields.size < 2) {
            errors += "line $lineNumber: malformed check line '$line' (expected PASS|FAIL<TAB>id[<TAB>detail])"
            return
        }
        val verdict = fields[0].trim()
        if (verdict != PASS && verdict != FAIL) {
            errors += "line $lineNumber: unknown verdict '$verdict' (expected PASS or FAIL)"
            return
        }
        val id = fields[1].trim()
        if (id.isBlank()) {
            errors += "line $lineNumber: blank check id"
            return
        }
        checks += SmokeCheck(id, passed = verdict == PASS, detail = fields.drop(2).joinToString("\t"))
    }

    private const val ARTIFACT_KEY = "artifact="
    private const val DURATION_KEY = "durationMs="
    private const val PASS = "PASS"
    private const val FAIL = "FAIL"
}
