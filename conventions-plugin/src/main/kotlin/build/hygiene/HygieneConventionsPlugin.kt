package build.hygiene

import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * CNV-HYG-1 / CNV-HYG-4 — the **engineering hygiene** convention.
 *
 * Registers two independent guards (group `verification`), each wired to
 * `check` by default:
 *
 * - `verifyActionsPinned`: every external GitHub Actions `uses:` reference in
 *   workflow files under `.github/workflows/` and composite actions under
 *   `.github/actions/` must be pinned to a full 40-hex commit SHA; local
 *   `./...` and `docker://` references are allowed. A missing version comment
 *   is reported as a warning, never a failure.
 * - `verifyChangelogEntry`: the consumer `CHANGELOG.md` must follow Keep a
 *   Changelog 1.1.0 + SemVer (title, Unreleased or version section,
 *   non-empty categories, optional bump-linked version entry and
 *   `### Validation` section).
 *
 * Opt-out is available per guard through
 * `hygieneConventions { actionsPinned { enabled = false } }` /
 * `hygieneConventions { changelog { enabled = false } }` or
 * `-PverifyActionsPinned.enabled=false` /
 * `-PverifyChangelogEntry.enabled=false` (the task is then skipped and no
 * longer wired to `check`).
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
        configureActionsPinned(project, extension)
        configureChangelog(project, extension)
    }

    private fun configureActionsPinned(
        project: Project,
        extension: HygieneConventionsExtension,
    ) {
        if (project.tasks.names.contains(VERIFY_ACTIONS_TASK)) return

        val actionsPinned = extension.actionsPinned
        val enabled =
            project.providers
                .gradleProperty(ACTIONS_ENABLED_PROPERTY)
                .map { value -> value.toBoolean() }
                .getOrElse(actionsPinned.enabled)
        val rootDir = actionsPinned.rootDir ?: project.rootDir

        val verify =
            project.tasks.register(VERIFY_ACTIONS_TASK, VerifyActionsPinnedTask::class.java) { task ->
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

    private fun configureChangelog(
        project: Project,
        extension: HygieneConventionsExtension,
    ) {
        if (project.tasks.names.contains(VERIFY_CHANGELOG_TASK)) return

        val changelog = extension.changelog
        val provider = project.providers
        val enabled =
            provider
                .gradleProperty(CHANGELOG_ENABLED_PROPERTY)
                .map { value -> value.toBoolean() }
                .getOrElse(changelog.enabled)
        val file = provider.gradleProperty(CHANGELOG_FILE_PROPERTY).getOrElse(changelog.file)
        val version = provider.gradleProperty(CHANGELOG_VERSION_PROPERTY).getOrElse(changelog.version)
        val requireValidationSection =
            provider
                .gradleProperty(CHANGELOG_REQUIRE_VALIDATION_PROPERTY)
                .map { value -> value.toBoolean() }
                .getOrElse(changelog.requireValidationSection)
        val rootDir = project.rootDir
        val changelogFile = rootDir.resolve(file)

        val verify =
            project.tasks.register(VERIFY_CHANGELOG_TASK, VerifyChangelogEntryTask::class.java) { task ->
                task.group = VERIFICATION_GROUP
                task.description =
                    "CNV-HYG-4 — validates CHANGELOG.md against Keep a Changelog 1.1.0 + SemVer " +
                        "(optional bump-linked expected version and ### Validation section)"
                task.changelogFile.set(changelogFile)
                task.rootDirectory.set(rootDir)
                task.expectedVersion.set(version)
                task.requireValidationSection.set(requireValidationSection)
                task.onlyIf { enabled }
            }

        if (enabled) {
            project.tasks.matching { it.name == "check" }.configureEach { checkTask ->
                checkTask.dependsOn(verify)
            }
        }
    }

    private companion object {
        const val VERIFY_ACTIONS_TASK = "verifyActionsPinned"
        const val VERIFY_CHANGELOG_TASK = "verifyChangelogEntry"
        const val ACTIONS_ENABLED_PROPERTY = "verifyActionsPinned.enabled"
        const val CHANGELOG_ENABLED_PROPERTY = "verifyChangelogEntry.enabled"
        const val CHANGELOG_FILE_PROPERTY = "verifyChangelogEntry.file"
        const val CHANGELOG_VERSION_PROPERTY = "verifyChangelogEntry.version"
        const val CHANGELOG_REQUIRE_VALIDATION_PROPERTY = "verifyChangelogEntry.requireValidationSection"
        const val VERIFICATION_GROUP = "verification"
    }
}
