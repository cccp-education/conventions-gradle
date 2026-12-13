package build

import javax.inject.Inject

open class GradlePluginConventionsExtension @Inject constructor() {
    var enableDynamicAgentLoading: Boolean = true
    var maxHeapSize: String? = null
    var parallelExecution: Boolean = false
    var fixAnnotationsConflict: Boolean = false

    /**
     * Gradle Plugin Portal compatibility declaration (workspace default: `true`).
     * Every plugin declares Configuration Cache and (incubating) Isolated
     * Projects support; a consumer that has not proven a feature opts out with
     * `false`; see
     * https://plugins.gradle.org/docs/publish-plugin#declaring-compatibility
     */
    var configurationCache: Boolean = PluginCompatibility.DEFAULT_SUPPORTED
    var isolatedProjects: Boolean = PluginCompatibility.DEFAULT_SUPPORTED
}
