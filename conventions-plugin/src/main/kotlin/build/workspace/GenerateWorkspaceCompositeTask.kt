package build.workspace

import build.catalogue.CatalogueProjection
import build.sources.SourceManifest
import java.io.File
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * GBL-017 US-2/US-2b — generates the composite umbrella from the provenance
 * manifest (and, when present, the affected-sources report).
 *
 * A **producer** (group `workspace`), never a guard and never in `check`. It
 * writes four files into `build/workspace-composite/`, never touches a remote
 * repository and never runs the umbrella.
 *
 * Always regenerated (`upToDateWhen { false }` is set at registration): the
 * umbrella is a product, never a source (§15.1), so staleness cannot exist.
 *
 * CNV-22.3 — profile-aware (D1/D3):
 *  * `local` — source root is [workspaceRoot] (local working trees); missing
 *    `mode: auto` sources are warned and skipped (existing behaviour);
 *  * `ci` — source root is `<sourcesCacheRoot>/checkouts` (materialized by
 *    `workspaceMaterializeSources`, which the plugin wires as a dependency);
 *    resolution is **strict**: a missing checkout for `mode: auto` or
 *    `mode: source` is an error;
 *  * `release` — this task is a source-resolution producer only; it fails with
 *    an actionable message (release consumes published artefacts and its train
 *    does not build a source umbrella).
 *
 * Configuration-cache safe: only this task's own properties are read.
 */
@DisableCachingByDefault(
    because = "Always regenerated (GBL-017 §15.1): four file writes are cheaper than proving staleness.",
)
abstract class GenerateWorkspaceCompositeTask : DefaultTask() {

    /** `sources.yml` — provenance only, never a version (D2). */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val manifest: RegularFileProperty

    /** The channel-projected catalogue: versions and the `ws` source of the umbrella (D9). */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val catalogue: RegularFileProperty

    /** `build/workspace/affected.json` (US-2b) — narrows the subgraph when present. */
    @get:Optional
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val affected: RegularFileProperty

    /** Parent of the authority build (local profile) — include paths are derived from it, never stored. */
    @get:Internal
    abstract val workspaceRoot: DirectoryProperty

    /** CNV-22.3 — resolved workspace profile id (`local|ci|release`). */
    @get:Input
    abstract val workspaceProfile: Property<String>

    /** CNV-22.2/22.3 — cache root; `ci` reads `<sourcesCacheRoot>/checkouts`. */
    @get:Internal
    abstract val sourcesCacheRoot: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val profile = WorkspaceProfile.parse(workspaceProfile.getOrElse(WorkspaceProfile.DEFAULT.id))
        if (!profile.isSource) {
            throw GradleException(
                "workspaceComposite is a source-resolution producer and is not available in " +
                    "workspace.profile=${profile.id} (CNV-22 D1): release consumes published artefacts " +
                    "and its train never builds a source umbrella. Use -Pworkspace.profile=local|ci.",
            )
        }
        val root =
            if (profile.requiresMaterializedSources) {
                File(sourcesCacheRoot.get().asFile, "checkouts")
            } else {
                workspaceRoot.get().asFile
            }
        val manifestFile = manifest.get().asFile
        val catalogueFile = catalogue.get().asFile

        if (!manifestFile.isFile) {
            throw GradleException("workspaceComposite — the provenance manifest is missing: ${manifestFile.path}")
        }
        if (!catalogueFile.isFile) {
            throw GradleException("workspaceComposite — the version catalogue is missing: ${catalogueFile.path}")
        }

        val affectedFile = affected.orNull?.asFile
        val report = if (affectedFile != null && affectedFile.isFile) affectedFile.readText() else null
        val affectedAliases = report?.let { WorkspaceAffected.parseStringArray(it, "closure") }
        val edges = report?.let { WorkspaceAffected.parseEdges(it) } ?: emptyList()
        if (affectedAliases != null) {
            logger.lifecycle(
                "workspaceComposite: narrowed to \${affectedAliases.size} closure source(s) + N0 floor",
            )
        }

        val plan =
            WorkspaceComposite.plan(
                SourceManifest.parse(manifestFile.readText()),
                root,
                CatalogueProjection.versions(catalogueFile.readText()),
                affectedAliases,
                edges,
                strict = profile == WorkspaceProfile.CI,
            )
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
        write(File(output, "gradle.properties"), WorkspaceComposite.renderGradleProperties())

        logger.lifecycle(
            "WORKSPACE COMPOSITE OK: profile=${profile.id}, source root=${root.path}, " +
                "${plan.includes.size} included build(s) (${plan.plugins.size} plugin(s)) -> ${output.path}",
        )
    }

    private fun write(file: File, content: String) {
        // Deterministic byte content: LF and a single trailing newline.
        file.writeText(content.trimEnd('\n') + "\n")
    }
}
