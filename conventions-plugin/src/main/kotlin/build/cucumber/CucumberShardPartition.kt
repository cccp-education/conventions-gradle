package build.cucumber

/**
 * GBL-018 / CNV-20 US-5 — the Cucumber shard rule five boroughs reimplemented by
 * hand: the focused runners form an **exhaustive, disjoint** partition of the
 * feature files, and each one keeps the aggregate exclusions (typically
 * `not @integration`) so a shard never silently starts executing network tests.
 *
 * The partition is pure: the runner sources (paths, prefix) and the feature
 * directory stay data of the component, injected through the convention DSL.
 */
object CucumberShardPartition {

    const val RULE_UNASSIGNED = "unassigned-feature"
    const val RULE_DUPLICATE = "duplicate-feature"
    const val RULE_UNKNOWN = "unknown-feature"
    const val RULE_MISSING_EXCLUSION = "missing-exclusion"
    const val RULE_FEATURES_PROPERTY = "features-property-mismatch"
    const val RULE_EMPTY_SHARD = "empty-shard"
    const val RULE_TOO_FEW_SHARDS = "too-few-shards"
    const val RULE_SCENARIO_TAG_COVERAGE = "scenario-tag-coverage"

    data class Shard(
        val name: String,
        val features: List<String>,
        val tags: String?,
        val featuresProperty: List<String>?,
        val selectsFeatureDirectory: Boolean = false,
    )

    data class Finding(
        val rule: String,
        val detail: String,
    )

    /**
     * Parses one shard runner: the `@SelectClasspathResource("features/…")`
     * declarations (a bare `features` selector expands to the whole directory),
     * the `FILTER_TAGS_PROPERTY_NAME` filter and (when present) the
     * `FEATURES_PROPERTY_NAME` list. String concatenations, multi-line values and
     * constants are resolved via [constants]. Feature names are reduced to their
     * basename, so `features/` subdirectories are compared consistently.
     */
    fun parse(
        name: String,
        source: String,
        constants: Map<String, String> = emptyMap(),
    ): Shard {
        val selected =
            SELECT_RESOURCE
                .findAll(source)
                .map { it.groupValues[1].substringAfterLast('/') }
                .toList()
        val selectsFeatureDirectory = DIRECTORY_SELECTOR.containsMatchIn(source)
        val tags =
            configurationValue(source, "FILTER_TAGS_PROPERTY_NAME", constants)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        val featuresProperty =
            configurationValue(source, "FEATURES_PROPERTY_NAME", constants)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { raw ->
                    val entries = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                    val looksLikeDirectory =
                        entries.size == 1 &&
                            !entries[0].contains(".feature") &&
                            entries[0].substringAfterLast('/') == "features"
                    if (looksLikeDirectory) {
                        null
                    } else {
                        entries.map { it.substringAfterLast('/') }
                    }
                }
        return Shard(name, selected, tags, featuresProperty, selectsFeatureDirectory)
    }

