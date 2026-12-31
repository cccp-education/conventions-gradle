package build.borough

/**
 * CNV-27 — declared role of a borough build composed by the ergonomic facade.
 *
 * Each role maps to the exact set of `education.cccp.build.*` conventions the
 * build applies. The mapping is data so a unit test can prove it never drifts
 * from the registered plugin ids, and convention plugins stay individually
 * applicable and overridable.
 */
enum class BoroughRole(
    val id: String,
    val conventionPluginIds: List<String>,
) {
    LIBRARY(
        "library",
        listOf(
            "education.cccp.build.library",
            "education.cccp.build.quality",
            "education.cccp.build.lint",
            "education.cccp.build.kover",
        ),
    ),
    PLUGIN(
        "plugin",
        listOf(
            "education.cccp.build.gradle-plugin",
            "education.cccp.build.publishing",
            "education.cccp.build.quality",
            "education.cccp.build.lint",
            "education.cccp.build.kover",
            "education.cccp.build.hygiene",
        ),
    ),
    ;

    fun conflictsWith(other: BoroughRole): Boolean = this != other
}
