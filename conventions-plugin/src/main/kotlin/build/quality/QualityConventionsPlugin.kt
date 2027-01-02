package build.quality

import org.gradle.api.Action
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

/**
 * CNV-21-4 — the frozen `quality` convention: one policy, no per-build knobs.
 *
 * Applies the in-classpath gates every published components repeated by hand:
 * `allWarningsAsErrors`, explicit API strict on the published `main`
 * compilation, Kotlin ABI validation, and dependency locking.
 *
 * External-plugin blocks (Spotless/SPDX, CycloneDX SBOM, Dokka) remain declared
 * by the repository (plugin identity/version is data) — see the CNV-21-4
 * cadrage for the v2 wiring decision.
 */
open class QualityConventionsPlugin : Plugin<Project> {

    @OptIn(ExperimentalAbiValidation::class)
    override fun apply(project: Project) {
        project.extensions.create("qualityConventions", QualityConventionsExtension::class.java)
        project.pluginManager.withPlugin(
            "org.jetbrains.kotlin.jvm",
            Action {
                val kotlin = project.extensions.getByType(KotlinJvmProjectExtension::class.java)
                kotlin.compilerOptions.allWarningsAsErrors.set(true)
                kotlin.abiValidation()
                project.tasks.withType(KotlinCompile::class.java).configureEach(
                    Action { task ->
                        if (task.name == "compileKotlin") {
                            task.compilerOptions.freeCompilerArgs.add("-Xexplicit-api=strict")
                        }
                    },
                )
            },
        )
        project.pluginManager.withPlugin(
            "java",
            Action {
                project.dependencyLocking.lockAllConfigurations()
            },
        )
    }
}
