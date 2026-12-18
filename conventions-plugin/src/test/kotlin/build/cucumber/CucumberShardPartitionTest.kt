package build.cucumber

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * GBL-018 / CNV-20 US-5 — the Cucumber shard rule five boroughs reimplemented by
 * hand: every feature is executed by exactly one shard, and every shard keeps the
 * aggregate exclusions (`not @integration`).
 *
 * The partition is pure; the runner sources and the feature directory are data of
 * the borough.
 */
class CucumberShardPartitionTest {

    private fun runner(
        vararg features: String,
        tags: String? = "not @integration",
        featuresProperty: String? = null,
    ): String =
        buildString {
            appendLine("package demo.scenarios")
            appendLine("import org.junit.platform.suite.api.SelectClasspathResource")
            appendLine("@Suite")
            features.forEach { appendLine("@SelectClasspathResource(\"features/$it\")") }
            if (tags != null) {
                appendLine(
                    "@ConfigurationParameter(key = FILTER_TAGS_PROPERTY_NAME, value = \"$tags\")",
                )
            }
            if (featuresProperty != null) {
                appendLine(
                    "@ConfigurationParameter(key = FEATURES_PROPERTY_NAME, value = \"$featuresProperty\")",
                )
            }
            appendLine("class ShardRunner")
        }

    @Test
    fun `parses the selected features, the tags and the features property`() {
        val shard =
            CucumberShardPartition.parse(
                "CucumberShardARunner.kt",
                runner("a.feature", "b.feature", tags = "not @wip and not @integration", featuresProperty = "src/test/features/a.feature,src/test/features/b.feature"),
            )

        assertEquals(listOf("a.feature", "b.feature"), shard.features)
        assertEquals("not @wip and not @integration", shard.tags)
        assertEquals(listOf("a.feature", "b.feature"), shard.featuresProperty)
    }

    @Test
    fun `accepts an exhaustive disjoint partition keeping the exclusions`() {
        val features = setOf("a.feature", "b.feature", "c.feature")
        val shards =
            listOf(
                CucumberShardPartition.parse("CucumberShardARunner.kt", runner("a.feature", "b.feature")),
                CucumberShardPartition.parse("CucumberShardBRunner.kt", runner("c.feature")),
            )

        assertEquals(emptyList<CucumberShardPartition.Finding>(), CucumberShardPartition.audit(features, shards))
    }

    @Test
    fun `reports a feature no shard executes`() {
        val features = setOf("a.feature", "b.feature")
        val shards = listOf(CucumberShardPartition.parse("CucumberShardARunner.kt", runner("a.feature")))

        val findings = CucumberShardPartition.audit(features, shards)

        assertTrue(findings.any { it.rule == CucumberShardPartition.RULE_UNASSIGNED && it.detail.contains("b.feature") }, findings.toString())
    }

    @Test
    fun `reports a feature executed by two shards`() {
        val features = setOf("a.feature")
        val shards =
            listOf(
                CucumberShardPartition.parse("CucumberShardARunner.kt", runner("a.feature")),
                CucumberShardPartition.parse("CucumberShardBRunner.kt", runner("a.feature")),
            )

        val findings = CucumberShardPartition.audit(features, shards)

        val duplicate = findings.single { it.rule == CucumberShardPartition.RULE_DUPLICATE }
        assertTrue(duplicate.detail.contains("CucumberShardARunner.kt"), findings.toString())
        assertTrue(duplicate.detail.contains("CucumberShardBRunner.kt"), findings.toString())
    }

    @Test
    fun `reports a shard listing a feature that does not exist`() {
        val features = setOf("a.feature")
        val shards = listOf(CucumberShardPartition.parse("CucumberShardARunner.kt", runner("a.feature", "ghost.feature")))

        val findings = CucumberShardPartition.audit(features, shards)

        assertTrue(findings.any { it.rule == CucumberShardPartition.RULE_UNKNOWN && it.detail.contains("ghost.feature") }, findings.toString())
    }

    @Test
    fun `reports a shard that does not exclude the integration tag`() {
        val shards = listOf(CucumberShardPartition.parse("CucumberShardARunner.kt", runner("a.feature", tags = "not @wip")))

        val findings = CucumberShardPartition.audit(setOf("a.feature"), shards)

        assertTrue(findings.any { it.rule == CucumberShardPartition.RULE_MISSING_EXCLUSION }, findings.toString())
    }

    @Test
    fun `reports a shard without any tag filter`() {
        val shards = listOf(CucumberShardPartition.parse("CucumberShardARunner.kt", runner("a.feature", tags = null)))

        val findings = CucumberShardPartition.audit(setOf("a.feature"), shards)

        assertTrue(findings.any { it.rule == CucumberShardPartition.RULE_MISSING_EXCLUSION }, findings.toString())
    }

    @Test
    fun `accepts the exclusion in any tag order`() {
        val shards = listOf(CucumberShardPartition.parse("CucumberShardARunner.kt", runner("a.feature", tags = "not @integration and not @wip")))

        assertEquals(emptyList<CucumberShardPartition.Finding>(), CucumberShardPartition.audit(setOf("a.feature"), shards))
    }

    @Test
    fun `reports a features property that diverges from the selected resources`() {
        val shards =
            listOf(
                CucumberShardPartition.parse(
                    "CucumberShardARunner.kt",
                    runner("a.feature", featuresProperty = "src/test/features/b.feature"),
                ),
            )

        val findings = CucumberShardPartition.audit(setOf("a.feature", "b.feature"), shards)

        assertTrue(findings.any { it.rule == CucumberShardPartition.RULE_FEATURES_PROPERTY }, findings.toString())
    }

    @Test
    fun `reports a shard that selects no feature`() {
        val shards = listOf(CucumberShardPartition.parse("CucumberShardARunner.kt", runner()))

        val findings = CucumberShardPartition.audit(setOf("a.feature"), shards)

        assertTrue(findings.any { it.rule == CucumberShardPartition.RULE_EMPTY_SHARD }, findings.toString())
    }
}
