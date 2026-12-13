package build

import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertTrue

/**
 * CNV-18 / S-057 — the `gradle-plugin` convention declares the Gradle Plugin
 * Portal compatibility for every plugin, and the guard fails when a published
 * declaration has none.
 *
 * The test project applies the compatibility plugin directly (Plugin Publish
 * normally auto-applies it): the plugin is on the plugin-under-test classpath,
 * so no Portal account nor network is required.
 */
class PluginCompatibilityFunctionalTest {

    private companion object {
        const val TASK_NAME = "verifyPluginCompatibility"
    }

    @TempDir
    lateinit var testProjectDir: File

    private val buildFile: File get() = testProjectDir.resolve("build.gradle.kts")
    private val settingsFile: File get() = testProjectDir.resolve("settings.gradle.kts")

    private fun writeProject(applyCompatibility: Boolean, extensionBody: String = "") {
        settingsFile.writeText("rootProject.name = \"compatibility-test\"")
        val compatibility = if (applyCompatibility) {
            "apply(plugin = \"org.gradle.plugin-compatibility\")"
        } else {
            ""
        }
        buildFile.writeText(
            """
            import build.GradlePluginConventionsExtension

            plugins {
                id("education.cccp.build.gradle-plugin")
            }

            $compatibility

            gradlePluginConventions {
                $extensionBody
            }

            gradlePlugin {
                plugins {
                    create("demo") {
                        id = "cccp.test.demo"
                        displayName = "Demo plugin"
                        description = "Demo plugin used by the compatibility test"
                        implementationClass = "cccp.test.DemoPlugin"
                    }
                }
            }

            tasks.register("probeCompatibility") {
                doLast {
                    val ext = project.extensions.getByName("gradlePluginConventions") as GradlePluginConventionsExtension
                    println("PROBE_CONFIGURATION_CACHE=" + ext.configurationCache)
                    println("PROBE_ISOLATED_PROJECTS=" + ext.isolatedProjects)
                }
            }
            """.trimIndent(),
        )
    }

    private fun run(vararg arguments: String) =
        GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments(*arguments)
            .withPluginClasspath()
            .build()

    @Test
    fun `the guard passes when the convention declared compatibility`() {
        writeProject(applyCompatibility = true)

        val result = run(TASK_NAME)

        assertTrue(
            result.output.contains("PLUGIN COMPATIBILITY OK"),
            "Expected the compatibility guard to pass\n${result.output}",
        )
        assertTrue(result.task(":${TASK_NAME}") != null)
    }

    @Test
    fun `the guard is not registered without Portal publishing`() {
        writeProject(applyCompatibility = false)

        val result = run("tasks", "--all")

        assertTrue(
            !result.output.contains(TASK_NAME),
            "Expected no compatibility guard without Portal publishing\n${result.output}",
        )
    }

    @Test
    fun `compatibility defaults are activated and can be opted out`() {
        writeProject(applyCompatibility = true)

        val defaults = run("probeCompatibility")
        assertTrue(defaults.output.contains("PROBE_CONFIGURATION_CACHE=true"))
        assertTrue(defaults.output.contains("PROBE_ISOLATED_PROJECTS=true"))

        writeProject(
            applyCompatibility = true,
            extensionBody = "configurationCache = false\nisolatedProjects = false",
        )
        val optedOut = run("probeCompatibility")
        assertTrue(optedOut.output.contains("PROBE_CONFIGURATION_CACHE=false"))
        assertTrue(optedOut.output.contains("PROBE_ISOLATED_PROJECTS=false"))
    }
}
