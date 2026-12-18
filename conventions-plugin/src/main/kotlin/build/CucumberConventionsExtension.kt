package build

import javax.inject.Inject

/**
 * Declarative registration of one focused Cucumber runner.
 *
 * Enriched in CNV-19.1 so a consumer can replace a hand-rolled
 * `tasks.register<Test>("cucumberTestX") { … }` block (~25 lines) with one
 * value in `cucumberConventions.additionalTasks`. Every field has a default
 * that preserves the previous behaviour.
 */
data class CucumberTaskSpec(
    val name: String,
    val features: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val runnerClass: String? = null,
    val description: String? = null,
    val group: String = "verification",
    val parallel: Boolean = false,
    val timeoutMinutes: Int? = null,
    /** Orders the runner after `test` (same source set), default `true`. */
    val shouldRunAfterTest: Boolean = true,
    /** Disables up-to-date checks (focused runners always re-execute). */
    val alwaysRerun: Boolean = false
)

open class CucumberConventionsExtension @Inject constructor() {
    var featuresDir: String = "src/test/resources/features"
    var scenariosDir: String = "src/test/scenarios"
    var cucumberTestTaskName: String = "cucumberTest"
    var parallel: Boolean = false
    var timeoutMinutes: Int? = null
    var additionalTasks: List<CucumberTaskSpec> = emptyList()

    /**
     * Whether the aggregate `cucumberTest` task (all features) is registered
     * and wired into `check`. Default `true` (backward compatible). A consumer
     * that only wants focused runners (e.g. codex with 11 dedicated runners)
     * sets it to `false`: it then gets only the [additionalTasks].
     */
    var registerBaseTask: Boolean = true

    /**
     * Whether the `CucumberTaskSpec` tasks declared in [additionalTasks] are
     * wired into `check`. Default `false` (backward compatible): a consumer with
     * many focused runners (e.g. capsule with 22) would otherwise see `check`
     * balloon, and those runners are already executed by the `full-tests` CI
     * workflow. Opt in explicitly when `check` must cover every runner.
     */
    var additionalTasksInCheck: Boolean = false

    /**
     * CNV-20 US-5 — opt-in `verifyShardCoverage`: the focused runners must form an
     * exhaustive, disjoint partition of [featuresDir], and each one must exclude
     * [shardRequiredExclusions]. Default `false` (no task, consumers unchanged).
     */
    var shardCoverageEnabled: Boolean = false

    /** Directory holding the shard runners; default [scenariosDir] when enabled. */
    var shardRunnersDir: String? = null

    var shardRunnerPrefix: String = "CucumberShard"

    var shardRunnerSuffix: String = "Runner.kt"

    /** Tags every shard must exclude; `[ "@integration" ]` by default. */
    var shardRequiredExclusions: List<String> = listOf("@integration")
}
