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
 * `kind` is `maven` (default) or `ivy`. For Ivy the plugin registers a plain
 * `ivy { name; setUrl }` repository (default layout): custom `patternLayout`,
 * `metadataSources` or `content` filters are **not** expressible in v2 and
 * remain a local `settings.gradle.kts` block or a future v2.1 knob.
 */
data class WorkspaceExtraRepository(
    val name: String,
    val url: String,
    val kind: String = WorkspaceExtraRepositories.MAVEN,
) {
    init {
        require(name.isNotBlank()) { "extra repository name must not be blank" }
        require(url.isNotBlank()) { "extra repository url must not be blank" }
        require(kind == WorkspaceExtraRepositories.MAVEN || kind == WorkspaceExtraRepositories.IVY) {
            "unsupported extra repository kind '$kind' (expected: maven, ivy)"
        }
    }

    companion object {
        fun of(
            name: String,
            url: String,
            kind: String = WorkspaceExtraRepositories.MAVEN,
        ): WorkspaceExtraRepository =
            WorkspaceExtraRepositories.create(name = name, url = url, kind = kind)
    }
}

/**
 * CNV-21-6 — pure validation/normalization of the `extraRepositories` data:
 * trims name/url, normalizes `kind` case-insensitively to `maven` or `ivy`,
 * rejects blank values. Pure so it is unit-testable without a Gradle build.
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

    fun create(
        name: String,
        url: String,
        kind: String? = MAVEN,
    ): WorkspaceExtraRepository =
        WorkspaceExtraRepository(
            name = name.trim(),
            url = url.trim(),
            kind = normalizeKind(kind),
        )
}