    /**
     * The partition verdict. Findings are deterministic (sorted by rule then
     * detail) so a CI log reads the same on every machine.
     */
    fun audit(
        features: Collection<String>,
        shards: List<Shard>,
        requiredExclusions: Collection<String> = listOf("@integration"),
        allowTagPartitionedOverlap: Boolean = false,
        featureContents: Map<String, String> = emptyMap(),
        scenarioTagSplits: Map<String, List<String>> = emptyMap(),
    ): List<Finding> {
        val known = features.map { it.substringAfterLast('/') }.toSet()
        val findings = mutableListOf<Finding>()
        val assigned = mutableMapOf<String, MutableList<String>>()
        val byName = shards.associateBy { it.name }

        shards.sortedBy { it.name }.forEach { shard ->
            val declaredFeatures =
                if (shard.selectsFeatureDirectory) known.sorted() else shard.features
            if (declaredFeatures.isEmpty()) {
                findings += Finding(RULE_EMPTY_SHARD, "${shard.name} selects no feature")
            }
            declaredFeatures.forEach { feature ->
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
                if (declared.toSet() != declaredFeatures.toSet()) {
                    findings +=
                        Finding(
                            RULE_FEATURES_PROPERTY,
                            "${shard.name} FEATURES_PROPERTY_NAME ${declared.sorted()} " +
                                "does not match @SelectClasspathResource ${declaredFeatures.sorted()}",
                        )
                }
            }
        }

        assigned
            .filterValues { it.size > 1 }
            .toSortedMap()
            .forEach { (feature, owners) ->
                val missingTag =
                    allowTagPartitionedOverlap &&
                        owners.any { owner -> byName[owner]?.tags.isNullOrBlank() }
                if (!allowTagPartitionedOverlap || missingTag) {
                    findings +=
                        Finding(
                            RULE_DUPLICATE,
                            "$feature is executed by ${owners.sorted().joinToString(", ")}" +
                                if (allowTagPartitionedOverlap) " without a non-blank tag filter" else "",
                        )
                }
            }
        known
            .filterNot { it in assigned }
            .sorted()
            .forEach { feature ->
                findings += Finding(RULE_UNASSIGNED, "$feature is executed by no shard")
            }

        scenarioTagSplits.forEach { (featureName, tags) ->
            val fileName = featureName.substringAfterLast('/')
            val content = featureContents[fileName]
            if (content == null) {
                findings +=
                    Finding(RULE_SCENARIO_TAG_COVERAGE, "$fileName not found for scenario tag split")
            } else {
                val lines = content.lines()
                val scenarios = lines.count { it.trimStart().startsWith("Scenario:") }
                val counts = tags.map { tag -> tag to lines.count { it.contains(tag) } }
                val totalTagged = counts.sumOf { it.second }
                if (scenarios == 0) {
                    findings += Finding(RULE_SCENARIO_TAG_COVERAGE, "$fileName has no Scenario")
                }
                counts.filter { it.second == 0 }.forEach { (tag, _) ->
                    findings +=
                        Finding(RULE_SCENARIO_TAG_COVERAGE, "$fileName has no $tag scenario")
                }
                if (scenarios != totalTagged) {
                    findings +=
                        Finding(
                            RULE_SCENARIO_TAG_COVERAGE,
                            "$fileName has $scenarios Scenario but $totalTagged shard tag occurrence(s) " +
                                "(${counts.joinToString(", ") { "${it.first}=${it.second}" }})",
                        )
                }
            }
        }

        return findings.sortedWith(compareBy({ it.rule }, { it.detail }))
    }

    /**
     * Resolves string constants (`const val`/`val`) declared in the given
     * Kotlin sources. Concatenations and simple references are supported; values
     * that cannot be statically evaluated are ignored.
     */
    fun collectConstants(sources: List<String>): Map<String, String> {
        val raw = LinkedHashMap<String, String>()
        val declaration =
            Regex(
                """(?m)^[ \t]*(?:(?:private|public|internal|protected)\s+)?(?:const\s+)?val\s+""" +
                    """([A-Za-z_][A-Za-z0-9_]*)\s*(?::\s*[A-Za-z0-9_.<>? ,]+)?=\s*""",
            )
        sources.forEach { source ->
            declaration.findAll(source).forEach { match ->
                val expression = collectExpression(source, match.range.last + 1).trim()
                if (expression.isNotEmpty()) {
                    raw.putIfAbsent(match.groupValues[1], expression)
                }
            }
        }
        val resolved = HashMap<String, String>()
        repeat(4) {
            var changed = false
            raw.forEach { (key, expression) ->
                if (key !in resolved) {
                    val value = evaluateExpression(expression, resolved)
                    if (value != null) {
                        resolved[key] = value
                        changed = true
                    }
                }
            }
            if (!changed) return resolved
        }
        return resolved
    }

    private fun configurationValue(
        source: String,
        keyName: String,
        constants: Map<String, String>,
    ): String? {
        var index = 0
        while (true) {
            val annotation = source.indexOf("@ConfigurationParameter", index)
            if (annotation < 0) return null
            val open = source.indexOf('(', annotation)
            if (open < 0) return null
            val close = matchingParen(source, open)
            if (close < 0) return null
            val args = source.substring(open + 1, close)
            val keyMatch = KEY_ARGUMENT.find(args)
            if (keyMatch != null &&
                keyMatch.groupValues[1].substringAfterLast('.') == keyName
            ) {
                val valueMatch = VALUE_ARGUMENT.find(args)
                if (valueMatch != null) {
                    return evaluateExpression(valueMatch.groupValues[1].trim(), constants)
                }
            }
            index = close + 1
        }
    }

