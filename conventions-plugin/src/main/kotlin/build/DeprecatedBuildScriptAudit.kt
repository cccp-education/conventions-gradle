package build

/**
 * MEM-WARN-ZERO US-7 — static audit of deprecated **build-script** APIs.
 *
 * Gradle 9.6 deprecates several Kotlin DSL idioms that Gradle 10 removes. The
 * audit is a pure function (no Gradle service, no I/O) so it can be unit-tested
 * on fixtures and reused by [VerifyNoDeprecatedBuildScriptsTask].
 *
 * Families measured by the EPIC (S-352) and covered here:
 *  - F1 `tasks.registering` / `by tasks.named`  → `tasks.register<T>(name)`;
 *  - F2 `buildDir`                              → `layout.buildDirectory`;
 *  - F3 `kotlinOptions`                         → `compilerOptions`.
 *
 * Comment/KDoc lines are ignored (a documentation mention is not an API use).
 */
data class DeprecatedBuildScriptFinding(
    val script: String,
    val line: Int,
    val rule: String,
    val evidence: String,
) {
    fun render(): String = "$script:$line [$rule] $evidence"
}

object DeprecatedBuildScriptAudit {
    private data class Rule(
        val id: String,
        val pattern: Regex,
        val advice: String,
    )

    private val RULES =
        listOf(
            Rule("tasks.registering", Regex("""\btasks\.registering\b"""), "tasks.register<T>(name) { }"),
            Rule("by-tasks.named", Regex("""\bby\s+tasks\.named\b"""), "tasks.register / tasks.named (no delegate)"),
            Rule("buildDir", Regex("""\bbuildDir\b"""), "layout.buildDirectory"),
            Rule("kotlinOptions", Regex("""\bkotlinOptions\b"""), "compilerOptions"),
        )

    fun adviceFor(ruleId: String): String = RULES.firstOrNull { it.id == ruleId }?.advice ?: ""

    /**
     * Scans [content] line by line and returns one finding per matched rule.
     * A line can carry several findings (e.g. `buildDir` and `kotlinOptions`).
     */
    fun audit(
        script: String,
        content: String,
    ): List<DeprecatedBuildScriptFinding> =
        content.lines().flatMapIndexed { index, raw ->
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) {
                emptyList()
            } else {
                RULES.mapNotNull { rule ->
                    if (rule.pattern.containsMatchIn(raw)) {
                        DeprecatedBuildScriptFinding(
                            script = script,
                            line = index + 1,
                            rule = rule.id,
                            evidence = trimmed.take(140),
                        )
                    } else {
                        null
                    }
                }
            }
        }

    fun isClean(content: String): Boolean = audit("<script>", content).isEmpty()
}
