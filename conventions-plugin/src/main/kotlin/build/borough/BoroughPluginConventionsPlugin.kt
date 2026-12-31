package build.borough

import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * `education.cccp.build.borough.plugin` — ergonomic facade for plugin boroughs
 * (N2/N3): applies `gradle-plugin`, `publishing`, `quality`, `lint`, `kover`
 * and `hygiene`.
 */
open class BoroughPluginConventionsPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        BoroughFacade.apply(project, BoroughRole.PLUGIN)
    }
}