    private fun evaluateExpression(
        expression: String,
        constants: Map<String, String>,
    ): String? {
        val expr = expression.trim().trimEnd(',').trim()
        if (expr.isEmpty()) return null
        val result = StringBuilder()
        var i = 0
        var expectTerm = true
        while (i < expr.length) {
            while (i < expr.length && expr[i].isWhitespace()) i++
            if (i >= expr.length) break
            if (!expectTerm) {
                if (expr[i] == '+') {
                    i++
                    expectTerm = true
                    continue
                }
                return null
            }
            val c = expr[i]
            if (c == '"') {
                val literal = StringBuilder()
                i++
                var closed = false
                while (i < expr.length) {
                    val ch = expr[i]
                    if (ch == '\\' && i + 1 < expr.length) {
                        val next = expr[i + 1]
                        literal.append(
                            when (next) {
                                'n' -> '\n'
                                't' -> '\t'
                                'r' -> '\r'
                                '"' -> '"'
                                '\\' -> '\\'
                                '$' -> '$'
                                else -> next
                            },
                        )
                        i += 2
                    } else if (ch == '"') {
                        closed = true
                        i++
                        break
                    } else {
                        literal.append(ch)
                        i++
                    }
                }
                if (!closed) return null
                val interpolated = interpolateConstants(literal.toString(), constants) ?: return null
                result.append(interpolated)
                expectTerm = false
            } else if (c.isLetter() || c == '_') {
                val start = i
                while (i < expr.length && (expr[i].isLetterOrDigit() || expr[i] == '_' || expr[i] == '.')) i++
                val reference = expr.substring(start, i)
                val value = resolveConstant(reference, constants) ?: return null
                result.append(value)
                expectTerm = false
            } else {
                return null
            }
        }
        return result.toString()
    }

    private fun interpolateConstants(
        text: String,
        constants: Map<String, String>,
    ): String? {
        var failed = false
        val out =
            TEMPLATE_REFERENCE.replace(text) { match ->
                val value = resolveConstant(match.groupValues[1], constants)
                if (value == null) {
                    failed = true
                    match.value
                } else {
                    value
                }
            }
        return if (failed) null else out
    }

    private fun resolveConstant(
        reference: String,
        constants: Map<String, String>,
    ): String? = constants[reference] ?: constants[reference.substringAfterLast('.')]

    private fun collectExpression(
        source: String,
        start: Int,
    ): String {
        val sb = StringBuilder()
        var i = start
        var quotes = 0
        var escaped = false
        var depth = 0
        while (i < source.length) {
            val c = source[i]
            if (c == '\\' && !escaped && quotes % 2 == 1) {
                escaped = true
                sb.append(c)
                i++
                continue
            }
            if (c == '"' && !escaped) quotes++
            escaped = false
            if (c == '\n') {
                val current = sb.toString().trimEnd()
                val complete =
                    quotes % 2 == 0 &&
                        current.isNotEmpty() &&
                        !current.endsWith("+") &&
                        !current.endsWith("=") &&
                        depth == 0
                if (complete) return current
                sb.append(c)
                i++
                continue
            }
            if (quotes % 2 == 0) {
                if (c == '(') depth++
                if (c == ')' && depth > 0) depth--
            }
            sb.append(c)
            i++
        }
        return sb.toString().trim()
    }

    private fun matchingParen(
        source: String,
        open: Int,
    ): Int {
        var depth = 0
        var i = open
        var inString = false
        var escaped = false
        while (i < source.length) {
            val c = source[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '"') {
                    inString = false
                }
            } else {
                when (c) {
                    '"' -> inString = true
                    '(' -> depth++
                    ')' -> {
                        depth--
                        if (depth == 0) return i
                    }
                }
            }
            i++
        }
        return -1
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

    private val DIRECTORY_SELECTOR = Regex("""@SelectClasspathResource\(\s*"features"\s*\)""")

    private val KEY_ARGUMENT = Regex("""\bkey\s*=\s*([A-Za-z0-9_.]+)""")

    private val VALUE_ARGUMENT = Regex("""\bvalue\s*=\s*([\s\S]+?)\s*$""")

    private val TEMPLATE_REFERENCE = Regex("""\$\{([A-Za-z0-9_.]+)\}""")
}
