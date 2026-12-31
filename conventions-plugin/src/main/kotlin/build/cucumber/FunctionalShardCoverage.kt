package build.cucumber

/**
 * GBL-018 / CNV-20.7 — functional-test shard partition audit (exhaustive,
 * disjoint class shards wired in the build script or the CI workflow).
 */
object FunctionalShardCoverage {

    const val RULE_EMPTY = "functional-empty"
    const val RULE_UNASSIGNED = "functional-unassigned"
    const val RULE_UNKNOWN = "functional-unknown"
    const val RULE_DUPLICATE = "functional-duplicate"
    const val RULE_TASK_MISSING = "functional-task-missing"
    const val RULE_TASK_NOT_WIRED = "functional-task-not-wired"
    const val RULE_KTLINT_BASELINE = "ktlint-baseline-not-empty"
    const val MODE_WORKFLOW_TESTS = "workflow-tests"
    const val MODE_BUILD_INCLUDE_TESTS = "build-include-tests"

    data class SourceFile(
        val path: String,
        val content: String,
    )

    data class Finding(
        val rule: String,
        val detail: String,
    )

    fun audit(
        mode: String,
        sources: List<SourceFile>,
        buildScript: String?,
        ciWorkflow: String?,
        classSuffix: String,
        packagePrefix: String,
        excludeSmokeTag: Boolean,
        taskPattern: String,
        minTasks: Int,
    ): List<Finding> {
        if (mode != MODE_WORKFLOW_TESTS && mode != MODE_BUILD_INCLUDE_TESTS) {
            return listOf(Finding(RULE_EMPTY, "unknown functional shard selector '$mode'"))
        }
        val findings = mutableListOf<Finding>()
        val all: Set<String> =
            if (mode == MODE_BUILD_INCLUDE_TESTS) {
                sources
                    .filter { it.path.endsWith(".kt") }
                    .filter { it.content.contains("@Test") }
                    .filter { !excludeSmokeTag || !it.content.contains("@Tag(\"smoke\")") }
                    .map { it.path.substringAfterLast('/').removeSuffix(".kt") }
                    .toSet()
            } else {
                sources
                    .filter { it.path.endsWith(classSuffix) }
                    .map { file ->
                        val pkg =
                            Regex("""(?m)^package\s+([A-Za-z0-9_.]+)""")
                                .find(file.content)
                                ?.groupValues
                                ?.get(1)
                        val name = file.path.substringAfterLast('/').removeSuffix(".kt")
                        if (pkg == null) name else "$pkg.$name"
                    }.toSet()
            }
        if (all.isEmpty()) {
            findings += Finding(RULE_EMPTY, "no functional test class found to shard")
        }

        val selected: List<String> =
            if (mode == MODE_BUILD_INCLUDE_TESTS) {
                if (buildScript == null) {
                    findings +=
                        Finding(
                            RULE_EMPTY,
                            "build script is required to read includeTestsMatching shard selectors",
                        )
                    emptyList()
                } else {
                    Regex("""includeTestsMatching\("([A-Za-z0-9._]+)"\)""")
                        .findAll(buildScript)
                        .map { it.groupValues[1].substringAfterLast('.') }
                        .toList()
                }
            } else {
                if (ciWorkflow == null) {
                    findings +=
                        Finding(RULE_EMPTY, "CI workflow is required to read --tests shard selectors")
                    emptyList()
                } else {
                    val prefix = if (packagePrefix.isBlank()) "" else Regex.escape(packagePrefix)
                    Regex("""--tests\s+(${prefix}[A-Za-z0-9_.]+)""")
                        .findAll(ciWorkflow)
                        .map { it.groupValues[1] }
                        .toList()
                }
            }

        selected
            .groupingBy { it }
            .eachCount()
            .filterValues { it > 1 }
            .keys
            .sorted()
            .forEach { cls ->
                findings += Finding(RULE_DUPLICATE, "$cls is selected by more than one functional shard")
            }
        (all - selected.toSet()).sorted().forEach { cls ->
            findings += Finding(RULE_UNASSIGNED, "$cls is selected by no functional shard")
        }
        (selected.toSet() - all).sorted().forEach { cls ->
            findings += Finding(RULE_UNKNOWN, "$cls is selected by a functional shard but not found")
        }

        if (taskPattern.isNotBlank()) {
            val tasks =
                if (buildScript == null) {
                    emptySet()
                } else {
                    Regex(taskPattern).findAll(buildScript).map { it.value }.toSet()
                }
            if (minTasks > 0 && tasks.size < minTasks) {
                findings +=
                    Finding(
                        RULE_TASK_MISSING,
                        "expected at least $minTasks functional shard task(s) matching '$taskPattern', " +
                            "found ${tasks.size}",
                    )
                }
            tasks.sorted().forEach { task ->
                if (ciWorkflow == null || !ciWorkflow.contains(task)) {
                    findings +=
                        Finding(
                            RULE_TASK_NOT_WIRED,
                            "$task is declared in the build script but not invoked by the CI workflow",
                        )
                }
            }
        }
        return findings.sortedWith(compareBy({ it.rule }, { it.detail }))
    }

    fun auditKtlintBaseline(
        path: String,
        content: String?,
    ): List<Finding> {
        if (content == null) {
            return listOf(Finding(RULE_KTLINT_BASELINE, "$path must exist"))
        }
        if (content.contains("<file")) {
            return listOf(Finding(RULE_KTLINT_BASELINE, "$path must exempt no file"))
        }
        return emptyList()
    }
}
