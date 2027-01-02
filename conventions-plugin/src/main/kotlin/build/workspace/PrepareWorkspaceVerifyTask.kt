package build.workspace

import java.io.File
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * GBL-020 D20.2 — the **local loop gate**: writes the throw-away fixture (see
 * [WorkspaceVerifyFixture]) and renders the umbrella into it, so `workspaceVerify`
 * can compile and guard it in seconds without any publication, any real component,
 * or the CI.
 */
@DisableCachingByDefault(because = "Writes a small throw-away fixture; regenerating is cheaper than hashing it.")
abstract class PrepareWorkspaceVerifyTask : DefaultTask() {

    @get:OutputDirectory
    abstract val fixtureDirectory: DirectoryProperty

    @TaskAction
    fun prepare() {
        val root = fixtureDirectory.get().asFile
        val plan = WorkspaceVerifyFixture.write(root)
        if (plan.errors.isNotEmpty()) {
            throw IllegalStateException("fixture plan is invalid: ${plan.errors}")
        }
        val catalogue = File(root, "catalogue.toml")
        File(root, "settings.gradle.kts").writeText(WorkspaceComposite.renderSettings(plan, catalogue))
        File(root, "build.gradle.kts").writeText(WorkspaceComposite.renderBuild(plan))
        File(root, "workspace-init.gradle.kts").writeText(WorkspaceComposite.renderInit())
        File(root, "gradle.properties").writeText(WorkspaceComposite.renderGradleProperties())
        logger.lifecycle("WORKSPACE VERIFY FIXTURE OK: ${plan.includes.size} build(s) -> ${root.path}")
    }
}
