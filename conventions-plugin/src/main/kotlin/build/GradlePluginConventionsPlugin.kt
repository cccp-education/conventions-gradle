package build

import build.guards.CheckOverheadVerification
import build.guards.GuardDuplicationVerification
import build.pin.WorkspaceBomPinVerification
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.plugin.compatibility.compatibility
import org.gradle.plugin.devel.GradlePluginDevelopmentExtension

class GradlePluginConventionsPlugin : Plugin<Project> {

    override fun apply(project: Project) {
        // GBL-014 / S-052 — a plugin build keeps its channel gate even when it
        // does not apply `.lint`/`.publishing`.
        ChannelVerificationTask.register(project)
        WorkspaceBomUpgradeCheckTask.register(project)
        WorkspaceBomPropagateTask.register(project)
        WorkspaceBomPinVerification.register(project)
        GuardDuplicationVerification.register(project)
        CheckOverheadVerification.register(project)

        project.pluginManager.apply("java-gradle-plugin")
        project.pluginManager.apply("maven-publish")
        project.pluginManager.apply("org.jetbrains.kotlin.jvm")

        val extension = project.extensions.create(
            "gradlePluginConventions",
            GradlePluginConventionsExtension::class.java
        )

        JvmProjectConventions.configureJava(project)
        JvmProjectConventions.configureKotlin(project)
        JvmProjectConventions.configureRepositories(project)
        JvmProjectConventions.configureBuildCache(project)
        JvmProjectConventions.configureTestTasks(project) {
            TestTaskOptions(
                extension.enableDynamicAgentLoading,
                extension.maxHeapSize,
                extension.parallelExecution
            )
        }
        JvmProjectConventions.configureTestDependencies(project)
        JvmProjectConventions.configureTestKitHome(project)
        configureAnnotationsConflict(project, extension)
        configurePluginCompatibility(project, extension)
        JvmProjectConventions.registerGuards(project)
    }

    /**
     * Gradle Plugin Portal compatibility metadata (CNV-18 / S-057).
     *
     * Reference:
     * https://plugins.gradle.org/docs/publish-plugin#declaring-compatibility
     *
     * Every plugin declaration receives an explicit compatibility declaration
     * by convention, so no consumer can silently publish without it (the
     * Portal deprecates that and will eventually reject it). The default is
     * `false` for both features: declaring an unsupported feature is honest
     * and recommended, while a false positive can have the badge revoked. A
     * consumer that has proven a feature opts in through the
     * `gradlePluginConventions { configurationCache = true }` extension.
     *
     * The compatibility extension is only present when the consumer applies
     * Plugin Publish 2.1.0+ (which auto-applies
     * `org.gradle.plugin-compatibility`). The `withPlugin` hook makes the
     * default independent of the order of the consumer's `plugins {}` block.
     *
     * `isolatedProjects` only exists since compatibility-plugin 1.1.0 (Plugin
     * Publish 2.2.1), so it is set only when the loaded runtime exposes it. A
     * consumer on 2.1.0 would otherwise hit `NoSuchMethodError`.
     */
    private fun configurePluginCompatibility(
        project: Project,
        extension: GradlePluginConventionsExtension,
    ) {
        project.pluginManager.withPlugin("org.gradle.plugin-compatibility") {
            // Lazy values: the extension DSL block may be declared after the
            // `gradlePlugin { plugins { … } }` block. A provider is resolved at
            // serialization time, so the final extension value wins without
            // forcing an ordering; a per-plugin explicit `compatibility { }`
            // still overrides it (it replaces the property value).
            val configurationCache = project.provider { extension.configurationCache }
            val isolatedProjects = project.provider { extension.isolatedProjects }

            project.extensions.configure(GradlePluginDevelopmentExtension::class.java) { gradlePlugin ->
                gradlePlugin.plugins.all { declaration ->
                    declaration.compatibility { compatibility ->
                        compatibility.features { features ->
                            features.configurationCache.set(configurationCache)
                            if (PluginCompatibility.supportsIsolatedProjects(features.javaClass)) {
                                features.isolatedProjects.set(isolatedProjects)
                            }
                        }
                    }
                }
            }
            // A build that publishes to the Portal gets the enforcement gate.
            PluginCompatibilityVerification.register(project)
        }

        // Plugin Publish < 2.1.0 does not auto-apply the compatibility plugin:
        // registering the guard anyway is what surfaces the upgrade need as an
        // actionable failure instead of a silent, undeclared publication.
        project.pluginManager.withPlugin("com.gradle.plugin-publish") {
            PluginCompatibilityVerification.register(project)
        }
    }

    // CNV-12.2 — fixAnnotationsConflict (Famille 6 CODE_REVIEW_GLOBALE)
    private fun configureAnnotationsConflict(project: Project, extension: GradlePluginConventionsExtension) {
        if (extension.fixAnnotationsConflict) {
            project.buildscript.configurations.all { config ->
                config.resolutionStrategy.eachDependency { details ->
                    if (details.requested.group == "org.jetbrains" && details.requested.name == "annotations") {
                        details.useVersion("26.0.2-1")
                    }
                }
            }
        }
    }
}
