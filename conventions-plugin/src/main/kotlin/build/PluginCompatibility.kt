package build

/**
 * Gradle Plugin Portal compatibility declaration policy.
 *
 * Reference:
 * https://plugins.gradle.org/docs/publish-plugin#declaring-compatibility
 *
 * Publishing a plugin without a compatibility declaration is **deprecated**
 * and will eventually be rejected by the Portal; declaring a feature as
 * unsupported has no negative consequence. The convention therefore declares
 * every known feature as `false` by default (an honest claim) and lets a
 * plugin that has proven a feature opt in to `true` through the
 * `gradlePluginConventions` extension.
 *
 * Pure object (no Gradle type) so the policy is unit-testable without a build.
 */
object PluginCompatibility {

    /** The authoritative Portal documentation for this policy. */
    const val DOCUMENTATION_URL =
        "https://plugins.gradle.org/docs/publish-plugin#declaring-compatibility"

    /** Guard task wired to `check` for builds that publish to the Portal. */
    const val TASK_NAME = "verifyPluginCompatibility"

    const val FEATURE_CONFIGURATION_CACHE = "configurationCache"
    const val FEATURE_ISOLATED_PROJECTS = "isolatedProjects"

    /**
     * Workspace policy: every plugin is expected to support the Configuration
     * Cache and (incubating) Isolated Projects, so the default declaration is
     * `true`. A consumer that has not proven a feature can opt out through the
     * `gradlePluginConventions { … = false }` extension.
     */
    const val DEFAULT_SUPPORTED = true

    /** The compatibility features declared by the convention, in doc order. */
    val FEATURES: List<String> =
        listOf(FEATURE_CONFIGURATION_CACHE, FEATURE_ISOLATED_PROJECTS)

    /**
     * The features the convention may declare for a given runtime.
     *
     * `isolatedProjects` only exists since `org.gradle.plugin:compatibility-plugin`
     * 1.1.0 (Plugin Publish 2.2.1); an older runtime exposes only
     * `configurationCache`. Calling the missing property would throw a
     * `NoSuchMethodError`, so the feature set is projected on what the runtime
     * actually exposes.
     */
    fun featuresToDeclare(isolatedProjectsSupported: Boolean): List<String> =
        if (isolatedProjectsSupported) {
            FEATURES
        } else {
            listOf(FEATURE_CONFIGURATION_CACHE)
        }

    /**
     * Detects whether the loaded compatibility plugin exposes
     * `isolatedProjects`.
     */
    fun supportsIsolatedProjects(featuresType: Class<*>): Boolean =
        featuresType.methods.any { method ->
            method.name == "getIsolatedProjects" || method.name == "setIsolatedProjects"
        }

    /**
     * Plugin declarations that carry no compatibility declaration, from the
     * number of compatibility actions registered for each declaration.
     * Sorted so the diagnostic is deterministic.
     */
    fun undeclared(declaredActions: Map<String, Int>): List<String> =
        declaredActions.filterValues { count -> count <= 0 }.keys.sorted()

    /** Actionable failure message for [undeclared] declarations. */
    fun missingDeclarationMessage(pluginNames: List<String>): String =
        "Gradle Plugin Portal compatibility is not declared for: " +
            pluginNames.joinToString(", ") +
            ". Apply `education.cccp.build.gradle-plugin` (which declares the " +
            "default) or declare `compatibility { features { configurationCache = false } }` " +
            "on each plugin. See $DOCUMENTATION_URL"
}
