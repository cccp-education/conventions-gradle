package build.cucumber

/**
 * GBL-018 / CNV-20 US-5 — the Cucumber shard rule five boroughs reimplemented by
 * hand: the focused runners form an **exhaustive, disjoint** partition of the
 * feature files, and each one keeps the aggregate exclusions (typically
 * `not @integration`) so a shard never silently starts executing network tests.
 *
 * The partition is pure: the runner sources (paths, prefix) and the feature
 * directory stay data of the borough, injected through the convention DSL.
 */
object CucumberShardPartition {

    const val RULE_UNASSIGNED = "unassigned-feature"
    const val RULE_DUPLICATE = "duplicate-feature"
    const val RULE_UNKNOWN = "unknown-feature"
    const val RULE_MISSING_EXCLUSION = "missing-exclusion"
    const val RULE_FEATURES_PROPERTY = "features-property-mismatch"
    const val RULE_EMPTY_SHARD = "empty-shard"

    data class Shard(
        val name: String,
        val features: List<String>,
        val tags: String?,
        val featuresProperty: List<String>?,
    )

    data class Finding(
        val rule: String,
        val detail: String,
    )

    /**
     * Parses one shard runner: the `@SelectClasspathResource("features/…")`
     * declarations, the `FILTER_TAGS_PROPERTY_NAME` filter and (when present) the
     * `FEATURES_PROPERTY_NAME` list. Feature names are reduced to their basename,
     * so `features/` subdirectories are compared consistently.
     */
    fun parse(
        name: String,
        source: String,
    ): Shard {
        val selected =
            SELECT_RESOURCE
                .findAll(source)
                .map { it.groupValues[1].substringAfterLast('/') }
                .toList()
        val tags =
            TAG_FILTER
                .find(source)
                ?.groupValues
                ?.get(1)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        val featuresProperty =
            FEATURES_PROPERTY
                .find(source)
                ?.groupValues
                ?.get(1)
                ?.split(',')
                ?.map { it.trim().substringAfterLast('/') }
                ?.filter { it.isNotEmpty() }
        return Shard(name, selected, tags, featuresProperty)
    }

    /**
     * The partition verdict. Findings are deterministic (sorted by rule then
     * detail) so a CI log reads the same on every machine.
     */
    fun audit(
        features: Collection<String>,
        shards: List<Shard>,
        requiredExclusions: Collection<String> = listOf("@integration"),
    ): List<Finding> {
        val known = features.map { it.substringAfterLast('/') }.toSet()
        val findings = mutableListOf<Finding>()
        val assigned = mutableMapOf<String, MutableList<String>>()

        shards.sortedBy { it.name }.forEach { shard ->
            if (shard.features.isEmpty()) {
                findings += Finding(RULE_EMPTY_SHARD, "${shard.name} selects no feature")
            }
            shard.features.forEach { feature ->
                if (feature !in known) {
                    findings += Finding(RULE_UNKNOWN, "${shard.name} selects unknown feature $feature")
                }
                assigned.getOrPut(feature) { mutableListOf() } += shard.name
            }
            requiredExclusions.forEach { tag ->
                if (!excludesTag(shard.tags, tag)) {
                    findings +=
                        Finding(
                            RULE_MISSING_EXCLUSION,
                            "${shard.name} must exclude ${normalizeTag(tag)} " +
                                "(filter was '${shard.tags ?: "<none>"}')",
                        )
                }
            }
            shard.featuresProperty?.let { declared ->
                if (declared.toSet() != shard.features.toSet()) {
                    findings +=
                        Finding(
                            RULE_FEATURES_PROPERTY,
                            "${shard.name} FEATURES_PROPERTY_NAME ${declared.sorted()} " +
                                "does not match @SelectClasspathResource ${shard.features.sorted()}",
                        )
                }
            }
        }

        assigned
            .filterValues { it.size > 1 }
            .toSortedMap()
            .forEach { (feature, owners) ->
                findings +=
                    Finding(
                        RULE_DUPLICATE,
                        "$feature is executed by ${owners.sorted().joinToString(", ")}",
                    )
            }
        known
            .filterNot { it in assigned }
            .sorted()
            .forEach { feature ->
                findings += Finding(RULE_UNASSIGNED, "$feature is executed by no shard")
            }

        return findings.sortedWith(compareBy({ it.rule }, { it.detail }))
    }

    private fun excludesTag(
        tags: String?,
        tag: String,
    ): Boolean {
        if (tags == null) return false
        val name = Regex.escape(normalizeTag(tag))
        return Regex("""\bnot\s+@?$name\b""").containsMatchIn(tags)
    }

    private fun normalizeTag(tag: String): String = tag.trim().removePrefix("@")

    private val SELECT_RESOURCE = Regex("""@SelectClasspathResource\(\s*"features/([^"]+)"\s*\)""")

    private val TAG_FILTER =
        Regex(
            """@ConfigurationParameter\([^)]*?FILTER_TAGS_PROPERTY_NAME[^)]*?value\s*=\s*"([^"]*)"""",
            RegexOption.DOT_MATCHES_ALL,
        )

    private val FEATURES_PROPERTY =
        Regex(
            """@ConfigurationParameter\([^)]*?FEATURES_PROPERTY_NAME[^)]*?value\s*=\s*"([^"]*)"""",
            RegexOption.DOT_MATCHES_ALL,
        )
}
