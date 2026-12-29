package build.workspace

/**
 * CNV-20.6 / CNV-21-4 — data of the [WorkspaceSettingsPlugin]: the logic lives in
 * the plugin, the versions/identity stay in the repository `settings.gradle.kts`.
 *
 * Every field is optional so a repository can adopt the plugin progressively:
 * absent data means the corresponding block is left untouched.
 */
open class WorkspaceSettingsExtension {
    /** Published workspace catalogue version (`education.cccp:workspace-catalog:<version>`). */
    var catalogVersion: String? = null

    /** JitPack tag of the workspace catalogue (defaults to `v<catalogVersion>`). */
    var jitpackCatalogVersion: String? = null

    /** JitPack tag of the conventions plugin used by the `useModule` shim. */
    var jitpackConventionsVersion: String? = null

    /** Name of the published workspace catalogue created in `versionCatalogs`. */
    var catalogName: String = "ws"

    /** Optional root project name override. */
    var projectName: String? = null

    /** Opt-in `mavenLocal()` (defaults to `-PuseMavenLocal=true`). */
    var useMavenLocal: Boolean? = null
}
