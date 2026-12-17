package build.publishing

import org.gradle.api.Project
import org.gradle.api.publish.PublishingExtension
import org.gradle.plugin.devel.GradlePluginDevelopmentExtension

/**
 * GBL-021 D21.3 — registers `printSurface` for any build that publishes: the
 * authority (`sources` convention) and the plugin/library conventions alike.
 */
object SurfaceTaskRegistrar {

    const val TASK = "printSurface"

    fun register(project: Project) {
        val pluginIds =
            if (project.plugins.hasPlugin("java-gradle-plugin")) {
                project.extensions
                    .getByType(GradlePluginDevelopmentExtension::class.java)
                    .plugins
                    .names
                    .toList()
            } else {
                emptyList()
            }
        val publications =
            if (project.plugins.hasPlugin("maven-publish")) {
                project.extensions.getByType(PublishingExtension::class.java).publications.names.toList()
            } else {
                emptyList()
            }
        project.tasks.register(TASK, PrintSurfaceTask::class.java) { task ->
            task.group = "surface"
            task.description =
                "GBL-021 — writes the consumer surface (coordinate, plugin ids, publications, task names)"
            // The surface is version-free: the published version is a separate input
            // of verifyBumpMatchesSurface, so a bump alone is not a surface change.
            task.coordinate.set("${project.group}:${project.name}")
            task.pluginIds.set(pluginIds)
            task.publications.set(publications)
            task.taskNames.set(
                project.tasks
                    .filter { it.group in SURFACE_GROUPS }
                    .map { it.name }
                    .sorted()
                    .filterNot { it == TASK },
            )
            task.surfaceFile.set(project.layout.buildDirectory.file("surface.txt"))
        }
    }
}

/** Only the workspace task groups: Gradle built-ins are not a consumer surface. */
private val SURFACE_GROUPS =
    setOf("workspace", "verification", "publishing", "catalogue", "surface", "documentation")
