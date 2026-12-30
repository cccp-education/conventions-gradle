package build.hygiene

import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * CNV-HYG-1 — the **GitHub Actions hygiene** convention.
 *
 * Registers `verifyActionsPinned` (group `verification`) and wires it to
 * `check` by default. Every external `uses:` reference in workflow files
 * under `.github/workflows/` and composite actions under `.github/actions/`
 * must be pinned to a full 40-hex commit SHA; local `./...` and `docker://`
 * references are allowed. A missing version comment is reported as a warning,
 * never a failure.
 *
 * Opt-out is available through `hygieneConventions { actionsPinned { enabled =
 * false } }` or `-PverifyActionsPinned.enabled=false` (the task is then
 * skipped and no longer wired to `check`).
 */
open class HygieneConventionsPlugin : Plugin<Project> {

    override fun apply(project: Project) {
        project.pluginManager.apply("base")

        val extension = project.extensions.create("hygieneConventions", HygieneConventionsExtension::class.java)

        project.afterEvaluate { configure(project, extension) }
    }

    private fun configure(
        project: Project,
        extension: HygieneConventionsExtension,
    ) {
        if (project.tasks.names.contains(VERIFY_TASK)) return

        val actionsPinned = extension.actionsPinned
        val enabled =
            project.providers
                .gradleProperty(ENABLED_PROPERTY)
                .map { value -> value.toBoolean() }
                .getOrElse(actionsPinned.enabled)
        val rootDir = actionsPinned.rootDir ?: project.rootDir

        val verify =
            project.tasks.register(VERIFY_TASK, VerifyActionsPinnedTask::class.java) { task ->
                task.group = VERIFICATION_GROUP
                task.description =
                    "CNV-HYG-1 — fails on unpinned GitHub Actions uses: references " +
                        "(expected full 40-hex commit SHA)"
                task.rootDirectory.set(rootDir)
                task.sources.from(
                    project.fileTree(rootDir) { tree ->
                        tree.include(
                            ".github/workflows/*.yml",
                            ".github/workflows/*.yaml",
                            ".github/actions/**/action.yml",
                            ".github/actions/**/action.yaml",
                        )
                    },
                )
                task.onlyIf { enabled }
            }

        if (enabled) {
            project.tasks.matching { it.name == "check" }.configureEach { checkTask ->
                checkTask.dependsOn(verify)
            }
        }
    }

    private companion object {
        const val VERIFY_TASK = "verifyActionsPinned"
        const val ENABLED_PROPERTY = "verifyActionsPinned.enabled"
        const val VERIFICATION_GROUP = "verification"
    }
}
