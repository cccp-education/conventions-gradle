package build.hygiene.evals

/**
 * CNV-HYG-6 — strict, line-oriented parsers for the deterministic offline eval
 * fixtures.
 *
 * Format choices (plain UTF-8 text, no JSON dependency, no runner):
 *
 * Rubric (`.evals/rubrics/<id>.rubric`):
 * ```
 * schemaVersion=1
 * id=example
 * title=Example rubric
 * threshold=70
 * CRITERION<TAB>id<TAB>kind<TAB>weight<TAB>title
 * CHECK<TAB>criterionId<TAB>REQUIRE|FORBID<TAB>regex
 * ```
 *
 * Scenario (`.evals/scenarios/<id>.scenario`):
 * ```
 * schemaVersion=1
 * id=example-scenario
 * rubric=example
 * expectedVerdict=ACCEPT
 * expectedScore=100
 * input<<
 * ...
 * >>
 * output<<
 * ...
 * >>
 * ```
 *
 * Blank lines and `#` comments are ignored outside the heredoc blocks. Any
 * malformed line is reported as an [EvalFinding] with its exact line number:
 * a fixture typo must fail, never pass silently.
 */
data class ParsedRubric(
    val rubric: EvalRubric?,
    val findings: List<EvalFinding>,
)

data class ParsedScenario(
    val scenario: EvalScenario?,
    val findings: List<EvalFinding>,
)

object EvalFixtureParser {

    const val SCHEMA_VERSION = 1
    const val DEFAULT_THRESHOLD = 60

    private val CRITERION_DIRECTIVE = "CRITERION"
    private val CHECK_DIRECTIVE = "CHECK"
    private const val INPUT_OPEN = "input<<"
    private const val OUTPUT_OPEN = "output<<"
    private const val BLOCK_CLOSE = ">>"

    private val RUBRIC_HEADERS = setOf("schemaVersion", "id", "title", "threshold")
    private val SCENARIO_HEADERS =
        setOf("schemaVersion", "id", "rubric", "expectedVerdict", "expectedScore")

