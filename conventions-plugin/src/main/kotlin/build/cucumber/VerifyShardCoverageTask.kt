package build.cucumber

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * GBL-018 / CNV-20 US-5 — fails when the focused Cucumber runners no longer form
 * an exhaustive, disjoint partition of the features, or when a shard drops the
 * aggregate exclusion (`not @integration`).
 *
 * Replaces the hand-copied `*CucumberShardCoverageTest` (≥ 5 boroughs): the logic
 * is tested once; the feature directory, runner prefix and required exclusions
 * stay data of the component (CNV-20 DSL). CNV-20.7 extends the audit to the
 * runner/task/CI wiring and the optional functional shard partition.
 */
@DisableCachingByDefault(because = "Static source audit; cheap and source-sensitive.")
abstract class VerifyShardCoverageTask : DefaultTask() {

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val features: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val shardRunners: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val supportSources: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val buildScriptFiles: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val ciWorkflowFiles: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val ciContractFiles: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val ktlintBaselineFiles: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val functionalTestSources: ConfigurableFileCollection

    /** Tags every shard must exclude (typically `@integration`). */
    @get:Input
    abstract val requiredExclusions: ListProperty<String>

    @get:Input
    abstract val allowTagPartitionedOverlap: Property<Boolean>

    @get:Input
    abstract val minShardCount: Property<Int>

    @get:Input
    abstract val taskPrefix: Property<String>

    @get:Input
    abstract val unitWorkflowCommand: Property<String>

    @get:Input
    abstract val unitContractCommand: Property<String>

    @get:Input
    abstract val scenarioTagSplitSpec: ListProperty<String>

    @get:Input
    abstract val functionalShardCoverageEnabled: Property<Boolean>

    @get:Input
    abstract val functionalClassSuffix: Property<String>

    @get:Input
    abstract val functionalShardSelector: Property<String>

    @get:Input
    abstract val functionalShardPackagePrefix: Property<String>

    @get:Input
    abstract val functionalExcludeSmokeTag: Property<Boolean>

    @get:Input
    abstract val functionalShardTaskPattern: Property<String>

    @get:Input
    abstract val functionalShardMinCount: Property<Int>

