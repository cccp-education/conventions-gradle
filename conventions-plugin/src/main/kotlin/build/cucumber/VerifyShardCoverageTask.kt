package build.cucumber

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.provider.ListProperty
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
 * stay data of the borough (CNV-20 DSL).
 */
@DisableCachingByDefault(because = "Static source audit; cheap and source-sensitive.")
abstract class VerifyShardCoverageTask : DefaultTask() {

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val features: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val shardRunners: ConfigurableFileCollection

    /** Tags every shard must exclude (typically `@integration`). */
    @get:Input
    abstract val requiredExclusions: ListProperty<String>

    @TaskAction
    fun verify() {
        val featureFiles = features.files.filter { it.isFile }
        if (featureFiles.isEmpty()) {
            throw GradleException(
                "shard coverage: no feature file found. Check cucumberConventions { featuresDir = ... } " +
                    "(CNV-20.5 / GBL-018).",
            )
        }
        val runnerFiles = shardRunners.files.filter { it.isFile }
        if (runnerFiles.isEmpty()) {
            throw GradleException(
                "shard coverage: no shard runner found. Check " +
                    "cucumberConventions { shardRunnersDir = ...; shardRunnerPrefix = ...; shardRunnerSuffix = ... } " +
                    "(CNV-20.5 / GBL-018).",
            )
        }

        val shards = runnerFiles.sortedBy { it.name }.map { CucumberShardPartition.parse(it.name, it.readText()) }
        val findings =
            CucumberShardPartition.audit(
                features = featureFiles.map { it.name },
                shards = shards,
                requiredExclusions = requiredExclusions.get(),
            )
        if (findings.isNotEmpty()) {
            throw GradleException(
                "shard coverage failed (${featureFiles.size} feature(s), ${shards.size} shard(s)):\n" +
                    findings.joinToString("\n") { "  - [${it.rule}] ${it.detail}" } +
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
