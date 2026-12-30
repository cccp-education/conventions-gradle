package build.workspace

import build.sources.SourceManifest
import java.io.File
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * EPIC pins BOM (S-110) — refreshes dependency locks across every source build
 * declared by `sources.yml`.
 *
 * For each target of [WorkspaceLockRefresh.plan] it runs
 * `<wrapper> dependencies --write-locks --no-daemon --console=plain` in the
 * build directory. It is a **workspace** task: never wired to `check`, never a
 * publication. A build without a Gradle wrapper fails explicitly (a silent skip
 * would leave stale locks behind).
 *
 * Configuration-cache safe: only declared task properties are read; the
 * subprocesses run at execution time (same process pattern as
 * [GitRepositoryMaterializer]).
 */
@DisableCachingByDefault(because = "Runs a nested Gradle build per source and mutates lockfiles; always evaluated.")
abstract class WorkspaceRefreshLocksTask : DefaultTask() {

    /** `sources.yml` — provenance manifest of the workspace sources. */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val manifest: RegularFileProperty

    /** Workspace root that contains the source repositories (`..` by default). */
    @get:Internal
    abstract val workspaceRoot: DirectoryProperty

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun refresh() {
        val manifestFile = manifest.get().asFile
        if (!manifestFile.isFile) {
            throw GradleException(
                "workspaceRefreshLocks — the provenance manifest is missing: ${manifestFile.path}",
            )
        }
        val plan = WorkspaceLockRefresh.plan(SourceManifest.parse(manifestFile.readText()))
        if (plan.errors.isNotEmpty()) {
            throw GradleException(
                "workspaceRefreshLocks is invalid (${plan.errors.size} finding(s)):\n" +
                    plan.errors.joinToString("\n") { "  - $it" },
            )
        }
        val root = workspaceRoot.get().asFile
        var refreshed = 0
        plan.builds.forEach { build ->
            val directory = File(root, build.path)
            if (!directory.isDirectory) {
                throw GradleException(
                    "workspaceRefreshLocks — build '${build.path}' has no checkout at ${directory.path}",
                )
            }
            val wrapper =
                listOf(WorkspaceLockRefresh.DEFAULT_GRADLEW, WorkspaceLockRefresh.WINDOWS_GRADLEW)
                    .map { File(directory, it) }
                    .firstOrNull { it.isFile }
                    ?: throw GradleException(
                        "workspaceRefreshLocks — build '${build.path}' has no Gradle wrapper " +
                            "(${WorkspaceLockRefresh.DEFAULT_GRADLEW}/${WorkspaceLockRefresh.WINDOWS_GRADLEW}): " +
                            "cannot refresh its dependency locks",
                    )
            val command = WorkspaceLockRefresh.command(wrapper.absolutePath)
            logger.lifecycle(
                "workspaceRefreshLocks: ${build.path} -> ${WorkspaceLockRefresh.LOCK_ARGUMENTS.joinToString(" ")}",
            )
            run(command, directory, build.path)
            refreshed++
        }
        logger.lifecycle(
            "WORKSPACE REFRESH LOCKS OK: $refreshed build(s) refreshed (${plan.builds.size} target(s))",
        )
    }

    private fun run(
        command: List<String>,
        directory: File,
        label: String,
    ) {
        val builder = ProcessBuilder(command)
        builder.directory(directory)
        builder.redirectErrorStream(true)
        val process =
            try {
                builder.start()
            } catch (exception: Exception) {
                throw GradleException(
                    "workspaceRefreshLocks — cannot execute '${command.joinToString(" ")}' in $label: " +
                        "${exception.message}",
                    exception,
                )
            }
        val output = process.inputStream.bufferedReader().use { it.readText() }
        val exit = process.waitFor()
        if (exit != 0) {
            val detail = output.trim().lineSequence().toList().takeLast(20).joinToString("\n")
            throw GradleException(
                "workspaceRefreshLocks — '$label' failed " +
                    "('${command.joinToString(" ")}' exited with $exit)" +
                    if (detail.isNotEmpty()) ":\n$detail" else "",
            )
        }
    }
}
