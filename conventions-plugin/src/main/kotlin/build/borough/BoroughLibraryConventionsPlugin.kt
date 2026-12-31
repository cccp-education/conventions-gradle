package build.borough

import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * `education.cccp.build.borough.library` — ergonomic facade for contract
 * library boroughs (N0/N1): applies `library`, `quality`, `lint` and `kover`.
 */
open class BoroughLibraryConventionsPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        BoroughFacade.apply(project, BoroughRole.LIBRARY)
    }
}
