package build.workspace

import org.gradle.api.Action
import org.gradle.api.Plugin
import org.gradle.api.initialization.Settings
import org.gradle.api.initialization.resolve.RepositoriesMode

/**
 * CNV-20.6 / CNV-21-4 — the shared settings plugin `education.cccp.build.workspace`.
 *
 * Factorises the duplicated `settings.gradle.kts` logic (57 blocks measured):
 * channel projection (`central` / `jitpack`), `dependencyResolutionManagement`
 * repositories, the published workspace catalogue `ws`, the JitPack repository
 * and the `useModule` shim for the `education.cccp.build.*` conventions.
 *
 * Bootstrap invariant: the settings plugin is resolved through the consumer's
 * own `pluginManagement` block (Central/Plugin Portal). Once applied, its
 * `settingsEvaluated` callback configures everything else — including the
 * JitPack repository and shim needed by the *project* plugin resolution.
 * `nmcpSettings` credentials stay a data block in the repository (the plugin
 * does not depend on the nmcp settings plugin).
 */
open class WorkspaceSettingsPlugin : Plugin<Settings> {

    override fun apply(settings: Settings) {
        val extension =
            settings.extensions.create(
                "workspaceConventions",
                WorkspaceSettingsExtension::class.java,
            )

        settings.gradle.settingsEvaluated(
            Action { evaluated ->
                configure(evaluated, extension)
            },
        )
    }

    private fun configure(
        settings: Settings,
        extension: WorkspaceSettingsExtension,
    ) {
        val providers = settings.providers
        val channel = WorkspaceCatalogCoordinates.normalizeChannel(providers.gradleProperty("channel").orNull)
        val useMavenLocal =
            extension.useMavenLocal ?: (providers.gradleProperty("useMavenLocal").orNull == "true")
        val jitpack = WorkspaceCatalogCoordinates.isJitpack(channel)

        configurePluginManagement(settings, jitpack, useMavenLocal, extension)
        configureDependencyResolution(settings, jitpack, useMavenLocal)
        configureCatalog(settings, channel, extension)

        extension.projectName?.takeIf { it.isNotBlank() }?.let { name ->
            settings.rootProject.name = name
        }
    }

    private fun configurePluginManagement(
        settings: Settings,
        jitpack: Boolean,
        useMavenLocal: Boolean,
        extension: WorkspaceSettingsExtension,
    ) {
        val repositories = settings.pluginManagement.repositories
        if (useMavenLocal) {
            repositories.mavenLocal()
        }
        repositories.gradlePluginPortal()
        repositories.mavenCentral()

        if (jitpack) {
            repositories.maven(
                Action { repo ->
                    repo.name = "JitPack"
                    repo.setUrl("https://jitpack.io")
                },
            )
            val conventionsVersion =
                extension.jitpackConventionsVersion
                    ?: error(
                        "workspaceConventions.jitpackConventionsVersion is required on the jitpack channel " +
                            "(CNV-20.6)",
                    )
            val module = WorkspaceCatalogCoordinates.jitpackConventionsModule(conventionsVersion)
            settings.pluginManagement.resolutionStrategy.eachPlugin(
                Action { details ->
                    if (WorkspaceCatalogCoordinates.isConventionsPluginId(details.requested.id.id)) {
                        details.useModule(module)
                    }
                },
            )
        }
    }

    private fun configureDependencyResolution(
        settings: Settings,
        jitpack: Boolean,
        useMavenLocal: Boolean,
    ) {
        val dependencyResolution = settings.dependencyResolutionManagement
        dependencyResolution.repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
        val repositories = dependencyResolution.repositories
        if (useMavenLocal) {
            repositories.mavenLocal()
        }
        repositories.mavenCentral()
        repositories.gradlePluginPortal()
        if (jitpack) {
            repositories.maven(
                Action { repo ->
                    repo.name = "JitPack"
                    repo.setUrl("https://jitpack.io")
                },
            )
        }
    }

    private fun configureCatalog(
        settings: Settings,
        channel: String,
        extension: WorkspaceSettingsExtension,
    ) {
        val catalogVersion =
            extension.catalogVersion?.takeIf { it.isNotBlank() }
                ?: error("workspaceConventions.catalogVersion is required (CNV-20.6)")
        val notation =
            WorkspaceCatalogCoordinates.catalogNotation(
                channel = channel,
                catalogVersion = catalogVersion,
                jitpackVersion = extension.jitpackCatalogVersion,
            )
        val catalogName = extension.catalogName
        settings.dependencyResolutionManagement.versionCatalogs.create(
            catalogName,
            Action { catalog ->
                catalog.from(notation)
            },
        )
    }
}
