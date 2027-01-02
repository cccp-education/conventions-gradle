package build

/**
 * EPIC BOM-PROPAGATION — pure domain policy that rewrites the single
 * cross-component pin (`workspaceCatalogVersion=<version>`) in a consumer's
 * `gradle.properties`.
 *
 * A migrated consumer derives its BOM platform and its artefact version from
 * the published catalogue, so updating this one line is the whole propagation.
 * The rewrite is a pure text transformation: the file content is injected, so
 * the policy is unit-testable offline and the task stays a thin I/O shell.
 */
object WorkspaceBomPropagation {

    /** `gradle.properties` key holding the consumer's single catalogue pin. */
    const val PIN_KEY = "workspaceCatalogVersion"

    private val PIN_LINE =
        Regex("""(?m)^([ \t]*${Regex.escape(PIN_KEY)}[ \t]*=[ \t]*)(\S+)([ \t]*)$""")

    /** A consumer still using a literal catalogue/BOM pin, not yet migrated. */
    private val ANY_CATALOG_PIN = Regex("""workspace-(?:catalog|bom)\s*[:=]""")

    data class Rewrite(
        val content: String,
        val hadPin: Boolean,
        val changed: Boolean,
    ) {
        /** `true` when the consumer carries a literal pin instead of the property. */
        fun looksUnmigrated(): Boolean = !hadPin && ANY_CATALOG_PIN.containsMatchIn(content)
    }

    /**
     * Rewrites the pin line to [version]. No-op (byte-identical) when the pin is
     * already at [version] or absent; the returned [Rewrite.changed] tells the
     * caller whether a write is needed (Économie d'Encre).
     */
    fun rewrite(content: String, version: String): Rewrite {
        val target = version.trim()
        val match = PIN_LINE.find(content) ?: return Rewrite(content, hadPin = false, changed = false)
        if (match.groupValues[2] == target) {
            return Rewrite(content, hadPin = true, changed = false)
        }
        val rewritten =
            PIN_LINE.replace(content) { found ->
                found.groupValues[1] + target + found.groupValues[3]
            }
        return Rewrite(rewritten, hadPin = true, changed = true)
    }
}
