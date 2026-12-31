package build.borough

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
 * The role is carried by the plugin id (`...borough.plugin` /
 * `...borough.library`) rather than by an extension property: Gradle applies
 * the `plugins {}` block before the script body, so a role read from the
 * extension would force deferred application and hide the extensions that
 * consumers configure in their script body (`gradlePlugin {}`,
 * `publishingConventions {}`, ...).
 */
object BoroughFacade {
    const val ID_PREFIX: String = "education.cccp.build.borough"

    fun pluginId(role: BoroughRole): String = "$ID_PREFIX.${role.id}"

    fun apply(
        project: Project,
        role: BoroughRole,
    ) {
        val conflicting =
            BoroughRole.entries.firstOrNull { other ->
                other != role && project.plugins.hasPlugin(pluginId(other))
            }
        if (conflicting != null) {
            throw GradleException(
                "Borough facade role conflict: ${pluginId(role)} cannot be combined " +
                    "with ${pluginId(conflicting)} — declare exactly one borough role.",
            )
        }
        role.conventionPluginIds.forEach { id -> project.pluginManager.apply(id) }
    }
}
