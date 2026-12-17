package build.workspace

import build.sources.SourceManifest
import java.io.File
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * GBL-020 D20.2 — the **local loop gate**: writes a throw-away fixture (a fake
 * authority plus two tiny sources, one depending on the other) and renders the
 * umbrella into it, so `workspaceVerify` can compile and guard it in seconds
 * without any publication, any real borough, or the CI.
 *
 * Deterministic and self-contained: the fixture never reads the workspace.
 */
@DisableCachingByDefault(because = "Writes a small throw-away fixture; regenerating is cheaper than hashing it.")
abstract class PrepareWorkspaceVerifyTask : DefaultTask() {

    @get:OutputDirectory
    abstract val fixtureDirectory: DirectoryProperty

    @TaskAction
    fun prepare() {
        val root = fixtureDirectory.get().asFile
        root.deleteRecursively()
        root.mkdirs()

        build(root, "workspace-bom", "plugins { `java-platform` }\ngroup = \"education.cccp\"\n")
        build(
            root,
            "dep-gradle/dep-plugin",
            "plugins { `java-library` }\ngroup = \"education.cccp\"\n",
        )
        build(
            root,
            "consumer-gradle/consumer-plugin",
            "plugins { `java-library` }\ngroup = \"education.cccp\"\n" +
                "dependencies { implementation(\"education.cccp:dep-plugin:0.0.1\") }\n",
        )

        val manifest =
            SourceManifest.parse(
                """
                version: 1
                artifacts:
                  dep-plugin:
                    group: education.cccp
                    name: dep-plugin
                    layer: N1
                    repo: https://github.com/cccp-education/dep-gradle
                    subdir: dep-plugin
                    mode: auto
                  consumer-plugin:
                    group: education.cccp
                    name: consumer-plugin
                    layer: N2
                    repo: https://github.com/cccp-education/consumer-gradle
                    subdir: consumer-plugin
                    mode: auto
                """.trimIndent() + "\n",
            )
        val versions = mapOf("dep-plugin" to "0.0.1", "consumer-plugin" to "0.0.1", "workspace-bom" to "0.0.1")
        val catalogue = File(root, "catalogue.toml")
        catalogue.writeText("[versions]\n")

        val plan = WorkspaceComposite.plan(manifest, root, versions)
        if (plan.errors.isNotEmpty()) {
            throw IllegalStateException("fixture plan is invalid: ${plan.errors}")
        }
        File(root, "settings.gradle.kts").writeText(WorkspaceComposite.renderSettings(plan, catalogue))
        File(root, "build.gradle.kts").writeText(WorkspaceComposite.renderBuild(plan))
        File(root, "workspace-init.gradle.kts").writeText(WorkspaceComposite.renderInit())
        File(root, "gradle.properties").writeText(WorkspaceComposite.renderGradleProperties())
        logger.lifecycle("WORKSPACE VERIFY FIXTURE OK: ${plan.includes.size} build(s) -> ${root.path}")
    }

    private fun build(root: File, relative: String, buildScript: String) {
        val directory = File(root, relative)
        directory.mkdirs()
        File(directory, "settings.gradle.kts").writeText("rootProject.name = \"${directory.name}\"\n")
        File(directory, "build.gradle.kts").writeText(buildScript)
    }
}
