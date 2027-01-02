package build

/**
 * EPIC BOM-PROPAGATION — pure domain policy for the single cross-component pin.
 *
 * A consumer build carries exactly **one** literal version: the workspace
 * catalogue pin (`workspaceCatalogVersion` in `gradle.properties`). The BOM
 * platform and the artefact version are derived from that catalogue, so the
 * only thing that can go stale is this single pin.
 *
 * This object answers "is my pin behind the published catalogue?" without any
 * Gradle or network dependency: the metadata XML is injected, so the whole
 * policy is unit-testable offline.
 */
object WorkspaceBomPin {

    /** `gradle.properties` key holding the consumer's single catalogue pin. */
    const val PROPERTY = "workspaceCatalogVersion"

    /** Strips an optional `v`/`V` tag prefix (`v0.0.227` == `0.0.227`). */
    fun normalize(version: String): String = version.trim().removePrefix("v").removePrefix("V")

    /**
     * Compares two dotted versions. Numeric segments compare numerically
     * (`0.0.100 > 0.0.99`); a non-numeric segment compares lexically. Missing
     * trailing segments count as `0` (`0.1` == `0.1.0`).
     */
    fun compare(left: String, right: String): Int {
        val leftSegments = normalize(left).split('.')
        val rightSegments = normalize(right).split('.')
        val size = maxOf(leftSegments.size, rightSegments.size)
        for (index in 0 until size) {
            // Missing trailing segments count as "0" (`0.1` == `0.1.0`).
            val leftSegment = leftSegments.getOrNull(index) ?: "0"
            val rightSegment = rightSegments.getOrNull(index) ?: "0"
            val leftNumber = leftSegment.toIntOrNull()
            val rightNumber = rightSegment.toIntOrNull()
            if (leftNumber != null && rightNumber != null) {
                if (leftNumber != rightNumber) return leftNumber.compareTo(rightNumber)
            } else {
                val lexical = leftSegment.compareTo(rightSegment)
                if (lexical != 0) return lexical
            }
        }
        return 0
    }

    /** `true` when [pinned] is strictly older than [latest]. */
    fun isOutdated(pinned: String, latest: String): Boolean = compare(pinned, latest) < 0

    /**
     * Extracts the newest version from a Maven `maven-metadata.xml` document.
     * Prefers `<release>`; falls back to the maximum `<version>` element.
     * Returns `null` when the document carries no version at all.
     */
    fun latestFromMetadata(xml: String): String? {
        val release =
            Regex("""<release>\s*([^<\s]+)\s*</release>""")
                .find(xml)
                ?.groupValues
                ?.get(1)
        if (!release.isNullOrBlank()) return normalize(release)

        return Regex("""<version>\s*([^<\s]+)\s*</version>""")
            .findAll(xml)
            .map { normalize(it.groupValues[1]) }
            .maxWithOrNull { left, right -> compare(left, right) }
    }
}