    fun parseRubric(
        path: String,
        content: String,
    ): ParsedRubric {
        val findings = mutableListOf<EvalFinding>()
        val headers = linkedMapOf<String, String>()
        val criteria = mutableListOf<EvalCriterion>()
        val checks = mutableListOf<EvalCheck>()
        val criterionIds = linkedSetOf<String>()

        fun error(
            line: Int?,
            code: String,
            message: String,
        ) {
            findings.add(EvalFinding(EvalSeverity.ERROR, path, line, code, message))
        }

        content.lines().forEachIndexed { index, raw ->
            val lineNumber = index + 1
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEachIndexed

            when {
                raw.startsWith("$CRITERION_DIRECTIVE\t") -> {
                    val fields = raw.split('\t', limit = 5)
                    if (fields.size != 5) {
                        error(
                            lineNumber,
                            "malformed-criterion",
                            "expected CRITERION<TAB>id<TAB>kind<TAB>weight<TAB>title",
                        )
                        return@forEachIndexed
                    }
                    val id = fields[1].trim()
                    val kind = EvalCriterionKind.fromWire(fields[2].trim())
                    val weight = fields[3].trim().toIntOrNull()
                    val title = fields[4].trim()
                    when {
                        id.isEmpty() -> error(lineNumber, "malformed-criterion", "criterion id is blank")
                        kind == null ->
                            error(
                                lineNumber,
                                "unknown-criterion-kind",
                                "unknown criterion kind '${fields[2].trim()}' " +
                                    "(expected ${EvalCriterionKind.entries.joinToString("|") { it.wire }})",
                            )
                        weight == null || weight <= 0 ->
                            error(
                                lineNumber,
                                "invalid-weight",
                                "criterion '${id}' weight must be a positive integer (was '${fields[3].trim()}')",
                            )
                        title.isEmpty() -> error(lineNumber, "malformed-criterion", "criterion '${id}' title is blank")
                        !criterionIds.add(id) ->
                            error(lineNumber, "duplicate-criterion", "duplicate criterion id '$id'")
                        else -> criteria.add(EvalCriterion(id, kind, weight, title, lineNumber))
                    }
                }
                raw.startsWith("$CHECK_DIRECTIVE\t") -> {
                    val fields = raw.split('\t', limit = 4)
                    if (fields.size != 4) {
                        error(
                            lineNumber,
                            "malformed-check",
                            "expected CHECK<TAB>criterionId<TAB>REQUIRE|FORBID<TAB>pattern",
                        )
                        return@forEachIndexed
                    }
                    val criterionId = fields[1].trim()
                    val mode = EvalCheckMode.fromWire(fields[2].trim())
                    val pattern = fields[3].trim()
                    when {
                        criterionId.isEmpty() ->
                            error(lineNumber, "malformed-check", "check criterion id is blank")
                        mode == null ->
                            error(
                                lineNumber,
                                "unknown-check-mode",
                                "unknown check mode '${fields[2].trim()}' (expected REQUIRE|FORBID)",
                            )
                        pattern.isEmpty() ->
                            error(lineNumber, "blank-pattern", "check pattern for '$criterionId' is blank")
                        runCatching { Regex(pattern) }.isFailure ->
                            error(
                                lineNumber,
                                "invalid-pattern",
                                "check pattern for '$criterionId' is not a valid regex: $pattern",
                            )
                        else -> checks.add(EvalCheck(criterionId, mode, pattern, lineNumber))
                    }
                }
                raw.contains('=') -> {
                    val key = raw.substringBefore('=').trim()
                    val value = raw.substringAfter('=').trim()
                    when {
                        key !in RUBRIC_HEADERS ->
                            error(lineNumber, "unknown-header", "unknown rubric header '$key'")
                        headers.put(key, value) != null ->
                            error(lineNumber, "duplicate-header", "duplicate rubric header '$key'")
                    }
                }
                else -> error(lineNumber, "unknown-line", "unrecognised rubric line '$trimmed'")
            }
        }

        val schemaVersion = headers["schemaVersion"]
        when {
            schemaVersion == null -> error(null, "missing-schema-version", "missing schemaVersion header")
            schemaVersion != SCHEMA_VERSION.toString() ->
                error(
                    null,
                    "unsupported-schema-version",
                    "unsupported schemaVersion '$schemaVersion' (expected $SCHEMA_VERSION)",
                )
        }

        val id = headers["id"].orEmpty()
        if (id.isEmpty()) error(null, "missing-id", "missing rubric id header")

        val title = headers["title"].orEmpty()
        if (title.isEmpty()) error(null, "missing-title", "missing rubric title header")

        val thresholdRaw = headers["threshold"]
        val threshold =
            when {
                thresholdRaw == null -> DEFAULT_THRESHOLD
                else -> {
                    val parsed = thresholdRaw.toIntOrNull()
                    if (parsed == null || parsed !in 0..100) {
                        error(
                            null,
                            "invalid-threshold",
                            "threshold must be an integer in 0..100 (was '$thresholdRaw')",
                        )
                        DEFAULT_THRESHOLD
                    } else {
                        parsed
                    }
                }
            }

        if (criteria.isEmpty()) {
            error(null, "missing-criteria", "rubric must declare at least one CRITERION")
        }

        val knownCriterionIds = criteria.map { it.id }.toSet()
        checks
            .filter { it.criterionId !in knownCriterionIds }
            .forEach { check ->
                error(
                    check.line,
                    "unknown-criterion",
                    "CHECK references unknown criterion '${check.criterionId}'",
                )
            }

        val fatal =
            schemaVersion != SCHEMA_VERSION.toString() ||
                id.isEmpty() ||
                title.isEmpty() ||
                criteria.isEmpty()
        val rubric =
            if (fatal) {
                null
            } else {
                EvalRubric(
                    id = id,
                    title = title,
                    threshold = threshold,
                    criteria = criteria,
                    checks = checks.filter { it.criterionId in knownCriterionIds },
                )
            }
        return ParsedRubric(rubric, findings)
    }

