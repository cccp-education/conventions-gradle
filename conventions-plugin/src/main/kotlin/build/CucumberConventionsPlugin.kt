package build

import build.cucumber.VerifyShardCoverageTask
import build.pin.WorkspaceBomPinVerification
import org.gradle.api.Action
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.testing.junitplatform.JUnitPlatformOptions
import java.time.Duration

open class CucumberConventionsPlugin : Plugin<Project> {

    override fun apply(project: Project) {
        // GBL-014 / S-052 — a build that only applies `.cucumber` (e.g. the
        // container-provision consumer) must still get the channel gate.
        ChannelVerificationTask.register(project)
        WorkspaceBomUpgradeCheckTask.register(project)
        WorkspaceBomPropagateTask.register(project)
        WorkspaceBomPinVerification.register(project)

        val extension = project.extensions.create(
            "cucumberConventions",
            CucumberConventionsExtension::class.java
        )

        JvmProjectConventions.configureTestKitHome(project)

        project.afterEvaluate {
            configureCucumber(project, extension)
        }
    }

    private fun configureCucumber(project: Project, extension: CucumberConventionsExtension) {
        project.pluginManager.apply("java")

        val sourceSets = project.extensions.getByType(SourceSetContainer::class.java)
        val testSourceSet = sourceSets.getByName("test")
        val mainSourceSet = sourceSets.getByName("main")

        // CNV-7.1 — Centralise les deps cucumber + platform BOM (tue le bug 6.0.3 plantuml)
        val testImplConfig = testSourceSet.implementationConfigurationName
        if (extension.configureTestDependencies) {
            TestDependencies.addPlatformBom(project, testImplConfig)
            TestDependencies.addCucumberDeps(project, testImplConfig)
        }

        if (extension.configureSourceSets) {
            testSourceSet.resources.srcDir(extension.featuresDir)
            testSourceSet.java.srcDir(extension.scenariosDir)
        }

        // CNV-19.1 — a consumer made only of focused runners (codex: 11) can
        // skip the aggregate task instead of hand-rolling every one.
        if (extension.registerBaseTask) {
            val cucumberTest = project.tasks.register(extension.cucumberTestTaskName, Test::class.java) { task ->
                task.testClassesDirs = testSourceSet.output.classesDirs
                task.classpath = project.configurations.getByName(testSourceSet.runtimeClasspathConfigurationName) +
                    testSourceSet.output +
                    mainSourceSet.output

                configureJUnitPlatform(task, extension.parallel, extension.timeoutMinutes)
            }

            project.tasks.named("test", Test::class.java) { task ->
                task.filter.excludeTestsMatching("*.scenarios.*")
            }

            project.tasks.named("check") { checkTask ->
                checkTask.dependsOn(cucumberTest)
            }
        }

        extension.additionalTasks.forEach { spec ->
            val additionalTask = project.tasks.register(spec.name, Test::class.java) { task ->
                task.group = spec.group
                spec.description?.takeIf { it.isNotBlank() }?.let { text ->
                    task.description = text
                }
                task.testClassesDirs = testSourceSet.output.classesDirs
                task.classpath = project.configurations.getByName(testSourceSet.runtimeClasspathConfigurationName) +
                testSourceSet.output +
                mainSourceSet.output

                if (spec.runnerClass != null) {
                    task.filter.includeTestsMatching(spec.runnerClass)
                }
                if (spec.features.isNotEmpty()) {
                    task.systemProperty("cucumber.features", spec.features.joinToString(","))
                }
                if (spec.tags.isNotEmpty()) {
                    task.systemProperty("cucumber.filter.tags", spec.tags.joinToString(" and "))
                }
                if (spec.shouldRunAfterTest) {
                    task.shouldRunAfter(project.tasks.named("test"))
                }
                if (spec.alwaysRerun) {
                    task.outputs.upToDateWhen { false }
                }

                val isParallel = spec.parallel || extension.parallel
                val timeout = spec.timeoutMinutes ?: extension.timeoutMinutes
                configureJUnitPlatform(task, isParallel, timeout)
            }

            // Opt-in only: a consumer with many focused runners keeps `check`
            // fast by default (S-019 P2-B).
            if (extension.additionalTasksInCheck) {
                project.tasks.named("check") { checkTask ->
                    checkTask.dependsOn(additionalTask)
                }
            }
        }

        // CNV-20 US-5 — opt-in shard partition guard (replaces the hand-copied
        // `*CucumberShardCoverageTest`): exhaustive, disjoint, exclusions kept.
        if (extension.shardCoverageEnabled) {
            val runnersDir = extension.shardRunnersDir ?: extension.scenariosDir
            val verifyShards =
                project.tasks.register("verifyShardCoverage", VerifyShardCoverageTask::class.java) { task ->
                    task.group = "verification"
                    task.description =
                        "CNV-20.5 — Cucumber shards cover every feature exactly once and keep " +
                            extension.shardRequiredExclusions.joinToString(", ")
                    task.features.from(
                        project.fileTree(extension.featuresDir) { tree -> tree.include("**/*.feature") },
                    )
                    task.shardRunners.from(
                        project.fileTree(runnersDir) { tree ->
                            tree.include("${extension.shardRunnerPrefix}*${extension.shardRunnerSuffix}")
                        },
                    )
                    task.requiredExclusions.set(extension.shardRequiredExclusions)
                    task.allowTagPartitionedOverlap.set(extension.shardTagPartitionedOverlap)
                    task.minShardCount.set(extension.shardMinCount)
                    task.supportSources.from(extension.shardSupportSources.map { project.file(it) })
                    extension.shardBuildScript?.let { task.buildScriptFiles.from(project.file(it)) }
                    extension.shardCiWorkflow?.let { task.ciWorkflowFiles.from(project.file(it)) }
                    extension.shardCiContract?.let { task.ciContractFiles.from(project.file(it)) }
                    task.taskPrefix.set("cucumberTestShard")
                    task.unitWorkflowCommand.set(extension.shardUnitWorkflowCommand ?: "")
                    task.unitContractCommand.set(extension.shardCiContractCommand ?: "")
                    task.scenarioTagSplitSpec.set(
                        extension.shardScenarioTagSplit.map { (file, tags) ->
                            "$file=${tags.joinToString(",")}"
                        },
                    )
                    extension.shardKtlintBaseline?.let { task.ktlintBaselineFiles.from(project.file(it)) }
                    task.functionalShardCoverageEnabled.set(extension.functionalShardCoverageEnabled)
                    task.functionalClassSuffix.set(extension.functionalClassSuffix)
                    task.functionalShardSelector.set(extension.functionalShardSelector)
                    task.functionalShardPackagePrefix.set(extension.functionalShardPackagePrefix)
                    task.functionalExcludeSmokeTag.set(extension.functionalExcludeSmokeTag)
                    task.functionalShardTaskPattern.set(extension.functionalShardTaskPattern)
                    task.functionalShardMinCount.set(extension.functionalShardMinCount)
                    extension.functionalTestDir?.let { dir ->
                        task.functionalTestSources.from(
                            project.fileTree(dir) { tree -> tree.include("**/*.kt") },
                        )
                    }
                }
            project.tasks.matching { it.name == "check" }.configureEach { checkTask ->
                checkTask.dependsOn(verifyShards)
            }
        }
    }

    private fun configureJUnitPlatform(
        task: Test,
        parallel: Boolean,
        timeoutMinutes: Int?
    ) {
        // CNV-21 — a focused Cucumber suite may legitimately discover no test
        // (tag/feature subset empty). The convention freezes the tolerant
        // behaviour instead of repeating the block per consumer.
        task.failOnNoDiscoveredTests.set(false)
        task.useJUnitPlatform(object : Action<JUnitPlatformOptions> {
            override fun execute(options: JUnitPlatformOptions) {
                options.excludeEngines("junit-jupiter")
            }
        })
        task.systemProperty("cucumber.junit-platform.naming-strategy", "long")

        if (parallel) {
            task.systemProperty("cucumber.execution.parallel.enabled", "true")
        }

        timeoutMinutes?.let { minutes ->
            task.timeout.set(Duration.ofMinutes(minutes.toLong()))
        }
    }
}
