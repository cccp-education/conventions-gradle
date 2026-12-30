package build.hygiene

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * CNV-HYG-1 — fails when a workflow or composite action uses an unpinned
 * GitHub Action reference.
 *
 * The scan is static and delegated to the pure [ActionsPinningScanner]. The
 * task is registered and wired to `check` by [HygieneConventionsPlugin] when
 * the convention is applied and enabled.
 */
@DisableCachingByDefault(because = "Static scan of workflow files; cheap and source-sensitive.")
abstract class VerifyActionsPinnedTask : DefaultTask() {

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    /** Root used to render a file as a project-relative path in findings. */
    @get:Internal
    abstract val rootDirectory: DirectoryProperty

    @TaskAction
    fun verify() {
        val root = rootDirectory.get().asFile
        val files =
            sources.files
                .filter { it.isFile }
                .sortedBy { it.path }
                .map { file ->
                    val relative = file.relativeToOrNull(root)?.invariantSeparatorsPath ?: file.path
                    ActionsPinnedFile(path = relative, content = file.readText())
                }
        val report = ActionsPinningScanner.scan(files)

        if (report.violations.isNotEmpty()) {
            val detail = report.violations.joinToString("\n") { "  " + it.render() }
            throw GradleException(
                "GitHub Actions are not SHA-pinned (CNV-HYG-1, ${report.violations.size} finding(s)):\n" +
                    "$detail\n" +
                    "Pin every external uses: reference to a full 40-hex commit SHA " +
                    "(for example `uses: actions/checkout@<40-hex> # vX.Y.Z`). " +
                    "Local references (`./...`) and `docker://` references are allowed as-is.",
            )
        }

        report.warnings.forEach { warning ->
            logger.lifecycle("ACTIONS PIN WARNING: ${warning.render()}")
        }
        logger.lifecycle(
            "ACTIONS PIN OK: ${report.scannedFiles} file(s), ${report.scannedUses} uses scanned, " +
                "${report.warnings.size} warning(s)",
        )
    }
}