    fun parseScenario(
        path: String,
        content: String,
    ): ParsedScenario {
        val findings = mutableListOf<EvalFinding>()
        val headers = linkedMapOf<String, String>()
        val blocks = linkedMapOf<String, String>()

        fun error(
            line: Int?,
            code: String,
            message: String,
        ) {
            findings.add(EvalFinding(EvalSeverity.ERROR, path, line, code, message))
        }

        val lines = content.lines()
        var index = 0
        while (index < lines.size) {
            val raw = lines[index]
            val lineNumber = index + 1
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                index++
                continue
            }

            if (raw == INPUT_OPEN || raw == OUTPUT_OPEN) {
                val key = if (raw == INPUT_OPEN) "input" else "output"
                val block = mutableListOf<String>()
                var probe = index + 1
                var closed = false
                while (probe < lines.size) {
                    if (lines[probe] == BLOCK_CLOSE) {
                        closed = true
                        break
                    }
                    block.add(lines[probe])
                    probe++
                }
                if (!closed) {
                    error(lineNumber, "unclosed-block", "block '$key<<' is not closed by a '>>' line")
                    index = lines.size
                    continue
                }
                if (blocks.containsKey(key)) {
                    error(lineNumber, "duplicate-block", "duplicate '$key<<' block")
                } else {
                    blocks[key] = block.joinToString("\n")
                }
                index = probe + 1
                continue
            }

            if (raw.contains('=')) {
                val key = raw.substringBefore('=').trim()
                val value = raw.substringAfter('=').trim()
                when {
                    key !in SCENARIO_HEADERS ->
                        error(lineNumber, "unknown-header", "unknown scenario header '$key'")
                    headers.put(key, value) != null ->
                        error(lineNumber, "duplicate-header", "duplicate scenario header '$key'")
                }
            } else {
                error(lineNumber, "unknown-line", "unrecognised scenario line '$trimmed'")
            }
            index++
        }

        val schemaVersion = headers["schemaVersion"]
        when {
            schemaVersion == null -> error(null, "missing-schema-version", "missing schemaVersion header")
            schemaVersion != SCHEMA_VERSION.toString() ->
                error(
                    null,
                    "unsupported-schema-version",
                    "unsupported schemaVersion '$schemaVersion' (expected $SCHEMA_VERSION)",
                )
        }

        val id = headers["id"].orEmpty()
        if (id.isEmpty()) error(null, "missing-id", "missing scenario id header")

        val rubricId = headers["rubric"].orEmpty()
        if (rubricId.isEmpty()) error(null, "missing-rubric", "missing scenario rubric header")

        val verdictRaw = headers["expectedVerdict"]
        val expectedVerdict = verdictRaw?.let { EvalVerdict.fromWire(it) }
        when {
            verdictRaw == null -> error(null, "missing-expected-verdict", "missing expectedVerdict header")
            expectedVerdict == null ->
                error(
                    null,
                    "invalid-expected-verdict",
                    "expectedVerdict must be ACCEPT or REJECT (was '$verdictRaw')",
                )
        }

        val scoreRaw = headers["expectedScore"]
        val expectedScore =
            when (scoreRaw) {
                null -> {
                    error(null, "missing-expected-score", "missing expectedScore header")
                    null
                }
                else -> {
                    val parsed = scoreRaw.toIntOrNull()
                    if (parsed == null || parsed !in 0..100) {
                        error(
                            null,
                            "invalid-expected-score",
                            "expectedScore must be an integer in 0..100 (was '$scoreRaw')",
                        )
                        null
                    } else {
                        parsed
                    }
                }
            }

        val input = blocks["input"]
        if (input == null) {
            error(null, "missing-input", "missing input<< block")
        } else if (input.isBlank()) {
            error(null, "blank-input", "input block is blank")
        }

        val output = blocks["output"]
        if (output == null) {
            error(null, "missing-output", "missing output<< block")
        } else if (output.isBlank()) {
            error(null, "blank-output", "output block is blank")
        }

        val scenario =
            if (schemaVersion != SCHEMA_VERSION.toString() ||
                id.isEmpty() ||
                rubricId.isEmpty() ||
                expectedVerdict == null ||
                expectedScore == null ||
                input.isNullOrBlank() ||
                output.isNullOrBlank()
            ) {
                null
            } else {
                EvalScenario(
                    id = id,
                    rubricId = rubricId,
                    input = input,
                    output = output,
                    expectedVerdict = expectedVerdict,
                    expectedScore = expectedScore,
                )
            }
        return ParsedScenario(scenario, findings)
    }
}
