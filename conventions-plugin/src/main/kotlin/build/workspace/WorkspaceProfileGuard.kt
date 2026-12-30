package build.workspace

/**
 * CNV-22.1 — pure guards of the workspace profile (D1, D5).
 *
 * Returns actionable violation messages rather than Gradle exceptions so the
 * policy is unit-testable; the Gradle plugins and the generated
 * `workspace-init.gradle.kts` script turn them into failures.
 */
object WorkspaceProfileGuard {

    private const val SOURCE_CONVENTIONS: String = "source"

    /** The prefix that designates a publication task (GBL-017 D8). */
    const val PUBLISH_PREFIX: String = "publish"

    /**
     * `build.conventions=source` is allowed in `local` (outside CI) and in `ci`
     * (D5 relaxation), and always forbidden in `release` / train. Outside the
     * source CI profile, the historical CI refusal stays in force.
     */
    fun sourceConventionsViolation(
        profile: WorkspaceProfile,
        buildConventions: String?,
        ciEnvironment: Boolean = false,
    ): String? {
        val value = buildConventions?.trim()?.lowercase()
        if (value != SOURCE_CONVENTIONS) return null
        if (!profile.sourceConventionsAllowed) {
            return "build.conventions=source is forbidden in workspace.profile=${profile.id} " +
                "(CNV-22 D5): only the source profiles (local, ci) may consume the conventions from source."
        }
        if (ciEnvironment && profile != WorkspaceProfile.CI) {
            return "build.conventions=source is forbidden in CI unless workspace.profile=ci " +
                "(CNV-22 D5): the source CI workflow must select the ci profile explicitly."
        }
        return null
    }

    /**
     * A source profile must not run with `workspace.mode=release`, which would
     * open the publication door while the profile forbids it (D5).
     */
    fun workspaceModeViolation(
        profile: WorkspaceProfile,
        workspaceMode: String?,
    ): String? {
        val mode = workspaceMode?.trim()?.lowercase()
        if (mode == WorkspaceProfile.MODE_RELEASE && !profile.allowsPublication) {
            return "workspace.mode=release requires workspace.profile=release: " +
                "publication is forbidden in workspace.profile=${profile.id} (CNV-22 D5)."
        }
        return null
    }

    /** Any `publish*` task is refused unless the profile allows publication (release). */
    fun publicationViolation(
        profile: WorkspaceProfile,
        taskName: String,
    ): String? {
        if (profile.allowsPublication) return null
        val simpleName = taskName.substringAfterLast(':')
        if (!simpleName.startsWith(PUBLISH_PREFIX)) return null
        return "GBL-017 D8 / CNV-22 D5 — publication is forbidden in workspace.profile=${profile.id}: " +
            "'$taskName'. Only workspace.profile=release with workspace.mode=release may publish from a train."
    }

    /** All profile findings for the given build properties. */
    fun validate(
        profile: WorkspaceProfile,
        buildConventions: String?,
        workspaceMode: String?,
        ciEnvironment: Boolean = false,
    ): List<String> =
        listOfNotNull(
            sourceConventionsViolation(profile, buildConventions, ciEnvironment),
            workspaceModeViolation(profile, workspaceMode),
        )
}
