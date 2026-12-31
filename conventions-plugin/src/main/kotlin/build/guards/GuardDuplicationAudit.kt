package build.guards

/**
 * CNV-20.7 (V3) — anti-regression audit: every governance guard has a single
 * implementation in `education.cccp.build.*`. A consumer that still carries a
 * local copy of a guard (publication pin test, published POM characterization,
 * Cucumber shard coverage test) reappears as a finding so the duplicate can be
 * removed and the convention guard relied on.
 */
object GuardDuplicationAudit {

    data class Finding(
        val file: String,
        val line: Int,
        val code: String,
        val message: String,
    )

    private data class Rule(
        val pattern: Regex,
        val code: String,
        val guard: String,
    )

    private val RULES =
        listOf(
            Rule(
                Regex("""\bclass\s+\w*PluginPublicationTest\b"""),
                "plugin-publication-guard-duplicate",
                "verifyPublishedPin",
            ),
            Rule(
                Regex("""\bclass\s+PublishedPomCharacterizationTest\b"""),
                "published-pom-guard-duplicate",
                "verifyPublishedPom",
            ),
            Rule(
                Regex("""\bclass\s+\w*CucumberShardCoverageTest\b"""),
                "shard-coverage-guard-duplicate",
                "verifyShardCoverage",
            ),
        )

    fun audit(
        file: String,
        content: String,
    ): List<Finding> =
        content.lineSequence().mapIndexedNotNull { index, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) {
                return@mapIndexedNotNull null
            }
            val rule = RULES.firstOrNull { it.pattern.containsMatchIn(line) } ?: return@mapIndexedNotNull null
            Finding(
                file = file,
                line = index + 1,
                code = rule.code,
                message =
                    "Local guard duplicates the convention guard `${rule.guard}`; " +
                        "remove the copy and rely on the `education.cccp.build.*` guard.",
            )
        }.toList()

    fun auditDirectory(root: java.io.File): List<Finding> {
        if (!root.isDirectory) return emptyList()
        val files =
            root.walkTopDown()
                .onEnter { dir -> dir.name != "build" && dir.name != ".gradle" && dir.name != ".git" }
                .filter { file -> file.isFile && file.name.endsWith(".kt") }
                .sortedBy { file -> file.path }
        return files.flatMap { file ->
            audit(file.relativeTo(root).path, file.readText())
        }.toList()
    }
}
