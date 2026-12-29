package build.workspace

/**
 * CNV-21-6 — one extra repository declared through the settings plugin
 * (`workspaceConventions.extraRepository(...)`), registered in
 * `dependencyResolutionManagement.repositories` **after** the standard
 * repositories in both channel modes (`central` and `jitpack`).
 *
 * Motivation: the settings plugin sets `RepositoriesMode.PREFER_SETTINGS`, so
 * repositories added at the project level by third-party plugins (e.g.
 * `node-gradle`'s Ivy `Node.js` repository) are ignored. [extraRepositories]
 * lets the repository declare the needed data while the logic stays in the
 * plugin.
 *
 * `kind` is `maven` (default) or `ivy`. For Ivy the plugin registers an
 * `ivy { name; setUrl }` repository; the optional data fields cover advanced
 * Ivy layouts (v2.1):
 * - [artifactPattern]: `patternLayout { artifact(pattern) }`
 * - [metadataSourcesArtifact]: `metadataSources { artifact() }`
 * - [includeModule]: `content { includeModule(group, module) }` (`group:module`)
 *
 * The optional fields apply to `ivy` only; a Maven repository rejects them.
 */
data class WorkspaceExtraRepository(
    val name: String,
    val url: String,
    val kind: String = WorkspaceExtraRepositories.MAVEN,
    val artifactPattern: String? = null,
    val metadataSourcesArtifact: Boolean = false,
    val includeModule: String? = null,
) {
    init {
        require(name.isNotBlank()) { "extra repository name must not be blank" }
        require(url.isNotBlank()) { "extra repository url must not be blank" }
        require(kind == WorkspaceExtraRepositories.MAVEN || kind == WorkspaceExtraRepositories.IVY) {
            "unsupported extra repository kind '$kind' (expected: maven, ivy)"
        }
        val hasIvyShape = artifactPattern != null || metadataSourcesArtifact || includeModule != null
        require(kind == WorkspaceExtraRepositories.IVY || !hasIvyShape) {
            "artifactPattern/metadataSourcesArtifact/includeModule are only supported for kind ivy"
        }
        artifactPattern?.let { require(it.isNotBlank()) { "extra repository artifactPattern must not be blank" } }
        includeModule?.let { require(WorkspaceExtraRepositories.isValidModule(it)) {
            "extra repository includeModule '$it' must be 'group:module'"
        } }
    }

    companion object {
        fun of(
            name: String,
            url: String,
            kind: String = WorkspaceExtraRepositories.MAVEN,
            artifactPattern: String? = null,
            metadataSourcesArtifact: Boolean = false,
            includeModule: String? = null,
        ): WorkspaceExtraRepository =
            WorkspaceExtraRepositories.create(
                name = name,
                url = url,
                kind = kind,
                artifactPattern = artifactPattern,
                metadataSourcesArtifact = metadataSourcesArtifact,
                includeModule = includeModule,
            )
    }
}

/**
 * CNV-21-6 — pure validation/normalization of the `extraRepositories` data:
 * trims name/url/pattern/module, normalizes `kind` case-insensitively to
 * `maven` or `ivy`, rejects blank values. Pure so it is unit-testable without
 * a Gradle build.
 */
object WorkspaceExtraRepositories {
    const val MAVEN = "maven"
    const val IVY = "ivy"

    fun normalizeKind(raw: String?): String =
        when (raw?.trim()?.lowercase()) {
            null, "", MAVEN -> MAVEN
            IVY -> IVY
            else -> error("unsupported extra repository kind '$raw' (expected: maven, ivy)")
        }

    fun isValidModule(value: String): Boolean {
        val parts = value.split(":")
        return parts.size == 2 && parts.all { it.isNotBlank() }
    }

    fun create(
        name: String,
        url: String,
        kind: String? = MAVEN,
        artifactPattern: String? = null,
        metadataSourcesArtifact: Boolean = false,
        includeModule: String? = null,
    ): WorkspaceExtraRepository =
        WorkspaceExtraRepository(
            name = name.trim(),
            url = url.trim(),
            kind = normalizeKind(kind),
            artifactPattern = artifactPattern?.trim()?.takeIf { it.isNotEmpty() },
            metadataSourcesArtifact = metadataSourcesArtifact,
            includeModule = includeModule?.trim()?.takeIf { it.isNotEmpty() },
        )
}
