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

    /**
     * CNV-21-6 — extra repositories registered in
     * `dependencyResolutionManagement.repositories` after the standard
     * repositories, in both channel modes (`central` and `jitpack`).
     *
     * Needed because `RepositoriesMode.PREFER_SETTINGS` ignores repositories
     * added at the project level by third-party plugins (e.g. `node-gradle`'s
     * Ivy `Node.js` repository). Empty by default: existing behaviour is
     * unchanged.
     */
    val extraRepositories: MutableList<WorkspaceExtraRepository> = mutableListOf()

    /**
     * Adds an extra repository to [extraRepositories].
     *
     * @param name repository name (non-blank)
     * @param url repository URL (non-blank)
     * @param kind `maven` (default) or `ivy`; for `ivy` the plugin registers a
     *   plain repository (default layout — custom `patternLayout`/
     *   `metadataSources`/`content` filters are not expressible in v2)
     */
    fun extraRepository(
        name: String,
        url: String,
        kind: String = WorkspaceExtraRepositories.MAVEN,
    ) {
        extraRepositories.add(WorkspaceExtraRepository.of(name = name, url = url, kind = kind))
    }
}
