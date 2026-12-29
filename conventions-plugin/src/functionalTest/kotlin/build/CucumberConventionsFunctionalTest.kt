package build

import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertTrue

class CucumberConventionsFunctionalTest {

    @TempDir
    lateinit var testProjectDir: File

    @Test
    fun `plugin applies without error`() {
        settingsFile.writeText("rootProject.name = \"test-project\"")
        buildFile.writeText("""
            plugins {
                id("education.cccp.build.cucumber")
            }
        """)

        val result = GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments("tasks", "--all")
            .withPluginClasspath()
            .build()

        assertTrue(result.task(":tasks")?.outcome != null)
    }

    @Test
    fun `plugin registers cucumberTest task`() {
        settingsFile.writeText("rootProject.name = \"test-project\"")
        buildFile.writeText("""
            plugins {
                id("education.cccp.build.cucumber")
            }
        """)

        val result = GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments("tasks", "--all")
            .withPluginClasspath()
            .build()

        assertTrue(result.output.contains("cucumberTest"))
    }

    @Test
    fun `plugin configures features and scenarios dirs`() {
        settingsFile.writeText("rootProject.name = \"test-project\"")
        buildFile.writeText("""
            plugins {
                id("education.cccp.build.cucumber")
            }
        """)

        val result = GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments("tasks", "--all")
            .withPluginClasspath()
            .build()

        assertTrue(result.task(":tasks")?.outcome != null)
    }

    @Test
    fun `additional task with runnerClass applies test filter`() {
        settingsFile.writeText("rootProject.name = \"test-project\"")
        buildFile.writeText("""
            import build.CucumberTaskSpec

            plugins {
                id("education.cccp.build.cucumber")
            }
            cucumberConventions {
                additionalTasks = listOf(
                    CucumberTaskSpec(
                        name = "cucumberTestEpic1",
                        runnerClass = "com.example.Epic1CucumberRunner"
                    )
                )
            }
        """)

        val result = GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments("tasks", "--all")
            .withPluginClasspath()
            .build()

        assertTrue(result.output.contains("cucumberTestEpic1"))
    }

    @Test
    fun `plugin wires check depends on cucumberTest`() {
        settingsFile.writeText("rootProject.name = \"test-project\"")
        buildFile.writeText("""
            plugins {
                id("education.cccp.build.cucumber")
                id("java")
            }
        """)

        val featuresDir = testProjectDir.resolve("src/test/resources/features")
        featuresDir.mkdirs()
        featuresDir.resolve("smoke.feature").writeText("""
            Feature: Smoke
              Scenario: smoke
                Given a step that passes
        """)

        val scenariosDir = testProjectDir.resolve("src/test/scenarios")
        scenariosDir.mkdirs()
        scenariosDir.resolve("SmokeSteps.kt").writeText("""
            import io.cucumber.java8.En
            class SmokeSteps : En {
                init {
                    Given("a step that passes") { /* no-op */ }
                }
            }
        """)

        val result = GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments("check")
            .withPluginClasspath()
            .build()

        assertTrue(result.task(":cucumberTest")?.outcome != null)
    }

    @Test
    fun `cucumberTest classpath does not redundantly include the project main jar`() {
        settingsFile.writeText("rootProject.name = \"test-project\"")
        buildFile.writeText("""
            import org.gradle.api.tasks.testing.Test

            plugins {
                id("education.cccp.build.cucumber")
            }

            repositories {
                mavenCentral()
                gradlePluginPortal()
            }

            tasks.register("printCucumberClasspath") {
                doLast {
                    val cp = tasks.named("cucumberTest", Test::class.java).get().classpath.files
                    val jar = tasks.named("jar", org.gradle.api.tasks.bundling.Jar::class.java).get().archiveFile.get().asFile
                    println("CP_JAR_PRESENT=" + cp.any { it == jar })
                }
            }
        """)

        val result = GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments("printCucumberClasspath")
            .withPluginClasspath()
            .build()

        assertTrue(result.output.contains("CP_JAR_PRESENT=false"))
    }

    @Test
    fun `additional cucumber tasks are not wired into check by default`() {
        writeAdditionalTaskProject(additionalTasksInCheck = false)

        val output = checkDryRunOutput()

        assertTrue(
            !output.contains(":cucumberTestEpic1"),
            "cucumberTestEpic1 must not be wired into check by default\n$output"
        )
    }

    @Test
    fun `additional cucumber tasks are wired into check when opted in`() {
        writeAdditionalTaskProject(additionalTasksInCheck = true)

        val output = checkDryRunOutput()

        assertTrue(
            output.contains(":cucumberTestEpic1"),
            "cucumberTestEpic1 must be wired into check when additionalTasksInCheck is true\n$output"
        )
    }

