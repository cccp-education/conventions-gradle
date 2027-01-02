package build.components

import org.gradle.api.GradleException
import org.gradle.api.Project

/**
 * CNV-27 — ergonomic facade over the `education.cccp.build.*` conventions.
 *
 * The facade is strictly additive: it only applies the convention plugins
 * mapped to the declared role and carries no configuration of its own. Every
 * convention remains individually applicable and overridable; opt-ins
 * (`jdbc`, `smoke`, `cucumber`, `functional-test`, `sources`,
 * `logback-exclusion`) stay explicit.
 *
 * The role is carried by the plugin id (`...components.plugin` /
 * `...components.library`) rather than by an extension property: Gradle applies
 * the `plugins {}` block before the script body, so a role read from the
 * extension would force deferred application and hide the extensions that
 * consumers configure in their script body (`gradlePlugin {}`,
 * `publishingConventions {}`, ...).
 */
object Facade {
    const val ID_PREFIX: String = "education.cccp.build.components"

    fun pluginId(role: Role): String = "$ID_PREFIX.${role.id}"

    fun apply(
        project: Project,
        role: Role,
    ) {
        val conflicting =
            Role.entries.firstOrNull { other ->
                other != role && project.plugins.hasPlugin(pluginId(other))
            }
        if (conflicting != null) {
            throw GradleException(
                "Components facade role conflict: ${pluginId(role)} cannot be combined " +
                    "with ${pluginId(conflicting)} — declare exactly one components role.",
            )
        }
        role.conventionPluginIds.forEach { id -> project.pluginManager.apply(id) }
    }
}