    @TaskAction
    fun verify() {
        val featureFiles = features.files.filter { it.isFile }.sortedBy { it.name }
        if (featureFiles.isEmpty()) {
            throw GradleException(
                "shard coverage: no feature file found. Check cucumberConventions { featuresDir = ... } " +
                    "(CNV-20.5 / GBL-018).",
            )
        }
        val runnerFiles = shardRunners.files.filter { it.isFile }.sortedBy { it.name }
        if (runnerFiles.isEmpty()) {
            throw GradleException(
                "shard coverage: no shard runner found. Check " +
                    "cucumberConventions { shardRunnersDir = ...; shardRunnerPrefix = ...; shardRunnerSuffix = ... } " +
                    "(CNV-20.5 / GBL-018).",
            )
        }

        val runnerTexts = runnerFiles.map { it.readText() }
        val supportTexts = supportSources.files.filter { it.isFile }.sortedBy { it.name }.map { it.readText() }
        val constants = CucumberShardPartition.collectConstants(supportTexts + runnerTexts)
        val shards =
            runnerFiles.mapIndexed { index, file ->
                CucumberShardPartition.parse(file.name, runnerTexts[index], constants)
            }
        val featureContents = featureFiles.associate { it.name to it.readText() }
        val scenarioSplits =
            scenarioTagSplitSpec
                .get()
                .mapNotNull { spec ->
                    val file = spec.substringBefore('=', "").trim()
                    val tags =
                        spec
                            .substringAfter('=', "")
                            .split(',')
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                    if (file.isEmpty() || tags.isEmpty()) null else file to tags
                }.toMap()
        val findings =
            CucumberShardPartition
                .audit(
                    features = featureFiles.map { it.name },
                    shards = shards,
                    requiredExclusions = requiredExclusions.get(),
                    allowTagPartitionedOverlap = allowTagPartitionedOverlap.getOrElse(false),
                    featureContents = featureContents,
                    scenarioTagSplits = scenarioSplits,
                ).toMutableList()
        if (minShardCount.getOrElse(0) > 0 && shards.size < minShardCount.get()) {
            findings +=
                CucumberShardPartition.Finding(
                    CucumberShardPartition.RULE_TOO_FEW_SHARDS,
                    "expected at least ${minShardCount.get()} shard runner(s), found ${shards.size}",
                )
        }

        val buildFile = buildScriptFiles.files.firstOrNull { it.isFile }
        val ciWorkflowFile = ciWorkflowFiles.files.firstOrNull { it.isFile }
        val ciContractFile = ciContractFiles.files.firstOrNull { it.isFile }
        if (buildScriptFiles.files.isNotEmpty()) {
            val wiring =
                CucumberShardWiring.audit(
                    runnerClassNames = runnerFiles.map { it.nameWithoutExtension },
                    buildScript = buildFile?.readText(),
                    ciWorkflow = ciWorkflowFile?.readText(),
                    ciContract = ciContractFile?.readText(),
                    taskPrefix = taskPrefix.get(),
                    unitWorkflowCommand = unitWorkflowCommand.getOrElse(""),
                    unitContractCommand = unitContractCommand.getOrElse(""),
                    minTasks = minShardCount.getOrElse(0),
                )
            findings +=
                wiring.map { CucumberShardPartition.Finding(it.rule, it.detail) }
            if (buildFile == null) {
                findings +=
                    CucumberShardPartition.Finding(
                        CucumberShardWiring.RULE_SHARD_TASK_MISSING,
                        "configured build script was not found",
                    )
            }
            if (ciWorkflowFiles.files.isNotEmpty() && ciWorkflowFile == null) {
                findings +=
                    CucumberShardPartition.Finding(
                        CucumberShardWiring.RULE_SHARD_TASK_NOT_WIRED,
                        "configured CI workflow was not found",
                    )
            }
            if (ciContractFiles.files.isNotEmpty() && ciContractFile == null) {
                findings +=
                    CucumberShardPartition.Finding(
                        CucumberShardWiring.RULE_UNIT_COMMAND_MISSING,
                        "configured CI contract was not found",
                    )
            }
        }

        if (functionalShardCoverageEnabled.getOrElse(false)) {
            val sources =
                functionalTestSources.files
                    .filter { it.isFile }
                    .sortedBy { it.path }
                    .map { FunctionalShardCoverage.SourceFile(it.name, it.readText()) }
            val functionalFindings =
                FunctionalShardCoverage.audit(
                    mode = functionalShardSelector.get(),
                    sources = sources,
                    buildScript = buildFile?.readText(),
                    ciWorkflow = ciWorkflowFile?.readText(),
                    classSuffix = functionalClassSuffix.get(),
                    packagePrefix = functionalShardPackagePrefix.getOrElse(""),
                    excludeSmokeTag = functionalExcludeSmokeTag.getOrElse(false),
                    taskPattern = functionalShardTaskPattern.getOrElse(""),
                    minTasks = functionalShardMinCount.getOrElse(0),
                )
            findings +=
                functionalFindings.map { CucumberShardPartition.Finding(it.rule, it.detail) }
        }

        ktlintBaselineFiles.files.firstOrNull()?.let { baseline ->
            val content = if (baseline.isFile) baseline.readText() else null
            val ktlintFindings = FunctionalShardCoverage.auditKtlintBaseline(baseline.name, content)
            findings +=
                ktlintFindings.map { CucumberShardPartition.Finding(it.rule, it.detail) }
        }

        if (findings.isNotEmpty()) {
            throw GradleException(
                "shard coverage failed (${featureFiles.size} feature(s), ${shards.size} shard(s)):\n" +
                    findings
                        .distinct()
                        .sortedWith(compareBy({ it.rule }, { it.detail }))
                        .joinToString("\n") { "  - [${it.rule}] ${it.detail}" } +
                    "\nAssign every feature to exactly one shard and keep the aggregate exclusions. " +
                    "See CNV-20.5 / GBL-018.",
            )
        }
        logger.lifecycle(
            "SHARD COVERAGE OK: ${shards.size} shard(s) cover ${featureFiles.size} feature(s) exactly once " +
                "(exclusions ${requiredExclusions.get().joinToString(", ")})",
        )
    }
}
