package build.components

import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * `education.cccp.build.components.library` — ergonomic facade for contract
 * library components (N0/N1): applies `library`, `quality`, `lint` and `kover`.
 */
open class LibraryConventionsPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        Facade.apply(project, Role.LIBRARY)
    }
}
