package build.cucumber

/**
 * GBL-018 / CNV-20.7 — runner/task/CI wiring invariants of the Cucumber shard
 * partition (the part the local `*CucumberShardCoverageTest` copies asserted
 * from the repository sources).
 */
object CucumberShardWiring {

    const val RULE_RUNNER_NOT_REGISTERED = "runner-not-registered"
    const val RULE_SHARD_TASK_MISSING = "shard-task-missing"
    const val RULE_SHARD_TASK_NOT_WIRED = "shard-task-not-wired"
    const val RULE_UNIT_COMMAND_MISSING = "unit-command-missing"

    data class Finding(
        val rule: String,
        val detail: String,
    )

    fun audit(
        runnerClassNames: List<String>,
        buildScript: String?,
        ciWorkflow: String?,
        ciContract: String?,
        taskPrefix: String,
        unitWorkflowCommand: String?,
        unitContractCommand: String?,
        minTasks: Int = 0,
    ): List<Finding> {
        if (buildScript == null) return emptyList()
        val findings = mutableListOf<Finding>()
        val taskRegex = Regex("""${Regex.escape(taskPrefix)}[A-Za-z0-9]+""")

        runnerClassNames.sorted().forEach { runner ->
            if (!buildScript.contains(runner)) {
                findings +=
                    Finding(
                        RULE_RUNNER_NOT_REGISTERED,
                        "$runner must be registered as a Gradle task (CucumberTaskSpec) in the build script",
                    )
            }
        }

        val buildTasks = taskRegex.findAll(buildScript).map { it.value }.toSet()
        if (buildTasks.isEmpty()) {
            findings +=
                Finding(
                    RULE_SHARD_TASK_MISSING,
                    "no shard task matching ${taskRegex.pattern} found in the build script",
                )
        } else if (minTasks > 0 && buildTasks.size < minTasks) {
            findings +=
                Finding(
                    RULE_SHARD_TASK_MISSING,
                    "expected at least $minTasks shard task(s) matching ${taskRegex.pattern}, " +
                        "found ${buildTasks.size}",
                )
        }
        if (ciWorkflow != null) {
            val ciTasks = taskRegex.findAll(ciWorkflow).map { it.value }.toSet()
            (buildTasks - ciTasks).sorted().forEach { task ->
                findings +=
                    Finding(
                        RULE_SHARD_TASK_NOT_WIRED,
                        "$task is declared in the build script but not invoked by the CI workflow",
                    )
            }
            (ciTasks - buildTasks).sorted().forEach { task ->
                findings +=
                    Finding(
                        RULE_SHARD_TASK_NOT_WIRED,
                        "$task is invoked by the CI workflow but not declared in the build script",
                    )
            }
        }
        unitWorkflowCommand?.takeIf { it.isNotBlank() }?.let { command ->
            if (ciWorkflow == null || !ciWorkflow.contains(command)) {
                findings +=
                    Finding(
                        RULE_UNIT_COMMAND_MISSING,
                        "CI workflow must run the unit test command '$command'",
                    )
            }
        }
        unitContractCommand?.takeIf { it.isNotBlank() }?.let { command ->
            if (ciContract == null || !ciContract.contains(command)) {
                findings +=
                    Finding(
                        RULE_UNIT_COMMAND_MISSING,
                        "CI contract must run the unit test command '$command'",
                    )
            }
        }
        return findings.sortedWith(compareBy({ it.rule }, { it.detail }))
    }
}
