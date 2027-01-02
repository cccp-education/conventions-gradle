package build

import build.guards.CheckOverheadVerification
import build.guards.GuardDuplicationVerification
import dev.detekt.gradle.extensions.DetektExtension
import dev.detekt.gradle.extensions.FailOnSeverity
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.jlleitschuh.gradle.ktlint.KtlintExtension

class LintConventionsPlugin : Plugin<Project> {

    override fun apply(project: Project) {
        project.pluginManager.apply("org.jlleitschuh.gradle.ktlint")

        // CNV-13.3 — the wrapper guard travels with the most widely applied
        // convention (lint: 28 consumers) so every CI enforces the workspace
        // Gradle version, even for builds that only adopt lint.
        GradleWrapperVerification.register(project)
        AdoptionAuditTask.register(project)

        // GBL-014-4 — `verifyChannel` used to exist only in builds applying
        // `.publishing`, so `academy`, `dashboard` and `jhipster` (plugin-publish
        // + lint, no `.publishing`) had no channel gate while their settings were
        // already projected. Since S-052 every convention registers it, so the
        // call below is kept for the widest-convention case and stays idempotent
        // (a build applying `.publishing` and `.lint` gets exactly one task).
        // The `check` wiring keeps its transition rule (explicit `-Pchannel`).
        ChannelVerificationTask.register(project)
        WorkspaceBomUpgradeCheckTask.register(project)
        WorkspaceBomPropagateTask.register(project)
        GuardDuplicationVerification.register(project)
        CheckOverheadVerification.register(project)

        // MEM-WARN-ZERO US-7 — static guard against build-script APIs deprecated
        // in Gradle 9.6 (Gradle 10 removes them). Scans the sibling Kotlin DSL
        // scripts of the project this convention is applied to; zero suppress.
        val deprecatedScripts =
            project.tasks.register("verifyNoDeprecatedBuildScripts", VerifyNoDeprecatedBuildScriptsTask::class.java) { task ->
                task.group = "verification"
                task.description = "Fails when a build script uses an API deprecated in Gradle 9.6+ (Gradle 10 removes it)."
                task.scripts.from(
                    project.layout.projectDirectory.asFileTree.matching { pattern ->
                        pattern.include("*.gradle.kts")
                        pattern.include("buildSrc/**/*.kts")
                        pattern.include("gradle/*.kts")
                        pattern.exclude("build/**")
                    },
                )
            }
        project.tasks.matching { task -> task.name == "check" }.configureEach { checkTask ->
            checkTask.dependsOn(deprecatedScripts)
        }

        val ktlint = project.extensions.getByType(KtlintExtension::class.java)
        ktlint.version.set("1.5.0")

        val javaVersion = System.getProperty("java.version") ?: ""
        if (!DetektCompatibility.supports(javaVersion)) {
            project.logger.warn(DetektCompatibility.diagnostic(javaVersion))
        } else {
            project.pluginManager.apply("dev.detekt")
            val detekt = project.extensions.getByType(DetektExtension::class.java)
            // 1.x -> 2.x migration, phase 1: detekt 2.x runs on JDK 25 (the 1.x
            // guard skipped it), but the workspace has no detekt baseline yet, so
            // `Never` reports without failing the build. Baselines + `Error` are
            // the per-component follow-up.
            detekt.failOnSeverity.set(FailOnSeverity.Never)
            // Isolated Projects forbids `project.rootProject.file(...)`: resolve
            // the config from the settings directory instead.
            val configFile = project.layout.settingsDirectory.file("config/detekt/detekt.yml").asFile
            if (configFile.exists()) {
                detekt.config.from(configFile)
            }
            // Robust wiring: react to the `check` task whenever it is registered
            // (base/java plugins may apply after this plugin), instead of the
            // former `findByName("check")?.dependsOn(...)` in afterEvaluate which
            // silently did nothing when `check` was absent at that moment.
            project.tasks.matching { task -> task.name == "check" }.configureEach { checkTask ->
                checkTask.dependsOn("detekt")
            }
        }
    }
}
