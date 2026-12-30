package build.workspace

import org.gradle.api.provider.ProviderFactory

/**
 * CNV-22.1 — Gradle adapter that reads the workspace profile inputs
 * (`-Pworkspace.profile`, `WORKSPACE_PROFILE`, legacy `-Pworkspace.mode`) and
 * applies the pure [WorkspaceProfileGuard]. Kept separate from the pure domain
 * so [WorkspaceProfile] and [WorkspaceProfileGuard] stay Gradle-free.
 */
object WorkspaceProfileResolver {

    /** Resolves the effective profile for this build. */
    fun resolve(providers: ProviderFactory): WorkspaceProfile =
        WorkspaceProfile.resolve(
            property = providers.gradleProperty(WorkspaceProfile.PROPERTY).orNull,
            environment = providers.environmentVariable(WorkspaceProfile.ENV).orNull,
            workspaceMode = providers.gradleProperty("workspace.mode").orNull,
        )

    /** Pure guard findings for the build properties. */
    fun findings(
        providers: ProviderFactory,
        profile: WorkspaceProfile,
    ): List<String> =
        WorkspaceProfileGuard.validate(
            profile = profile,
            buildConventions = providers.gradleProperty("build.conventions").orNull,
            workspaceMode = providers.gradleProperty("workspace.mode").orNull,
            ciEnvironment = providers.environmentVariable("CI").orNull == "true",
        )

    /** Resolves the profile and fails loudly when a guard is violated. */
    fun requireValid(providers: ProviderFactory): WorkspaceProfile {
        val profile = resolve(providers)
        val findings = findings(providers, profile)
        require(findings.isEmpty()) { findings.joinToString("\n") }
        return profile
    }
}
