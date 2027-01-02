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
 * GBL-018 / CNV-20 US-2 — fails when the POM this build is about to publish does
 * not import the workspace BOM, does not carry the expected coordinates, or is
 * not mirrored by a plugin marker pointing back at the artefact.
 *
 * Replaces the hand-copied `PublishedPomCharacterizationTest` (≥ 2 boroughs):
 * the logic is tested once, the data (coordinates, BOM, plugin id) stays in the
 * components and is injected by Gradle (D5-RACE).
 */
@DisableCachingByDefault(because = "Static POM audit; cheap and source-sensitive.")
abstract class VerifyPublishedPomTask : DefaultTask() {

    /** Generated POMs (`build/publications/<publication>/pom-default.xml`). */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val poms: ConfigurableFileCollection

    @get:Input
    abstract val groupId: Property<String>

    @get:Input
    abstract val artifactId: Property<String>

    @get:Input
    abstract val version: Property<String>

    @get:Input
    abstract val bomGroupId: Property<String>

    @get:Input
    abstract val bomArtifactId: Property<String>

    @get:Input
    abstract val bomVersion: Property<String>

    @get:Input
    @get:Optional
    abstract val pluginId: Property<String>

    @get:Input
    abstract val requireBomImport: Property<Boolean>

    @TaskAction
    fun verify() {
        val files = poms.files.filter { it.isFile }
        if (files.isEmpty()) {
            throw GradleException(
                "published POM guard: no generated POM found. Expected " +
                    "build/publications/<publication>/pom-default.xml — does this build declare a " +
                    "Maven publication? (CNV-20 / GBL-018)",
            )
        }
        val contents = files.associate { file -> publicationOf(file) to file.readText() }
        val findings =
            PublishedPomAudit.audit(
                poms = contents,
                expected =
                    PublishedPomAudit.Coordinates(
                        groupId = groupId.get(),
                        artifactId = artifactId.get(),
                        version = version.get(),
                    ),
                bom =
                    PublishedPomAudit.Bom(
                        groupId = bomGroupId.get(),
                        artifactId = bomArtifactId.get(),
                        version = bomVersion.get(),
                    ),
                pluginId = pluginId.orNull,
                requireBomImport = requireBomImport.get(),
            )
        val coordinate = "${groupId.get()}:${artifactId.get()}:${version.get()}"
        if (findings.isNotEmpty()) {
            throw GradleException(
                "published POM guard failed for $coordinate:\n" +
                    findings.joinToString("\n") { "  - [${it.rule}] ${it.detail}" } +
                    "\nFix the publication (import ${bomGroupId.get()}:${bomArtifactId.get()}:${bomVersion.get()} " +
                    "in dependencyManagement, align the coordinates, or publish the marker). See CNV-20 / GBL-018.",
            )
        }
        logger.lifecycle(
            "PUBLISHED POM OK: $coordinate (bom ${bomGroupId.get()}:${bomArtifactId.get()}:${bomVersion.get()}" +
                (pluginId.orNull?.let { ", marker $it" } ?: "") + ")",
        )
    }

    private fun publicationOf(file: java.io.File): String = file.parentFile?.name ?: file.name
}
