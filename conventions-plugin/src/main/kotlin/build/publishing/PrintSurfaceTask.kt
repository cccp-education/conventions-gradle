package build.publishing

import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * GBL-021 D21.3 — writes `build/surface.txt` for this artefact. The published
 * copy (committed) is the baseline `verifyBumpMatchesSurface` compares against.
 */
@DisableCachingByDefault(because = "Writes a small report from the configured project; cheaper than hashing it.")
abstract class PrintSurfaceTask : DefaultTask() {

    @get:Input
    abstract val coordinate: Property<String>

    @get:Input
    abstract val pluginIds: ListProperty<String>

    @get:Input
    abstract val publications: ListProperty<String>

    @get:Input
    abstract val taskNames: ListProperty<String>

    @get:OutputFile
    abstract val surfaceFile: RegularFileProperty

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun print() {
        val target = surfaceFile.get().asFile
        target.parentFile?.mkdirs()
        target.writeText(
            SurfaceManifest.render(
                coordinate.get(),
                pluginIds.get(),
                publications.get(),
                taskNames.get(),
            ),
        )
        logger.lifecycle("SURFACE WRITTEN: ${coordinate.get()} -> ${target.path}")
    }
}
