package build.hygiene

/**
 * CNV-HYG-4 — static validation of a `CHANGELOG.md` file following
 * [Keep a Changelog 1.1.0](https://keepachangelog.com/en/1.1.0/) and
 * [Semantic Versioning](https://semver.org/).
 *
 * The rules enforced by [ChangelogValidator]:
 *
 * - the file must contain a top-level `# Changelog` heading;
 * - it must contain either a `## [Unreleased]` section or at least one
 *   release section `## [<X.Y.Z>] - YYYY-MM-DD` (strict SemVer `X.Y.Z`);
 * - every `## [...]` heading must be a well-formed version heading;
 * - every release / Unreleased section must contain at least one non-empty
 *   category heading (`Added`, `Changed`, `Deprecated`, `Removed`, `Fixed`,
 *   `Security`) with at least one non-empty content line;
 * - when an expected version is given, a matching release section must exist
 *   (this is the bump-linked guard);
 * - a `### Validation` section is required as an error when
 *   [requireValidationSection] is true, and reported as a non-blocking warning
 *   otherwise. Its content is informational only.
 *
 * The validator is a pure function (no Gradle API, no I/O), deterministic,
 * line-aware, and unit-testable on fixtures.
 */
enum class ChangelogSeverity {
    ERROR,
    WARNING,
}

data class ChangelogFinding(
    val severity: ChangelogSeverity,
    val line: Int?,
    val code: String,
    val message: String,
) {
    fun render(file: String): String {
        val location = if (line != null) "$file:$line" else file
        return "$location [${severity.name}] $code — $message"
    }
}

data class ChangelogValidationResult(
    val findings: List<ChangelogFinding>,
) {
    val hasErrors: Boolean get() = findings.any { it.severity == ChangelogSeverity.ERROR }

    val errors: List<ChangelogFinding> get() = findings.filter { it.severity == ChangelogSeverity.ERROR }

    val warnings: List<ChangelogFinding> get() = findings.filter { it.severity == ChangelogSeverity.WARNING }
}

object ChangelogValidator {

    private val TITLE_PATTERN = Regex("""^#\s+Changelog\s*$""")
    private val LEVEL_TWO_PATTERN = Regex("""^##\s+(.*?)\s*$""")
    private val LEVEL_THREE_PATTERN = Regex("""^###\s+(.*?)\s*$""")
    private val UNRELEASED_PATTERN = Regex("""^\[Unreleased\]$""")
    private val RELEASE_PATTERN = Regex("""^\[(\d+\.\d+\.\d+)]\s+-\s+(\d{4}-\d{2}-\d{2})$""")
    private val CATEGORIES = setOf("Added", "Changed", "Deprecated", "Removed", "Fixed", "Security")
    private const val VALIDATION = "Validation"

    private enum class SectionKind {
        UNRELEASED,
        RELEASE,
        MALFORMED,
        OTHER,
    }

    private data class Section(
        val headingIndex: Int,
        val headingLine: Int,
        val heading: String,
        val kind: SectionKind,
        val version: String?,
        val endIndexExclusive: Int,
    ) {
        val label: String get() = version ?: "Unreleased"
    }