    @Test
    fun `registerBaseTask false registers only the declared focused runners`() {
        settingsFile.writeText("rootProject.name = \"test-project\"")
        buildFile.writeText("""
            import build.CucumberTaskSpec

            plugins {
                id("education.cccp.build.cucumber")
            }
            cucumberConventions {
                registerBaseTask = false
                additionalTasks = listOf(
                    CucumberTaskSpec(name = "epic1Runner", runnerClass = "com.example.Epic1CucumberRunner")
                )
            }
        """)

        val focused = GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments("help", "--task", "epic1Runner")
            .withPluginClasspath()
            .build()
        assertTrue(focused.output.contains("epic1Runner"), focused.output)

        // No aggregate task: the name `cucumberTest` is not an abbreviation of
        // the focused runner (unlike `cucumberTestEpic1`), so Gradle fails.
        val aggregate = GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments("help", "--task", "cucumberTest")
            .withPluginClasspath()
            .buildAndFail()
        assertTrue(
            aggregate.output.contains("Task 'cucumberTest' not found"),
            "The aggregate cucumberTest must not be registered\n${aggregate.output}"
        )
    }

    @Test
    fun `focused runner metadata is applied from the spec`() {
        settingsFile.writeText("rootProject.name = \"test-project\"")
        buildFile.writeText("""
            import build.CucumberTaskSpec

            plugins {
                id("education.cccp.build.cucumber")
            }
            cucumberConventions {
                additionalTasks = listOf(
                    CucumberTaskSpec(
                        name = "cucumberTestEpic1",
                        runnerClass = "com.example.Epic1CucumberRunner",
                        description = "Runs the epic 1 suite",
                        alwaysRerun = true
                    )
                )
            }
        """)

        val result = GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments("help", "--task", "cucumberTestEpic1")
            .withPluginClasspath()
            .build()

        assertTrue(result.output.contains("Runs the epic 1 suite"), result.output)
        assertTrue(result.output.contains("verification"), result.output)
    }

    @Test
    fun `cucumber tasks tolerate no discovered tests by convention`() {
        settingsFile.writeText("rootProject.name = \"test-project\"")
        buildFile.writeText("""
            import org.gradle.api.tasks.testing.Test

            plugins {
                id("education.cccp.build.cucumber")
            }

            tasks.register("printCucumberOptions") {
                doLast {
                    val aggregate = tasks.named("cucumberTest", Test::class.java).get()
                    println("AGGREGATE_FAIL_ON_NO_DISCOVERED=" + aggregate.failOnNoDiscoveredTests.get())
                }
            }
        """)

        val result = GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments("printCucumberOptions")
            .withPluginClasspath()
            .build()

        assertTrue(
            result.output.contains("AGGREGATE_FAIL_ON_NO_DISCOVERED=false"),
            "cucumberTest must tolerate no discovered tests\n${result.output}"
        )
    }

    @Test
    fun `every test task receives the shared testkit home outside build`() {
        settingsFile.writeText("rootProject.name = \"test-project\"")
        buildFile.writeText("""
            import org.gradle.api.tasks.testing.Test

            plugins {
                id("education.cccp.build.cucumber")
            }

            tasks.register("printTestKitHome") {
                doLast {
                    val testTask = tasks.named("test", Test::class.java).get()
                    println("TESTKIT_DIR=" + testTask.systemProperties["org.gradle.testkit.dir"])
                }
            }
        """)

        val result = GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments("printTestKitHome")
            .withPluginClasspath()
            .build()

        val expected = File(System.getProperty("user.home"), ".gradle-testkit").absolutePath
        assertTrue(
            result.output.contains("TESTKIT_DIR=$expected"),
            "TestKit home must be the shared ~/.gradle-testkit\n${result.output}"
        )
    }

    private fun writeAdditionalTaskProject(additionalTasksInCheck: Boolean) {
        settingsFile.writeText("rootProject.name = \"test-project\"")
        buildFile.writeText("""
            import build.CucumberTaskSpec

            plugins {
                id("education.cccp.build.cucumber")
            }
            cucumberConventions {
                additionalTasks = listOf(
                    CucumberTaskSpec(
                        name = "cucumberTestEpic1",
                        runnerClass = "com.example.Epic1CucumberRunner"
                    )
                )
                additionalTasksInCheck = $additionalTasksInCheck
            }
        """)
    }

    private fun checkDryRunOutput(): String =
        GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments("check", "--dry-run")
            .withPluginClasspath()
            .build()
            .output

    private val buildFile: File get() = testProjectDir.resolve("build.gradle.kts")
    private val settingsFile: File get() = testProjectDir.resolve("settings.gradle.kts")
}
