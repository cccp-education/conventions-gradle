package build.workspace

/**
 * CNV-22.1 — the workspace resolution profile is a **build property**, never a
 * branch (`-Pworkspace.profile=local|ci|release`, D1). Gradle has no native
 * profile concept (Maven `<profiles>` are ignored), so the profile is a
 * property plus conditional logic.
 *
 *  * [LOCAL] — development against local source trees (`includeBuild`),
 *    `workspace.mode=integration`; source conventions allowed; never publishes.
 *  * [CI] — source rebuild from materialized checkouts at pinned SHAs,
 *    `workspace.mode=integration`; source conventions allowed (D5);
 *    never publishes; build-only (no tests).
 *  * [RELEASE] — published artefacts (Central/Portal), `workspace.mode=release`;
 *    source conventions forbidden; the only profile allowed to publish (D5,
 *    train).
 *
 * Pure domain: no Gradle types, no I/O.
 */
enum class WorkspaceProfile(val id: String) {
    LOCAL("local"),
    CI("ci"),
    RELEASE("release"),
    ;

    /** GBL-017 `workspace.mode` projection (D1). */
    val workspaceMode: String
        get() = if (this == RELEASE) MODE_RELEASE else MODE_INTEGRATION

    /** Source profiles substitute internal artefacts from source trees (D1). */
    val isSource: Boolean
        get() = this != RELEASE

    /** Only the release profile may publish (D5); local and ci never publish. */
    val allowsPublication: Boolean
        get() = this == RELEASE

    /** `build.conventions=source` is allowed in source profiles, forbidden in release (D5). */
    val sourceConventionsAllowed: Boolean
        get() = isSource

    /** `ci` materializes sources from `sources.yml`; `local` reads the working tree (D2). */
    val requiresMaterializedSources: Boolean
        get() = this == CI

    companion object {
        /** Build property name (`-Pworkspace.profile=local|ci|release`). */
        const val PROPERTY: String = "workspace.profile"

        /** Environment variable used by the source CI workflow (D1). */
        const val ENV: String = "WORKSPACE_PROFILE"

        /** GBL-017 `workspace.mode` values projected by the source profiles. */
        const val MODE_INTEGRATION: String = "integration"

        const val MODE_RELEASE: String = "release"

        /** Local development is the default when nothing selects a profile. */
        val DEFAULT: WorkspaceProfile = LOCAL

        /**
         * Parses the raw profile value strictly (trimmed, case-insensitive).
         *
         * @throws IllegalArgumentException for an unknown value: a silent
         *   fallback would run the wrong resolution profile.
         */
        fun parse(raw: String?): WorkspaceProfile {
            val value = raw?.trim()?.lowercase()
            if (value.isNullOrEmpty()) return DEFAULT
            return entries.firstOrNull { it.id == value }
                ?: throw IllegalArgumentException(
                    "Unknown workspace profile '$raw'. Expected 'local', 'ci' or 'release' " +
                        "(-P$PROPERTY=local|ci|release).",
                )
        }

        /**
         * Resolves the profile from the build property, then the
         * [ENV] environment variable, then the legacy `workspace.mode`. Existing
         * release trains only pass `-Pworkspace.mode=release`: they resolve to
         * [RELEASE] so publication keeps working without a profile property
         * (backward compatibility). Everything else defaults to [DEFAULT].
         */
        fun resolve(
            property: String?,
            environment: String?,
            workspaceMode: String? = null,
        ): WorkspaceProfile {
            if (!property.isNullOrBlank()) return parse(property)
            if (!environment.isNullOrBlank()) return parse(environment)
            if (workspaceMode?.trim()?.lowercase() == MODE_RELEASE) return RELEASE
            return DEFAULT
        }
    }
}
