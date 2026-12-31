package build.cucumber

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * GBL-018 / CNV-20.7 — runner/task/CI wiring invariants.
 */
class CucumberShardWiringTest {

    @Test
    fun `accepts runners registered as tasks and wired in CI`() {
        val build =
            """
            val specs = listOf(
                CucumberTaskSpec(name = "cucumberTestShardA", runnerClass = "demo.CucumberShardARunner"),
                CucumberTaskSpec(name = "cucumberTestShardB", runnerClass = "demo.CucumberShardBRunner"),
            )
            """.trimIndent()
        val workflow =
            """
            run: ./gradlew cucumberTestShardA cucumberTestShardB
            run: ./gradlew test
            """.trimIndent()

        val findings =
            CucumberShardWiring.audit(
                runnerClassNames = listOf("CucumberShardARunner", "CucumberShardBRunner"),
                buildScript = build,
                ciWorkflow = workflow,
                ciContract = null,
                taskPrefix = "cucumberTestShard",
                unitWorkflowCommand = "./gradlew test",
                unitContractCommand = null,
                minTasks = 2,
            )

        assertTrue(findings.isEmpty(), findings.toString())
    }

    @Test
    fun `reports a runner missing from the build script and a task missing from CI`() {
        val build = """CucumberTaskSpec(name = "cucumberTestShardA", runnerClass = "demo.CucumberShardARunner")"""
        val workflow = "run: ./gradlew cucumberTestShardB"

        val findings =
            CucumberShardWiring.audit(
                runnerClassNames = listOf("CucumberShardARunner", "CucumberShardBRunner"),
                buildScript = build,
                ciWorkflow = workflow,
                ciContract = null,
                taskPrefix = "cucumberTestShard",
                unitWorkflowCommand = "./gradlew test",
                unitContractCommand = null,
                minTasks = 2,
            )

        assertTrue(findings.any { it.rule == CucumberShardWiring.RULE_RUNNER_NOT_REGISTERED })
        assertTrue(findings.any { it.rule == CucumberShardWiring.RULE_SHARD_TASK_NOT_WIRED })
        assertTrue(findings.any { it.rule == CucumberShardWiring.RULE_SHARD_TASK_MISSING })
        assertTrue(findings.any { it.rule == CucumberShardWiring.RULE_UNIT_COMMAND_MISSING })
    }
}
