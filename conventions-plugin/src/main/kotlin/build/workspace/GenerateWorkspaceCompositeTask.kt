package build.workspace

import java.io.File
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * GBL-017 US-2 — generates the composite umbrella from the provenance manifest.
 *
 * A **producer** (group `workspace`), not a guard: deliberately outside `check`
 * (contract §15.2 — `check` depends only on `workspaceGuards`). It writes three
 * files into `build/workspace-composite/`, never touches a remote repository and
 * never runs the umbrella (US-2b).
 *
 * Always regenerated (`upToDateWhen { false }` is set at registration): the
 * umbrella is a product, never a source (§15.1), so staleness cannot exist.
 *
 * Configuration-cache safe: only this task's own properties are read.
 */
@DisableCachingByDefault(
    because = "Always regenerated (GBL-017 §15.1): three file writes are cheaper than proving staleness.",
)
abstract class GenerateWorkspaceCompositeTask : DefaultTask() {

    /** `sources.yml` — provenance only, never a version (D2). */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val manifest: RegularFileProperty

    /** The channel-projected catalogue re-pointed as `ws` in the generated settings (D9). */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val catalogue: RegularFileProperty

    /** Parent of the authority build — include paths are derived from it, never stored. */
    @get:Internal
    abstract val workspaceRoot: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val root = workspaceRoot.get().asFile
        val manifestFile = manifest.get().asFile
        val catalogueFile = catalogue.get().asFile

        if (!manifestFile.isFile) {
            throw GradleException("workspaceComposite — the provenance manifest is missing: ${manifestFile.path}")
        }
        if (!catalogueFile.isFile) {
            throw GradleException("workspaceComposite — the version catalogue is missing: ${catalogueFile.path}")
        }

        val plan = WorkspaceComposite.plan(build.sources.SourceManifest.parse(manifestFile.readText()), root)
        if (plan.errors.isNotEmpty()) {
            throw GradleException(
                "workspaceComposite cannot generate the umbrella (${plan.errors.size} finding(s)):\n" +
                    plan.errors.joinToString("\n") { "  - $it" } +
                    "\nThe umbrella is a product, never a source (GBL-017 §15.1).",
            )
        }
        plan.warnings.forEach { logger.warn("workspaceComposite: $it") }

        val output = outputDirectory.get().asFile
        output.mkdirs()
        write(File(output, "settings.gradle.kts"), WorkspaceComposite.renderSettings(plan, catalogueFile))
        write(File(output, "build.gradle.kts"), WorkspaceComposite.renderBuild(plan))
        write(File(output, "workspace-init.gradle.kts"), WorkspaceComposite.renderInit())

        logger.lifecycle(
            "WORKSPACE COMPOSITE OK: ${plan.includes.size} included build(s) " +
                "(${plan.plugins.size} plugin(s)) -> ${output.path}",
        )
    }

    private fun write(file: File, content: String) {
        // Deterministic byte content: LF and a single trailing newline.
        file.writeText(content.trimEnd('\n') + "\n")
    }
}
