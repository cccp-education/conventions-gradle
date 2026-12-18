package build

import io.cucumber.java8.En
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import java.io.File

/**
 * CNV-20 US-5 — the Cucumber shard partition guard seen from the outside: the
 * feature directory and the shard runners are a real fixture, the partition is
 * audited by the convention task.
 */
class CucumberShardCoverageSteps : En {
    private lateinit var testProjectDir: File
    private lateinit var buildResult: BuildResult

    private val featuresDir: File get() = testProjectDir.resolve("src/test/features")
    private val runnersDir: File get() = testProjectDir.resolve("src/test/scenarios")

    init {
        Given("a project with Cucumber shards") {
            testProjectDir = createTempDir("cucumber-shard-coverage-")
            testProjectDir.resolve("settings.gradle.kts").writeText("rootProject.name = \"shard-fixture\"")
            testProjectDir.resolve("build.gradle.kts").writeText(
                """
                plugins {
                    id("education.cccp.build.cucumber")
                }

                cucumberConventions {
                    featuresDir = "src/test/features"
                    scenariosDir = "src/test/scenarios"
                    registerBaseTask = false
                    shardCoverageEnabled = true
                    shardRunnersDir = "src/test/scenarios"
                }
                """.trimIndent(),
            )
            writeFeature("a.feature")
            writeFeature("b.feature")
            writeRunner("CucumberShardARunner.kt", "a.feature", tags = "not @integration")
            writeRunner("CucumberShardBRunner.kt", "b.feature", tags = "not @integration")
        }

        And("the feature {string} belongs to no shard") { feature: String ->
            runnersDir.listFiles { file -> file.name.startsWith("CucumberShard") }
                .orEmpty()
                .filter { it.readText().contains(feature) }
                .forEach { it.writeText(it.readText().replace("@SelectClasspathResource(\"features/$feature\")", "")) }
            if (!featuresDir.resolve(feature).exists()) writeFeature(feature)
        }

        And("the feature {string} belongs to two shards") { feature: String ->
            writeRunner("CucumberShardCRunner.kt", feature, tags = "not @integration")
        }

        And("the shard {string} drops the integration exclusion") { runner: String ->
            val file = runnersDir.resolve(runner)
            file.writeText(file.readText().replace("not @integration", "not @wip"))
        }

        When("I run the shard coverage guard") {
            buildResult = runner().build()
        }

        When("I run the shard coverage guard expecting failure") {
            buildResult = runner().buildAndFail()
        }

        Then("the shard coverage guard succeeds") {
            assert(buildResult.output.contains("SHARD COVERAGE OK")) {
                "Expected the shard coverage guard to succeed\n${buildResult.output}"
            }
        }

        Then("the shard coverage guard fails naming {string}") { rule: String ->
            assert(buildResult.output.contains(rule)) {
                "Expected the failure to name $rule\n${buildResult.output}"
            }
        }
    }

    private fun writeFeature(name: String) {
        featuresDir.mkdirs()
        featuresDir.resolve(name).writeText(
            """
            Feature: $name
              Scenario: a scenario
                Given nothing
            """.trimIndent(),
        )
    }

    private fun writeRunner(
        name: String,
        vararg features: String,
        tags: String,
    ) {
        runnersDir.mkdirs()
        runnersDir.resolve(name).writeText(
            buildString {
                appendLine("package demo.scenarios")
                appendLine("import org.junit.platform.suite.api.SelectClasspathResource")
                appendLine("import org.junit.platform.suite.api.Suite")
                appendLine("@Suite")
                features.forEach { appendLine("@SelectClasspathResource(\"features/$it\")") }
                appendLine("@ConfigurationParameter(key = FILTER_TAGS_PROPERTY_NAME, value = \"$tags\")")
                appendLine("class ${name.removeSuffix(".kt")}")
            },
        )
    }

    private fun runner(): GradleRunner =
        GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments("verifyShardCoverage")
            .withPluginClasspath()

    private fun createTempDir(prefix: String): File {
        val dir = File.createTempFile(prefix, "")
        dir.delete()
        dir.mkdir()
        dir.deleteOnExit()
        return dir
    }
}
