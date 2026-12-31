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

    /** Whether the convention adds [featuresDir]/[scenariosDir] to the test source set. */
    var configureSourceSets: Boolean = true

    /** Whether the convention adds the cucumber test dependencies and platform BOM. */
    var configureTestDependencies: Boolean = true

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

    /** Allow a feature in several shards when every overlapping shard has a non-blank tag filter. */
    var shardTagPartitionedOverlap: Boolean = false

    /** Minimum number of shard runners expected (`0` = no minimum). */
    var shardMinCount: Int = 0

    /** Optional build script (relative to the project dir) for runner/task wiring checks. */
    var shardBuildScript: String? = null

    /** Optional CI workflow (relative to the project dir) for shard task wiring checks. */
    var shardCiWorkflow: String? = null

    /** Optional CI contract script (relative to the project dir). */
    var shardCiContract: String? = null

    /** Command needle expected in [shardCiWorkflow] for the plain unit test job. */
    var shardUnitWorkflowCommand: String? = null

    /** Command needle expected in [shardCiContract] for the plain unit test job. */
    var shardCiContractCommand: String? = null

    /** Support sources (relative to the project dir) providing constants used by runner annotations. */
    var shardSupportSources: List<String> = emptyList()

    /** Scenario tag-split coverage: feature filename -> tags (each scenario carries exactly one). */
    var shardScenarioTagSplit: Map<String, List<String>> = emptyMap()

    /** Optional ktlint baseline (relative to the project dir) that must exist and exempt no file. */
    var shardKtlintBaseline: String? = null

    /** Whether the functional-test shard partition is audited by the convention guard. */
    var functionalShardCoverageEnabled: Boolean = false

    /** Functional test sources directory (relative to the project dir). */
    var functionalTestDir: String? = null

    /** File name suffix used to discover functional test classes in `workflow-tests` mode. */
    var functionalClassSuffix: String = "FunctionalTest.kt"

    /** Functional shard selector: `workflow-tests` (`--tests`) or `build-include-tests`. */
    var functionalShardSelector: String = "workflow-tests"

    /** Package prefix matched by `--tests` in `workflow-tests` mode (e.g. `slider.`). */
    var functionalShardPackagePrefix: String = ""

    /** Whether `@Tag("smoke")` classes are excluded from the functional partition. */
    var functionalExcludeSmokeTag: Boolean = false

    /** Regex of functional shard task names to wire in the CI workflow (`""` = skip). */
    var functionalShardTaskPattern: String = "functionalTestShard[A-Z]"

    /** Minimum number of functional shard tasks expected (`0` = no minimum). */
    var functionalShardMinCount: Int = 0
}
