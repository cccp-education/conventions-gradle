package build.hygiene

import org.gradle.api.Action
import java.io.File
import javax.inject.Inject

/**
 * CNV-HYG-1 / CNV-HYG-4 — declarative configuration of the engineering
 * hygiene guards.
 *
 * Each guard is enabled by default once the `education.cccp.build.hygiene`
 * convention is applied: a consumer opts in by applying the convention, just
 * like every other convention plugin.
 */
open class HygieneConventionsExtension @Inject constructor() {

    val actionsPinned: ActionsPinnedConventionsExtension = ActionsPinnedConventionsExtension()

    val changelog: ChangelogConventionsExtension = ChangelogConventionsExtension()

    fun actionsPinned(action: Action<ActionsPinnedConventionsExtension>) {
        action.execute(actionsPinned)
    }

    fun changelog(action: Action<ChangelogConventionsExtension>) {
        action.execute(changelog)
    }
}

/**
 * Configuration of `verifyActionsPinned`.
 *
 * [enabled] can be overridden from the command line with
 * `-PverifyActionsPinned.enabled=true|false`. [rootDir] defaults to
 * `project.rootDir` when `null`; workflow files under `.github/workflows/`
 * (`.yml` / `.yaml`) and composite actions under `.github/actions/`
 * (`action.yml` / `action.yaml`) are scanned below it.
 */
open class ActionsPinnedConventionsExtension @Inject constructor() {

    /** Default true once the convention is applied. */
    var enabled: Boolean = true

    /** Directory containing `.github`; `null` means `project.rootDir`. */
    var rootDir: File? = null
}

/**
 * Configuration of `verifyChangelogEntry` (CNV-HYG-4).
 *
 * All properties can be overridden from the command line with
 * `-PverifyChangelogEntry.enabled=true|false`,
 * `-PverifyChangelogEntry.file=<relative path>`,
 * `-PverifyChangelogEntry.version=<X.Y.Z>` and
 * `-PverifyChangelogEntry.requireValidationSection=true|false`.
 *
 * [file] is resolved relative to `project.rootDir`.
 */
open class ChangelogConventionsExtension @Inject constructor() {

    /** Default true once the convention is applied. */
    var enabled: Boolean = true

    /** CHANGELOG path relative to `project.rootDir`. */
    var file: String = "CHANGELOG.md"

    /** Expected release version (`X.Y.Z`); empty disables the bump-linked check. */
    var version: String = ""

    /** When true a missing `### Validation` section is an error instead of a warning. */
    var requireValidationSection: Boolean = false
}
