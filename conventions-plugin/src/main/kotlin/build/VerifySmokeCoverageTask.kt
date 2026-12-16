package build

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * GBL-019 US-1 — fails when a declared deliverable has no tagged smoke test.
 *
 * The scan is static (see [SmokeCoverage]) and cheap; it prevents the recurring
 * class "we forgot to wire it" from coming back silently.
 */
@DisableCachingByDefault(because = "Static coverage scan; cheap and source-sensitive.")
abstract class VerifySmokeCoverageTask : DefaultTask() {

    @get:Input
    abstract val tag: Property<String>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @TaskAction
    fun verify() {
        val tagged = sources.files.filter { it.isFile }.associate { it.path to it.readText() }
        val finding = SmokeCoverage.evaluate(tagged, tag.get()) ?: return
        throw GradleException(
            finding.message + "\n" +
                "Add a @Tag(\"${tag.get()}\") test that asserts a usage property " +
                "(pages, duration, audio track, EPUB validity…), or remove the deliverable declaration. " +
                "See GBL-019.",
        )
    }
}
