package build.publishing

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * GBL-018 / CNV-20 US-3 — read-only: prints the next patch version of a catalogue
 * alias and every build-script literal that a bump would have to touch.
 *
 * This is the cheap half of a release session: the human still decides, but the
 * "what do I need to change" list is produced by the build, not by memory.
 */
@DisableCachingByDefault(because = "Read-only report.")
abstract class PrintNextVersionTask : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val catalogue: RegularFileProperty

    @get:Input
    abstract val alias: Property<String>

    /** Published artefact name; defaults to [alias]. */
    @get:Input
    @get:Optional
    abstract val artifact: Property<String>

    @get:Input
    @get:Optional
    abstract val pluginId: Property<String>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @TaskAction
    fun print() {
        val catalogueText = catalogue.get().asFile.readText()
        val current =
            PublishedPinAudit.versionOf(catalogueText, alias.get())
                ?: throw GradleException(
                    "alias '${alias.get()}' is not declared in [versions] of ${catalogue.get().asFile.path}",
                )
        val next =
            PublishedPinAudit.nextPatch(current)
                ?: throw GradleException("'$current' is not a dotted numeric version (alias '${alias.get()}')")

        val files = sources.files.filter { it.isFile }.associate { it.name to it.readText() }
        val findings =
            PublishedPinAudit.audit(
                files = files,
                artifact = artifact.orNull ?: alias.get(),
                expected = next,
                pluginId = pluginId.orNull,
            )

        logger.lifecycle("NEXT VERSION: ${alias.get()} $current -> $next")
        if (findings.isEmpty()) {
            logger.lifecycle("NEXT VERSION: no literal to change")
            return
        }
        logger.lifecycle("NEXT VERSION: ${findings.size} literal(s) to change for $next")
        findings.forEach { finding ->
            logger.lifecycle("  - ${finding.file}:${finding.line} ${finding.literal} (version ${finding.version})")
        }
    }
}
