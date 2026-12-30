package build.hygiene

import org.gradle.api.Action
import java.io.File
import javax.inject.Inject

/**
 * CNV-HYG-1 / CNV-HYG-4 / CNV-HYG-6 — declarative configuration of the
 * engineering hygiene guards.
 *
 * Each guard is enabled by default once the `education.cccp.build.hygiene`
 * convention is applied: a consumer opts in by applying the convention, just
 * like every other convention plugin.
 */
open class HygieneConventionsExtension @Inject constructor() {

    val actionsPinned: ActionsPinnedConventionsExtension = ActionsPinnedConventionsExtension()

    val changelog: ChangelogConventionsExtension = ChangelogConventionsExtension()

    val evals: EvalsConventionsExtension = EvalsConventionsExtension()

    fun actionsPinned(action: Action<ActionsPinnedConventionsExtension>) {
        action.execute(actionsPinned)
    }

    fun changelog(action: Action<ChangelogConventionsExtension>) {
        action.execute(changelog)
    }

    fun evals(action: Action<EvalsConventionsExtension>) {
        action.execute(evals)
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

/**
 * Configuration of `verifyEvals` (CNV-HYG-6).
 *
 * All properties can be overridden from the command line with
 * `-PverifyEvals.enabled=true|false`,
 * `-PverifyEvals.fixturesDir=<relative path>` and
 * `-PverifyEvals.requireOverEngineeringCriterion=true|false`.
 *
 * [fixturesDir] is resolved relative to `project.rootDir` and is expected to
 * contain `rubrics/<id>.rubric` and `scenarios/<id>.scenario`.
 */
open class EvalsConventionsExtension @Inject constructor() {

    /** Default true once the convention is applied. */
    var enabled: Boolean = true

    /** Fixtures directory relative to `project.rootDir`. */
    var fixturesDir: String = ".evals"

    /** When true every rubric must declare a `refuse-over-engineering` criterion. */
    var requireOverEngineeringCriterion: Boolean = true
}
