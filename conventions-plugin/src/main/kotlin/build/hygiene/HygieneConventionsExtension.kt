package build.hygiene

import org.gradle.api.Action
import java.io.File
import javax.inject.Inject

/**
 * CNV-HYG-1 — declarative configuration of the Actions SHA-pinning guard.
 *
 * The guard is enabled by default once the `education.cccp.build.hygiene`
 * convention is applied: a consumer opts in by applying the convention, just
 * like every other convention plugin.
 */
open class HygieneConventionsExtension @Inject constructor() {

    val actionsPinned: ActionsPinnedConventionsExtension = ActionsPinnedConventionsExtension()

    fun actionsPinned(action: Action<ActionsPinnedConventionsExtension>) {
        action.execute(actionsPinned)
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
