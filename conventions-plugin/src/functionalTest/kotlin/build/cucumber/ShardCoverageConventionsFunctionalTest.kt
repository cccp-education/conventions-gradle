package build.cucumber

import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * GBL-018 / CNV-20 US-5 — the shard-coverage guard through a real build: the
 * features directory and the runner sources are data of the fixture, injected
 * through the cucumber convention DSL.
 */
class ShardCoverageConventionsFunctionalTest {

    @TempDir
    lateinit var testProjectDir: File

    private val featuresDir: File get() = testProjectDir.resolve("src/test/features")
    private val runnersDir: File get() = testProjectDir.resolve("src/test/scenarios")

    private fun writeBuild(enabled: Boolean = true) {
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
                shardCoverageEnabled = $enabled
                shardRunnersDir = "src/test/scenarios"
            }
            """.trimIndent(),
        )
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
        tags: String? = "not @integration",
    ) {
        runnersDir.mkdirs()
        runnersDir.resolve(name).writeText(
            buildString {
                appendLine("package demo.scenarios")
                appendLine("import org.junit.platform.suite.api.SelectClasspathResource")
                appendLine("import org.junit.platform.suite.api.Suite")
                appendLine("@Suite")
                features.forEach { appendLine("@SelectClasspathResource(\"features/$it\")") }
                if (tags != null) {
                    appendLine("@ConfigurationParameter(key = FILTER_TAGS_PROPERTY_NAME, value = \"$tags\")")
                }
                appendLine("class ${name.removeSuffix(".kt")}")
            },
        )
    }

    private fun runner(vararg arguments: String): GradleRunner =
        GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments(*arguments)
            .withPluginClasspath()

    @Test
    fun `registers the guard when enabled`() {
        writeBuild()
        writeFeature("a.feature")
        writeRunner("CucumberShardARunner.kt", "a.feature")

        val result = runner("tasks", "--all").build()

        assertTrue(result.output.contains("verifyShardCoverage"), result.output)
    }

    @Test
    fun `does not register the guard when disabled`() {
        writeBuild(enabled = false)

        val result = runner("tasks", "--all").build()

        assertTrue(!result.output.contains("verifyShardCoverage"), result.output)
    }

    @Test
    fun `accepts an exhaustive disjoint partition`() {
        writeBuild()
        writeFeature("a.feature")
        writeFeature("b.feature")
        writeRunner("CucumberShardARunner.kt", "a.feature")
        writeRunner("CucumberShardBRunner.kt", "b.feature")

        val result = runner("verifyShardCoverage").build()

        assertTrue(result.output.contains("SHARD COVERAGE OK"), result.output)
    }

    @Test
    fun `fails when a feature belongs to no shard`() {
        writeBuild()
        writeFeature("a.feature")
        writeFeature("b.feature")
        writeRunner("CucumberShardARunner.kt", "a.feature")

        val result = runner("verifyShardCoverage").buildAndFail()

        assertTrue(result.output.contains("unassigned-feature"), result.output)
        assertTrue(result.output.contains("b.feature"), result.output)
    }

    @Test
    fun `fails when a feature belongs to two shards`() {
        writeBuild()
        writeFeature("a.feature")
        writeRunner("CucumberShardARunner.kt", "a.feature")
        writeRunner("CucumberShardBRunner.kt", "a.feature")

        val result = runner("verifyShardCoverage").buildAndFail()

        assertTrue(result.output.contains("duplicate-feature"), result.output)
    }

    @Test
    fun `fails when a shard drops the integration exclusion`() {
        writeBuild()
        writeFeature("a.feature")
        writeRunner("CucumberShardARunner.kt", "a.feature", tags = "not @wip")

        val result = runner("verifyShardCoverage").buildAndFail()

        assertTrue(result.output.contains("missing-exclusion"), result.output)
    }

    @Test
    fun `is wired to check`() {
        writeBuild()
        writeFeature("a.feature")
        writeRunner("CucumberShardARunner.kt", "a.feature")

        val result = runner("check", "--dry-run").build()

        assertTrue(result.output.contains(":verifyShardCoverage"), result.output)
    }
}
