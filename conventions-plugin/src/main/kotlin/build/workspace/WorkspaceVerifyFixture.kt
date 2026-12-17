package build.workspace

import build.sources.SourceManifest
import java.io.File

/**
 * GBL-020 D20.2/D20.3 — the throw-away loop fixture, shared by the
 * `prepareWorkspaceVerify` task and the golden test: a fake authority, a
 * dependency and a consumer with a **real internal edge**, small enough to be
 * configured in seconds.
 */
object WorkspaceVerifyFixture {

    val versions: Map<String, String> =
        mapOf("dep-plugin" to "0.0.1", "consumer-plugin" to "0.0.1", "workspace-bom" to "0.0.1")

    fun manifest(): SourceManifest =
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

    /** Writes the sources and returns the plan (edges included). */
    fun write(root: File): WorkspaceComposite.Plan {
        root.deleteRecursively()
        root.mkdirs()
        build(root, "workspace-bom", "plugins { `java-platform` }\ngroup = \"education.cccp\"\n")
        build(root, "dep-gradle/dep-plugin", "plugins { `java-library` }\ngroup = \"education.cccp\"\n")
        build(
            root,
            "consumer-gradle/consumer-plugin",
            "plugins { `java-library` }\ngroup = \"education.cccp\"\n" +
                "dependencies { implementation(\"education.cccp:dep-plugin:0.0.1\") }\n",
        )
        File(root, "catalogue.toml").writeText("[versions]\n")
        val manifest = manifest()
        val graph = WorkspaceGraph.scan(manifest, root)
        return WorkspaceComposite.plan(manifest, root, versions, edges = graph.edges.toList())
    }

    private fun build(root: File, relative: String, buildScript: String) {
        val directory = File(root, relative)
        directory.mkdirs()
        File(directory, "settings.gradle.kts").writeText("rootProject.name = \"${directory.name}\"\n")
        File(directory, "build.gradle.kts").writeText(buildScript)
    }
}
