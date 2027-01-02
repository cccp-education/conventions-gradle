package build.components

import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * `education.cccp.build.components.plugin` — ergonomic facade for plugin
 * components (N2/N3): applies `gradle-plugin`, `publishing`, `quality`, `lint`,
 * `kover` and `hygiene`.
 */
open class PluginConventionsPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        Facade.apply(project, Role.PLUGIN)
    }
}
