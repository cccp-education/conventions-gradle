package build

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.api.tasks.testing.Test

/**
 * GBL-019 US-1 — the deliverable smoke convention.
 *
 * Wires a smoke that proves an artefact is **usable**, not merely produced:
 *
 * * `smokeTest` runs the `@Tag("<tag>")` tests of the functional test source
 *   set and is **never** part of `check` (the smoke is slow and needs real
 *   binaries: it is promoted on `main` only once stable);
 * * `writeSmokeReport` turns the checks recorded by the test into
 *   `build/smoke/report.json` and fails on a `FAIL` verdict — the report is
 *   written even on failure;
 * * `verifySmokeCoverage` fails when a declared deliverable has no tagged test;
 * * `smoke` is the lifecycle that runs the test and its finalizer.
 *
 * Mechanics live here; the assertion belongs to each component (GBL-019 D1).
 */
open class SmokeConventionsPlugin : Plugin<Project> {

    override fun apply(project: Project) {
        // A smoke runs tagged tests: apply the convention that owns the
        // functionalTest source set and its test classpath (idempotent, by class).
        project.pluginManager.apply(FunctionalTestConventionsPlugin::class.java)

        val extension = project.extensions.create("smoke", SmokeConventionsExtension::class.java)
        project.afterEvaluate { configure(project, extension) }
    }

    private fun configure(
        project: Project,
        extension: SmokeConventionsExtension,
    ) {
        val sourceSets = project.extensions.getByType(SourceSetContainer::class.java)
        val sourceSet = sourceSets.findByName(extension.sourceSetName)
            ?: error("smoke: source set '${extension.sourceSetName}' not found (GBL-019)")

        val checks = project.layout.projectDirectory.file(extension.checksFile)
        val report = project.layout.buildDirectory.file(extension.reportFile)

        // D2 — the smoke tag never runs inside the normal functional test (and
        // therefore never inside `check`).
        project.tasks.withType(Test::class.java).matching { it.name == "functionalTest" }.configureEach { task ->
            task.useJUnitPlatform { platform -> platform.excludeTags(extension.tag) }
        }

        val smokeTest = project.tasks.register(SMOKE_TEST_TASK, Test::class.java) { task ->
            task.group = VERIFICATION_GROUP
            task.description = "Runs the @Tag(\"${extension.tag}\") deliverable smoke (GBL-019)."
            task.testClassesDirs = sourceSet.output.classesDirs
            task.classpath =
                project.configurations.getByName(sourceSet.runtimeClasspathConfigurationName) + sourceSet.output
            task.useJUnitPlatform { platform -> platform.includeTags(extension.tag) }
            // A smoke must never be skipped: the artefact could change without a
            // single input of the test task changing (S-031).
            task.outputs.upToDateWhen { false }
            task.shouldRunAfter("functionalTest")
            task.systemProperty("smoke.checksFile", checks.asFile.absolutePath)
            extension.deliverable?.let { artifact -> task.systemProperty("smoke.artifact", artifact) }
        }

        val writeReport = project.tasks.register(REPORT_TASK, WriteSmokeReportTask::class.java) { task ->
            task.group = VERIFICATION_GROUP
            task.description = "Writes build/smoke/report.json from the recorded checks and fails on FAIL (GBL-019)."
            task.checks.from(checks)
            task.artifact.set(extension.deliverable ?: project.name)
            task.reportFile.set(report)
            task.versions.put("conventions", ConventionsVersion.version(javaClass.classLoader))
            // GBL-019 US-5 — the version that produced the artefact: plugin name +
            // version, and the workspace lock SHA (property > extension > CI SHA).
            task.versions.put("plugin", project.name)
            project.version.toString().takeIf { it.isNotBlank() && it != "unspecified" }?.let { version ->
                task.versions.put("pluginVersion", version)
            }
            val lockSha =
                project.providers.gradleProperty("smoke.lockSha").orNull?.takeIf { it.isNotBlank() }
                    ?: extension.lockSha?.takeIf { it.isNotBlank() }
                    ?: System.getenv("GITHUB_SHA")?.takeIf { it.isNotBlank() }
            lockSha?.let { task.versions.put("lockSha", it) }
            task.mustRunAfter(smokeTest)
        }
        smokeTest.configure { it.finalizedBy(writeReport) }

        project.tasks.register(LIFECYCLE_TASK) { task ->
            task.group = VERIFICATION_GROUP
            task.description = "Deliverable smoke: runs the tagged tests then writes the report (GBL-019)."
            task.dependsOn(smokeTest)
        }

        if (extension.deliverable != null) {
            val coverage = project.tasks.register(COVERAGE_TASK, VerifySmokeCoverageTask::class.java) { task ->
                task.group = VERIFICATION_GROUP
                task.description = "Fails when the declared deliverable has no @Tag(\"${extension.tag}\") test (GBL-019)."
                task.tag.set(extension.tag)
                val directories = extension.coverageSources ?: listOf("src/${extension.sourceSetName}/kotlin")
                directories.forEach { directory ->
                    task.sources.from(
                        project.fileTree(project.file(directory)) { tree -> tree.include("**/*.kt", "**/*.java") },
                    )
                }
            }
            project.tasks.matching { it.name == "check" }.configureEach { checkTask ->
                checkTask.dependsOn(coverage)
            }
        }
    }

    private companion object {
        const val SMOKE_TEST_TASK = "smokeTest"
        const val REPORT_TASK = "writeSmokeReport"
        const val COVERAGE_TASK = "verifySmokeCoverage"
        const val LIFECYCLE_TASK = "smoke"
        const val VERIFICATION_GROUP = "verification"
    }
}
