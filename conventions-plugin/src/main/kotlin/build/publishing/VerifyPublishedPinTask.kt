package build.publishing

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * GBL-018 / CNV-20 US-1 — fails when a build keeps a stale literal version of an
 * internal artefact. The expected version is injected by the consumer (catalogue
 * or property), never read from a neighbour's tree.
 *
 * Replaces the hand-copied `*PluginPublicationTest` (≥ 8 boroughs): the logic is
 * tested once, the data (artifact, expected version, plugin id) stays in the
 * components.
 */
@DisableCachingByDefault(because = "Static pin audit; cheap and source-sensitive.")
abstract class VerifyPublishedPinTask : DefaultTask() {

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:Input
    abstract val artifact: Property<String>

    @get:Input
    abstract val expectedVersion: Property<String>

    @get:Input
    @get:Optional
    abstract val pluginId: Property<String>

    @TaskAction
    fun verify() {
        val files = sources.files.filter { it.isFile }.associate { it.name to it.readText() }
        val findings =
            PublishedPinAudit.audit(
                files = files,
                artifact = artifact.get(),
                expected = expectedVersion.get(),
                pluginId = pluginId.orNull,
            )
        if (findings.isNotEmpty()) {
            throw GradleException(
                "stale published pin for '${artifact.get()}' (expected ${expectedVersion.get()}):\n" +
                    findings.joinToString("\n") { "  - ${it.file}:${it.line} ${it.literal} (version ${it.version})" } +
                    "\nBump the literal to ${expectedVersion.get()}, or derive it from the catalogue. " +
                    "See CNV-20 / GBL-018.",
            )
        }
        logger.lifecycle("PUBLISHED PIN OK: ${artifact.get()} == ${expectedVersion.get()}")
    }
}