    fun validate(
        markdown: String,
        expectedVersion: String? = null,
        requireValidationSection: Boolean = false,
    ): ChangelogValidationResult {
        val lines = markdown.lines()
        val findings = mutableListOf<ChangelogFinding>()

        if (lines.none { TITLE_PATTERN.matches(it) }) {
            findings.add(
                ChangelogFinding(
                    severity = ChangelogSeverity.ERROR,
                    line = null,
                    code = "missing-title",
                    message = "missing top-level '# Changelog' heading",
                ),
            )
        }

        val sections = parseSections(lines)
        sections
            .filter { it.kind == SectionKind.MALFORMED }
            .forEach { section ->
                findings.add(
                    ChangelogFinding(
                        severity = ChangelogSeverity.ERROR,
                        line = section.headingLine,
                        code = "malformed-version-heading",
                        message =
                            "malformed version heading '## ${section.heading}' — " +
                                "expected '## [<X.Y.Z>] - YYYY-MM-DD' or '## [Unreleased]'",
                    ),
                )
            }

        val releaseSections =
            sections.filter { it.kind == SectionKind.UNRELEASED || it.kind == SectionKind.RELEASE }
        if (releaseSections.isEmpty()) {
            findings.add(
                ChangelogFinding(
                    severity = ChangelogSeverity.ERROR,
                    line = null,
                    code = "missing-unreleased-or-version",
                    message =
                        "missing '## [Unreleased]' section or version section '## [<X.Y.Z>] - YYYY-MM-DD'",
                ),
            )
        }

        val expected = expectedVersion?.trim()?.takeIf { it.isNotEmpty() }
        if (expected != null && releaseSections.none { it.kind == SectionKind.RELEASE && it.version == expected }) {
            findings.add(
                ChangelogFinding(
                    severity = ChangelogSeverity.ERROR,
                    line = null,
                    code = "missing-version-entry",
                    message = "missing release section '## [$expected] - YYYY-MM-DD'",
                ),
            )
        }

        releaseSections.forEach { section ->
            val sectionLines = lines.subList(section.headingIndex + 1, section.endIndexExclusive)
            val content = scanSectionContent(section.headingIndex, sectionLines)
            if (!content.hasNonEmptyCategory) {
                findings.add(
                    ChangelogFinding(
                        severity = ChangelogSeverity.ERROR,
                        line = section.headingLine,
                        code = "empty-release-section",
                        message =
                            "release section '${section.label}' must contain at least one non-empty " +
                                "category heading (${CATEGORIES.joinToString(", ")})",
                    ),
                )
            }
        }

        val target = resolveTargetSection(releaseSections, expected)
        if (target != null) {
            val targetLines = lines.subList(target.headingIndex + 1, target.endIndexExclusive)
            if (!scanSectionContent(target.headingIndex, targetLines).hasValidationSection) {
                findings.add(
                    ChangelogFinding(
                        severity = if (requireValidationSection) ChangelogSeverity.ERROR else ChangelogSeverity.WARNING,
                        line = target.headingLine,
                        code = "missing-validation-section",
                        message =
                            "release section '${target.label}' has no '### Validation' section " +
                                "(recommended: CI run id, test counts, commit)",
                    ),
                )
            }
        }

        val sorted =
            findings.sortedWith(
                compareBy<ChangelogFinding>({ it.line ?: Int.MAX_VALUE }, { it.code }),
            )
        return ChangelogValidationResult(sorted)
    }

    private fun parseSections(lines: List<String>): List<Section> {
        val headings = mutableListOf<Pair<Int, String>>()
        lines.forEachIndexed { index, line ->
            val match = LEVEL_TWO_PATTERN.matchEntire(line)
            if (match != null) {
                headings.add(index to match.groupValues[1].trim())
            }
        }
        return headings.mapIndexed { position, (index, heading) ->
            val endIndex = headings.getOrNull(position + 1)?.first ?: lines.size
            val (kind, version) =
                when {
                    UNRELEASED_PATTERN.matches(heading) -> SectionKind.UNRELEASED to null
                    else -> {
                        val release = RELEASE_PATTERN.matchEntire(heading)
                        when {
                            release != null -> SectionKind.RELEASE to release.groupValues[1]
                            heading.startsWith("[") -> SectionKind.MALFORMED to null
                            else -> SectionKind.OTHER to null
                        }
                    }
                }
            Section(
                headingIndex = index,
                headingLine = index + 1,
                heading = heading,
                kind = kind,
                version = version,
                endIndexExclusive = endIndex,
            )
        }
    }

    private fun resolveTargetSection(
        releaseSections: List<Section>,
        expectedVersion: String?,
    ): Section? {
        if (expectedVersion != null) {
            return releaseSections.firstOrNull { it.kind == SectionKind.RELEASE && it.version == expectedVersion }
        }
        return releaseSections.firstOrNull { it.kind == SectionKind.UNRELEASED }
            ?: releaseSections.firstOrNull { it.kind == SectionKind.RELEASE }
    }

    private data class SectionContent(
        val hasNonEmptyCategory: Boolean,
        val hasValidationSection: Boolean,
    )

    private fun scanSectionContent(
        headingIndex: Int,
        sectionLines: List<String>,
    ): SectionContent {
        var hasNonEmptyCategory = false
        var hasValidationSection = false
        var index = 0
        while (index < sectionLines.size) {
            val line = sectionLines[index]
            val match = LEVEL_THREE_PATTERN.matchEntire(line)
            if (match != null) {
                val heading = match.groupValues[1].trim()
                if (heading == VALIDATION) hasValidationSection = true
                var end = index + 1
                while (end < sectionLines.size && !isAnyHeading(sectionLines[end])) end++
                if (heading in CATEGORIES) {
                    val block = sectionLines.subList(index + 1, end)
                    if (block.any { it.trim().isNotEmpty() }) hasNonEmptyCategory = true
                }
                index = end
            } else {
                index++
            }
        }
        return SectionContent(hasNonEmptyCategory = hasNonEmptyCategory, hasValidationSection = hasValidationSection)
    }

    private fun isAnyHeading(line: String): Boolean {
        val trimmed = line.trimStart()
        return trimmed.startsWith("# ")
            || trimmed.startsWith("## ")
            || trimmed.startsWith("### ")
    }
}
