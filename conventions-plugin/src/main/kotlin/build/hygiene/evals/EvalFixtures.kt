package build.hygiene.evals

/**
 * CNV-HYG-6 — pure models and findings of the deterministic offline `evals`
 * motif.
 *
 * A rubric declares weighted criteria and, for each criterion, deterministic
 * regex checks (`REQUIRE` / `FORBID`) over a candidate output. A scenario pairs
 * an input with a candidate output and records the expected deterministic
 * score and verdict (golden expectation). The motif always requires at least
 * one `refuse-over-engineering` criterion so an over-engineered proposal is
 * rejected deterministically.
 *
 * There is no LLM call, no network and no external runner here: the
 * deterministic stage runs offline in CI, the optional LLM judge lives in an
 * opt-in, budgeted, non-blocking workflow (see the resource templates).
 */
enum class EvalSeverity {
    ERROR,
    WARNING,
}

data class EvalFinding(
    val severity: EvalSeverity,
    val file: String,
    val line: Int?,
    val code: String,
    val message: String,
) {
    fun render(): String {
        val location = if (line != null) "$file:$line" else file
        return "$location [${severity.name}] $code — $message"
    }
}

enum class EvalCriterionKind(
    val wire: String,
) {
    REQUIREMENT("requirement"),
    REFUSE_OVER_ENGINEERING("refuse-over-engineering"),
    ;

    companion object {
        fun fromWire(value: String): EvalCriterionKind? = entries.firstOrNull { it.wire == value }
    }
}

enum class EvalCheckMode {
    REQUIRE,
    FORBID,
    ;

    companion object {
        fun fromWire(value: String): EvalCheckMode? =
            when (value) {
                "REQUIRE" -> REQUIRE
                "FORBID" -> FORBID
                else -> null
            }
    }
}

enum class EvalVerdict {
    ACCEPT,
    REJECT,
    ;

    companion object {
        fun fromWire(value: String): EvalVerdict? =
            when (value) {
                "ACCEPT" -> ACCEPT
                "REJECT" -> REJECT
                else -> null
            }
    }
}

data class EvalCriterion(
    val id: String,
    val kind: EvalCriterionKind,
    val weight: Int,
    val title: String,
    val line: Int,
)

data class EvalCheck(
    val criterionId: String,
    val mode: EvalCheckMode,
    val pattern: String,
    val line: Int,
)

data class EvalRubric(
    val id: String,
    val title: String,
    val threshold: Int,
    val criteria: List<EvalCriterion>,
    val checks: List<EvalCheck>,
)

data class EvalScenario(
    val id: String,
    val rubricId: String,
    val input: String,
    val output: String,
    val expectedVerdict: EvalVerdict,
    val expectedScore: Int,
)

data class EvalFixtureFile(
    val path: String,
    val content: String,
)
