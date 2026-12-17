package build.workspace

import build.sources.SourceLock
import build.sources.SourceManifest
import java.io.File
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * GBL-017 US-2b — computes the affected sources (lock vs `.git` HEAD) and writes
 * `build/workspace/affected.json`, the input of `workspaceComposite`.
 *
 * Not cacheable: the git HEADs are not declared inputs (reading every `.git` as a
 * task input would hash the whole repositories), and the task is cheap.
 */
@DisableCachingByDefault(because = "Reads every source's .git HEAD, which is not a declared input; cheap file reads.")
abstract class GenerateWorkspaceAffectedTask : DefaultTask() {

    /** `sources.yml` — provenance only (D2). */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val manifest: RegularFileProperty

    /** `sources.lock.yml` — the base of the diff (D3). */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val lock: RegularFileProperty

    /** Parent of the authority build; source paths are derived from it. */
    @get:Internal
    abstract val workspaceRoot: DirectoryProperty

    /** `-Pworkspace.affected=a,b` — explicit selection (US-2b seam, US-3 closure). */
    @get:Input
    abstract val explicitAffected: ListProperty<String>

    @get:OutputFile
    abstract val affectedFile: RegularFileProperty

    @TaskAction
    fun compute() {
        val manifestFile = manifest.get().asFile
        if (!manifestFile.isFile) {
            throw GradleException("workspaceAffected — the provenance manifest is missing: ${manifestFile.path}")
        }
        val lockFile = lock.get().asFile
        val lockText = if (lockFile.isFile) lockFile.readText() else "version: 1\nartifacts: {}\n"
        val result =
            WorkspaceAffected.compute(
                SourceManifest.parse(manifestFile.readText()),
                SourceLock.parse(lockText),
                workspaceRoot.get().asFile,
                explicitAffected.get().toSet(),
            )
        if (result.errors.isNotEmpty()) {
            throw GradleException(
                "workspaceAffected is invalid (${result.errors.size} finding(s)):\n" +
                    result.errors.joinToString("\n") { "  - $it" },
            )
        }
        result.warnings.forEach { logger.warn("workspaceAffected: $it") }

        val target = affectedFile.get().asFile
        target.parentFile?.mkdirs()
        target.writeText(result.toJson())
        logger.lifecycle(
            "WORKSPACE AFFECTED OK: ${result.affected.size}/${result.entries.size} source(s) " +
                "(${result.affected.joinToString()}) -> ${target.path}",
        )
    }
}
