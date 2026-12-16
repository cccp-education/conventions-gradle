package build.sources

import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * GBL-017 US-1 — the provenance convention: `verifySourceManifest` (structural +
 * bidirectional catalogue coverage) and `verifySourceRefsPinned` (SHA or tag,
 * never a branch), wired to `check`.
 *
 * Applied by the workspace authority (`workspace-bom`), which owns the data
 * (`sources.yml`, `sources.lock.yml`); the logic lives here, in N0, so it is
 * versioned, published and tested once instead of being copied (GBL-018).
 */
open class SourcesConventionsPlugin : Plugin<Project> {

    override fun apply(project: Project) {
        // `check` is the wiring point; `base` provides it (idempotent).
        project.pluginManager.apply("base")

        val extension =
            project.extensions.create("sourcesConventions", SourcesConventionsExtension::class.java)

        project.afterEvaluate {
            val manifest = project.layout.projectDirectory.file(extension.manifest)
            val catalogue = project.layout.projectDirectory.file(extension.catalogue)
            val lock = project.layout.projectDirectory.file(extension.lock)

            val verifyManifest =
                project.tasks.register(VERIFY_MANIFEST_TASK, VerifySourceManifestTask::class.java) { task ->
                    task.group = VERIFICATION_GROUP
                    task.description =
                        "GBL-017 — sources.yml is a valid provenance manifest and matches the version catalogue"
                    task.manifest.set(manifest)
                    task.catalogue.set(catalogue)
                }

            val verifyPinned =
                project.tasks.register(VERIFY_PINNED_TASK, VerifySourceRefsPinnedTask::class.java) { task ->
                    task.group = VERIFICATION_GROUP
                    task.description =
                        "GBL-017 — sources.lock.yml refs are pinned (SHA or tag), never a branch"
                    task.lock.set(lock)
                    task.manifest.set(manifest)
                }

            project.tasks.matching { it.name == "check" }.configureEach { checkTask ->
                checkTask.dependsOn(verifyManifest, verifyPinned)
            }
        }
    }

    private companion object {
        const val VERIFY_MANIFEST_TASK = "verifySourceManifest"
        const val VERIFY_PINNED_TASK = "verifySourceRefsPinned"
        const val VERIFICATION_GROUP = "verification"
    }
}
