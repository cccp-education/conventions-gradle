package build.publishing

/**
 * GBL-021 D21.3 (GBL-017 US-4) — the consumer surface of one artefact: its
 * coordinate, plugin ids, publication names and task names. Sorted and
 * byte-stable, so it can be committed next to the artefact and compared by
 * `verifyBumpMatchesSurface` (D10).
 *
 * Pure: unit-tested without a build.
 */
object SurfaceManifest {

    fun render(
        coordinate: String,
        pluginIds: List<String>,
        publications: List<String>,
        taskNames: List<String>,
    ): String =
        buildString {
            appendLine("# GBL-021 — consumer surface (sorted, byte-stable)")
            appendLine("coordinate: $coordinate")
            pluginIds.sorted().forEach { appendLine("plugin: $it") }
            publications.sorted().forEach { appendLine("publication: $it") }
            taskNames.sorted().forEach { appendLine("task: $it") }
        }
}
