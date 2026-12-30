package build.hygiene

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * CNV-HYG-4 — validates the consumer `CHANGELOG.md` against Keep a Changelog
 * 1.1.0 + SemVer through the pure [ChangelogValidator].
 *
 * A missing file is a failure with a clear message (unless the guard is
 * disabled, in which case the plugin marks the task `SKIPPED` and does not
 * wire it to `check`). Findings are printed as
 * `file:line [SEVERITY] code — message`; errors fail the build, warnings are
 * only logged. The task is registered and wired to `check` by
 * [HygieneConventionsPlugin].
 */
@DisableCachingByDefault(because = "Static validation of a single CHANGELOG; cheap and source-sensitive.")
abstract class VerifyChangelogEntryTask : DefaultTask() {

    /** CHANGELOG file; existence is checked in the action for a clear message. */
    @get:Internal
    abstract val changelogFile: RegularFileProperty

    /** Root used to render the CHANGELOG as a project-relative path. */
    @get:Internal
    abstract val rootDirectory: DirectoryProperty

    /** Expected release version (`X.Y.Z`); blank disables the bump-linked check. */
    @get:Input
    abstract val expectedVersion: Property<String>

    /** When true a missing `### Validation` section is an error instead of a warning. */
    @get:Input
    abstract val requireValidationSection: Property<Boolean>

    @TaskAction
    fun verify() {
        val root = rootDirectory.get().asFile
        val file = changelogFile.get().asFile
        val relative = file.relativeToOrNull(root)?.invariantSeparatorsPath ?: file.path
        if (!file.isFile) {
            throw GradleException(
                "CHANGELOG file not found: $relative (CNV-HYG-4). " +
                    "Add a Keep-a-Changelog 1.1.0 CHANGELOG at ${file.path}, " +
                    "or disable the guard with `-PverifyChangelogEntry.enabled=false` " +
                    "(template: `build/hygiene/CHANGELOG.template.md`).",
            )
        }

        val result =
            ChangelogValidator.validate(
                markdown = file.readText(),
                expectedVersion = expectedVersion.orNull,
                requireValidationSection = requireValidationSection.get(),
            )

        result.findings.forEach { finding -> logger.lifecycle(finding.render(relative)) }

        if (result.hasErrors) {
            val detail = result.errors.joinToString("\n") { "  " + it.render(relative) }
            throw GradleException(
                "CHANGELOG is not compliant (CNV-HYG-4, ${result.errors.size} error(s)):\n" +
                    "$detail\n" +
                    "Template: build/hygiene/CHANGELOG.template.md (Keep a Changelog 1.1.0 + SemVer).",
            )
        }

        logger.lifecycle(
            "CHANGELOG OK: $relative (${result.warnings.size} warning(s))",
        )
    }
}
