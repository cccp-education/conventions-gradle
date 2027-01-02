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
 * the component.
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

    @Test
    fun `parses a multi-line concatenated features property`() {
        val multiLine =
            """
            package demo.scenarios
            import org.junit.platform.suite.api.SelectClasspathResource
            @Suite
            @SelectClasspathResource("features/a.feature")
            @SelectClasspathResource("features/b.feature")
            @ConfigurationParameter(
                key = FEATURES_PROPERTY_NAME,
                value =
                    "src/test/features/a.feature," +
                        "src/test/features/b.feature",
            )
            @ConfigurationParameter(key = FILTER_TAGS_PROPERTY_NAME, value = "not @integration")
            class CucumberShardARunner
            """.trimIndent()

        val shard = CucumberShardPartition.parse("CucumberShardARunner.kt", multiLine)

        assertEquals(listOf("a.feature", "b.feature"), shard.featuresProperty)
        assertEquals(
            emptyList<CucumberShardPartition.Finding>(),
            CucumberShardPartition.audit(setOf("a.feature", "b.feature"), listOf(shard)),
        )
    }

    @Test
    fun `expands a features directory selector to every feature`() {
        val directoryRunner =
            """
            package demo.scenarios
            import org.junit.platform.suite.api.SelectClasspathResource
            @Suite
            @SelectClasspathResource("features")
            @ConfigurationParameter(key = FEATURES_PROPERTY_NAME, value = "src/test/features")
            @ConfigurationParameter(key = FILTER_TAGS_PROPERTY_NAME, value = "not @integration and not @wip")
            class CucumberShardARunner
            """.trimIndent()

        val shard = CucumberShardPartition.parse("CucumberShardARunner.kt", directoryRunner)

        assertEquals(true, shard.selectsFeatureDirectory)
        assertEquals(null, shard.featuresProperty)
        assertEquals(
            emptyList<CucumberShardPartition.Finding>(),
            CucumberShardPartition.audit(setOf("a.feature", "b.feature"), listOf(shard)),
        )
    }

    @Test
    fun `allows a tag-partitioned overlap only when every owner has a tag filter`() {
        val features = setOf("a.feature")
        val tagged =
            listOf(
                CucumberShardPartition.parse("CucumberShardARunner.kt", runner("a.feature", tags = "not @integration and @one")),
                CucumberShardPartition.parse("CucumberShardBRunner.kt", runner("a.feature", tags = "not @integration and @two")),
            )
        val untagged =
            listOf(
                CucumberShardPartition.parse("CucumberShardARunner.kt", runner("a.feature", tags = null)),
                CucumberShardPartition.parse("CucumberShardBRunner.kt", runner("a.feature", tags = "not @integration and @two")),
            )

        assertEquals(
            emptyList<CucumberShardPartition.Finding>(),
            CucumberShardPartition
                .audit(features, tagged, allowTagPartitionedOverlap = true)
                .filterNot { it.rule == CucumberShardPartition.RULE_MISSING_EXCLUSION },
        )
        assertTrue(
            CucumberShardPartition
                .audit(features, untagged, allowTagPartitionedOverlap = true)
                .any { it.rule == CucumberShardPartition.RULE_DUPLICATE },
        )
    }

    @Test
    fun `resolves constants in tags and features properties`() {
        val constantsSource =
            """
            package demo.scenarios
            object ShardConstants {
                const val DEFAULT_TAGS = "not @integration and not @wip"
                const val SHARD_FEATURES =
                    "src/test/features/a.feature," +
                        "src/test/features/b.feature"
            }
            """.trimIndent()
        val shardRunner =
            """
            package demo.scenarios
            import org.junit.platform.suite.api.SelectClasspathResource
            @Suite
            @SelectClasspathResource("features/a.feature")
            @SelectClasspathResource("features/b.feature")
            @ConfigurationParameter(key = FEATURES_PROPERTY_NAME, value = ShardConstants.SHARD_FEATURES)
            @ConfigurationParameter(key = FILTER_TAGS_PROPERTY_NAME, value = "${'$'}{ShardConstants.DEFAULT_TAGS} and @extra")
            class CucumberShardARunner
            """.trimIndent()

        val constants = CucumberShardPartition.collectConstants(listOf(constantsSource))
        val shard = CucumberShardPartition.parse("CucumberShardARunner.kt", shardRunner, constants)

        assertEquals("not @integration and not @wip and @extra", shard.tags)
        assertEquals(listOf("a.feature", "b.feature"), shard.featuresProperty)
        assertEquals(
            emptyList<CucumberShardPartition.Finding>(),
            CucumberShardPartition.audit(setOf("a.feature", "b.feature"), listOf(shard)),
        )
    }

    @Test
    fun `reports a scenario tag split that misses a scenario`() {
        val shard = CucumberShardPartition.parse("CucumberShardARunner.kt", runner("a.feature"))
        val findings =
            CucumberShardPartition.audit(
                features = setOf("a.feature"),
                shards = listOf(shard),
                featureContents = mapOf("a.feature" to "@one\nScenario: a\n@two\nScenario: b\nScenario: c\n"),
                scenarioTagSplits = mapOf("a.feature" to listOf("@one", "@two")),
            )

        assertTrue(
            findings.any { it.rule == CucumberShardPartition.RULE_SCENARIO_TAG_COVERAGE },
            findings.toString(),
        )
    }
}
