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
     * CNV-25 (S-111) — optional Central Portal (nmcp) username override. `null`
     * (default) reads `ossrhUsername` from `~/.gradle/gradle.properties`, with an
     * empty-string fallback so an isolated CI checkout still configures. Never
     * hardcode a secret here: this lives in a versioned settings file.
     */
    var centralPortalUsername: String? = null

    /**
     * Optional Central Portal (nmcp) password override. `null` (default) reads
     * `ossrhPassword` from `~/.gradle/gradle.properties`; prefer a file-backed
     * secret or an external property, never a committed literal.
     */
    var centralPortalPassword: String? = null

    /**
     * Optional Central Portal publishing type (`AUTOMATIC` / `USER_MANAGED`).
     * `null` or blank (default) resolves to `AUTOMATIC`, preserving the historic
     * repository-local block.
     */
    var centralPortalPublishingType: String? = null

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
     * @param kind `maven` (default) or `ivy`
     * @param artifactPattern Ivy `patternLayout { artifact(pattern) }` — v2.1
     * @param metadataSourcesArtifact Ivy `metadataSources { artifact() }` — v2.1
     * @param includeModule Ivy `content { includeModule(group, module) }`, as
     *   `group:module` — v2.1
     */
    fun extraRepository(
        name: String,
        url: String,
        kind: String = WorkspaceExtraRepositories.MAVEN,
        artifactPattern: String? = null,
        metadataSourcesArtifact: Boolean = false,
        includeModule: String? = null,
    ) {
        extraRepositories.add(
            WorkspaceExtraRepository.of(
                name = name,
                url = url,
                kind = kind,
                artifactPattern = artifactPattern,
                metadataSourcesArtifact = metadataSourcesArtifact,
                includeModule = includeModule,
            ),
        )
    }
}
