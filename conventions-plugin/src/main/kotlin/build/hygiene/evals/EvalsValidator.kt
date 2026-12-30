package build.hygiene.evals

/**
 * CNV-HYG-6 — deterministic validation of an eval fixture set: rubric files
 * plus scored scenario files, cross-checked and scored offline.
 *
 * Enforced rules:
 *
 * - rubric/scenario files follow the strict text grammar (see [EvalFixtureParser]);
 * - every rubric declares at least one criterion and every criterion has at
 *   least one `CHECK` line;
 * - when [requireOverEngineeringCriterion] is true (default), every rubric
 *   declares at least one criterion of kind `refuse-over-engineering`;
 * - rubric ids and scenario ids are unique across files;
 * - every scenario references an existing rubric;
 * - every scenario's `expectedScore` and `expectedVerdict` equal the
 *   deterministic score computed by [EvalScorer] on its candidate output;
 * - a rubric without any scenario is reported as a non-blocking warning.
 *
 * Findings are sorted by file, line then code for deterministic reports.
 */
data class EvalsValidationResult(
    val rubricFiles: Int,
    val scenarioFiles: Int,
    val findings: List<EvalFinding>,
) {
    val hasErrors: Boolean get() = findings.any { it.severity == EvalSeverity.ERROR }

    val errors: List<EvalFinding> get() = findings.filter { it.severity == EvalSeverity.ERROR }

    val warnings: List<EvalFinding> get() = findings.filter { it.severity == EvalSeverity.WARNING }
}

object EvalsValidator {

    fun validate(
        rubrics: List<EvalFixtureFile>,
        scenarios: List<EvalFixtureFile>,
        requireOverEngineeringCriterion: Boolean = true,
    ): EvalsValidationResult {
        val findings = mutableListOf<EvalFinding>()
        val rubricsById = linkedMapOf<String, RubricEntry>()
        val structurallyInvalidRubricIds = linkedSetOf<String>()

        rubrics.sortedBy { it.path }.forEach { file ->
            val parsed = EvalFixtureParser.parseRubric(file.path, file.content)
            findings.addAll(parsed.findings)
            val rubric = parsed.rubric ?: return@forEach
            val hasParseError = parsed.findings.any { it.severity == EvalSeverity.ERROR }
            val existing = rubricsById[rubric.id]
            if (existing != null) {
                findings.add(
                    EvalFinding(
                        severity = EvalSeverity.ERROR,
                        file = file.path,
                        line = null,
                        code = "duplicate-rubric",
                        message = "rubric id '${rubric.id}' is already defined in ${existing.path}",
                    ),
                )
                return@forEach
            }

            val missingChecks =
                rubric.criteria.filter { criterion ->
                    rubric.checks.none { it.criterionId == criterion.id }
                }
            missingChecks.forEach { criterion ->
                findings.add(
                    EvalFinding(
                        severity = EvalSeverity.ERROR,
                        file = file.path,
                        line = criterion.line,
                        code = "criterion-without-check",
                        message = "criterion '${criterion.id}' has no CHECK line",
                    ),
                )
            }
            if (hasParseError || missingChecks.isNotEmpty()) {
                structurallyInvalidRubricIds.add(rubric.id)
            }

            if (requireOverEngineeringCriterion &&
                rubric.criteria.none { it.kind == EvalCriterionKind.REFUSE_OVER_ENGINEERING }
            ) {
                findings.add(
                    EvalFinding(
                        severity = EvalSeverity.ERROR,
                        file = file.path,
                        line = null,
                        code = "missing-over-engineering-criterion",
                        message =
                            "rubric '${rubric.id}' must declare at least one criterion " +
                                "of kind 'refuse-over-engineering'",
                    ),
                )
            }

            rubricsById[rubric.id] = RubricEntry(rubric = rubric, path = file.path)
        }

        val scenariosById = linkedMapOf<String, ScenarioEntry>()
        scenarios.sortedBy { it.path }.forEach { file ->
            val parsed = EvalFixtureParser.parseScenario(file.path, file.content)
            findings.addAll(parsed.findings)
            val scenario = parsed.scenario ?: return@forEach
            val existing = scenariosById[scenario.id]
            if (existing != null) {
                findings.add(
                    EvalFinding(
                        severity = EvalSeverity.ERROR,
                        file = file.path,
                        line = null,
                        code = "duplicate-scenario",
                        message = "scenario id '${scenario.id}' is already defined in ${existing.path}",
                    ),
                )
                return@forEach
            }
            scenariosById[scenario.id] = ScenarioEntry(scenario = scenario, path = file.path)

            val rubricEntry = rubricsById[scenario.rubricId]
            if (rubricEntry == null) {
                findings.add(
                    EvalFinding(
                        severity = EvalSeverity.ERROR,
                        file = file.path,
                        line = null,
                        code = "unknown-rubric",
                        message = "scenario '${scenario.id}' references unknown rubric '${scenario.rubricId}'",
                    ),
                )
                return@forEach
            }

            if (scenario.rubricId in structurallyInvalidRubricIds) return@forEach

            val score = EvalScorer.score(rubricEntry.rubric, scenario)
            if (score.score != scenario.expectedScore) {
                findings.add(
                    EvalFinding(
                        severity = EvalSeverity.ERROR,
                        file = file.path,
                        line = null,
                        code = "score-mismatch",
                        message =
                            "scenario '${scenario.id}' expects score ${scenario.expectedScore} " +
                                "but deterministic rubric '${rubricEntry.rubric.id}' scores ${score.score} " +
                                "(earned ${score.earnedWeight}/${score.totalWeight})",
                    ),
                )
            }
            if (score.verdict != scenario.expectedVerdict) {
                findings.add(
                    EvalFinding(
                        severity = EvalSeverity.ERROR,
                        file = file.path,
                        line = null,
                        code = "verdict-mismatch",
                        message =
                            "scenario '${scenario.id}' expects verdict ${scenario.expectedVerdict} " +
                                "but deterministic rubric '${rubricEntry.rubric.id}' yields ${score.verdict}",
                    ),
                )
            }
        }

        rubricsById.values.forEach { entry ->
            val covered = scenariosById.values.any { it.scenario.rubricId == entry.rubric.id }
            if (!covered) {
                findings.add(
                    EvalFinding(
                        severity = EvalSeverity.WARNING,
                        file = entry.path,
                        line = null,
                        code = "rubric-without-scenario",
                        message = "rubric '${entry.rubric.id}' has no scenario",
                    ),
                )
            }
        }

        val sorted =
            findings.sortedWith(
                compareBy<EvalFinding>(
                    { it.file },
                    { it.line ?: Int.MAX_VALUE },
                    { it.code },
                ),
            )
        return EvalsValidationResult(
            rubricFiles = rubrics.size,
            scenarioFiles = scenarios.size,
            findings = sorted,
        )
    }

    private data class RubricEntry(
        val rubric: EvalRubric,
        val path: String,
    )

    private data class ScenarioEntry(
        val scenario: EvalScenario,
        val path: String,
    )
}
