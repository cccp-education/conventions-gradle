package build.workspace

import java.io.File
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * GBL-017 US-2/US-2b — `workspaceComposite` and its guards through a real build:
 * the plugin id resolves, the files are generated from the manifest shape, the
 * resolution guard passes when the source substitutes the coordinate, and the
 * tasks are configuration-cache reusable.
 */
class WorkspaceCompositeFunctionalTest {

    @TempDir
    lateinit var root: File

    private val authority: File get() = root.resolve("workspace-bom")
    private val plugin: File get() = root.resolve("codex-gradle/codex-plugin")

    private fun build(relative: String) {
        val directory = root.resolve(relative)
        directory.mkdirs()
        File(directory, "settings.gradle.kts").writeText("rootProject.name = \"${directory.name}\"\n")
    }

    private fun writeProject(group: String = "education.cccp") {
        build("workspace-bom")
        build("codex-gradle/codex-plugin")
        File(plugin, "build.gradle.kts").writeText(
            """
            plugins { java }
            group = "$group"
            """.trimIndent(),
        )
        File(authority, "build.gradle.kts").writeText(
            """
            plugins {
                id("education.cccp.build.sources")
            }
            """.trimIndent(),
        )
        File(authority, "sources.yml").writeText(
            """
            version: 1
            artifacts:
              codex-plugin:
                group: education.cccp
                name: codex-plugin
                layer: N2
                repo: https://github.com/cccp-education/codex-gradle
                subdir: codex-plugin
                mode: auto
            """.trimIndent() + "\n",
        )
        File(authority, "sources.lock.yml").writeText("version: 1\nartifacts: {}\n")
        File(authority, "gradle/central").mkdirs()
        File(authority, "gradle/libs.versions.toml").writeText("[versions]\ncodex-plugin = \"0.0.12\"\n")
        File(authority, "gradle/central/libs.versions.toml").writeText("[versions]\ncodex-plugin = \"0.0.12\"\n")
    }

    private fun runner(vararg arguments: String): GradleRunner =
        GradleRunner.create()
            .withProjectDir(authority)
            .withArguments(*arguments)
            .withPluginClasspath()

    @Test
    fun `generates settings build init and properties from the manifest`() {
        writeProject()

        val result = runner("workspaceComposite").build()

        assertTrue(result.output.contains("WORKSPACE COMPOSITE OK"), result.output)
        assertTrue(result.output.contains("WORKSPACE AFFECTED OK"), result.output)
        val output = authority.resolve("build/workspace-composite")
        val settings = File(output, "settings.gradle.kts").readText()
        assertTrue(settings.contains("excludeGroup(\"education.cccp\")"), settings)
        assertTrue(settings.contains("from(files(\"${authority.resolve("gradle/central/libs.versions.toml").absolutePath}\"))"), settings)
        assertTrue(settings.contains("includeBuild(\"${authority.absolutePath}\")"), settings)
        assertTrue(settings.contains("includeBuild(\"${plugin.absolutePath}\")"), settings)
        val buildScript = File(output, "build.gradle.kts").readText()
        assertTrue(buildScript.contains("internalProbe(\"education.cccp:codex-plugin:0.0.12\")"), buildScript)
        assertTrue(buildScript.contains("verifyNoRemoteInternalResolution"), buildScript)
        assertTrue(File(output, "workspace-init.gradle.kts").readText().contains("workspace.mode"))
        assertTrue(File(output, "gradle.properties").readText().contains("org.gradle.jvmargs="))
        assertTrue(authority.resolve("build/workspace/affected.json").readText().contains("\"codex-plugin\""))
    }

    @Test
    fun `the resolution guard passes when the source substitutes the coordinate`() {
        writeProject()
        runner("workspaceComposite").build()

        // The umbrella configures the included authority build. The fixture must not
        // need the plugin under test there (a plain GradleRunner has no injected
        // plugin classpath): a java-platform exposes the same component, offline.
        File(authority, "build.gradle.kts").writeText("plugins { `java-platform` }\ngroup = \"education.cccp\"\n")

        val guarded =
            GradleRunner.create()
                .withProjectDir(authority.resolve("build/workspace-composite"))
                .withArguments("workspaceGuards")
                .build()

        assertTrue(guarded.output.contains("Task :verifyNoRemoteInternalResolution"), guarded.output)
    }

    @Test
    fun `the guards compile and pass with an internal edge (consumer → dependency)`() {
        writeProject()
        val dep = root.resolve("dep-gradle/dep-plugin")
        dep.mkdirs()
        File(dep, "settings.gradle.kts").writeText("rootProject.name = \"dep-plugin\"\n")
        File(dep, "build.gradle.kts").writeText("plugins { `java-library` }\ngroup = \"education.cccp\"\n")
        File(plugin, "build.gradle.kts").writeText(
            "plugins { `java-library` }\ngroup = \"education.cccp\"\n" +
                "dependencies { implementation(\"education.cccp:dep-plugin:0.0.12\") }\n",
        )
        File(authority, "sources.yml").writeText(
            File(authority, "sources.yml").readText() +
                "  dep-plugin:\n" +
                "    group: education.cccp\n" +
                "    name: dep-plugin\n" +
                "    layer: N1\n" +
                "    repo: https://github.com/cccp-education/dep-gradle\n" +
                "    subdir: dep-plugin\n" +
                "    mode: auto\n",
        )
        File(authority, "gradle/central/libs.versions.toml").writeText(
            "[versions]\ncodex-plugin = \"0.0.12\"\ndep-plugin = \"0.0.12\"\n",
        )

        runner("workspaceComposite").build()
        // The umbrella configures the included authority: it must not need the plugin
        // under test (a plain GradleRunner has no injected plugin classpath).
        File(authority, "build.gradle.kts").writeText("plugins { `java-platform` }\ngroup = \"education.cccp\"\n")
        val umbrella = authority.resolve("build/workspace-composite")
        val guarded =
            GradleRunner.create()
                .withProjectDir(umbrella)
                .withArguments("workspaceGuards")
                .build()

        assertTrue(guarded.output.contains("Task :verifyNoRemoteInternalResolution"), guarded.output)
        assertTrue(guarded.output.contains("Task :verifyDagAcyclic"), guarded.output)
    }

    @Test
    fun `is configuration cache reusable`() {
        writeProject()

        runner("workspaceComposite", "--configuration-cache").build()
        val second = runner("workspaceComposite", "--configuration-cache").build()

        assertTrue(second.output.contains("Configuration cache entry reused"), second.output)
    }
}
