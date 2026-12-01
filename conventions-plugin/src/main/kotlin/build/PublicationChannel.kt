package build

/**
 * GBL-014 — the publication channel is a **property of the build**, never a
 * branch.
 *
 * One artefact = one version = one commit. The same tag `vX.Y.Z` serves:
 *
 * - [CENTRAL] — `education.cccp:<artifact>` (+ `education.cccp.*` plugin
 *   markers), Maven Central (nmcp) / Gradle Plugin Portal, GPG signed;
 * - [JITPACK] — `com.github.cccp-education.<repo>:<artifact>` (JitPack
 *   relabels the POM), tag-driven build, signing disabled (`CI=true`).
 *
 * `central` is the default (canal dual decision, 2026-11-30): the settings of the
 * public repositories default to `central` and JitPack is opt-in
 * (`-Pchannel=jitpack`). The conventions must read the **same** default, otherwise
 * the Central-only guard would fire on a build whose settings already resolved
 * `central` (S-286 bakery release, false `publishAggregationToCentralPortal`
 * failure).
 *
 * Pure domain: no Gradle types, no I/O.
 */
enum class PublicationChannel(val id: String) {
    JITPACK("jitpack"),
    CENTRAL("central"),
    ;

    companion object {
        /** Gradle property name (`-Pchannel=central|jitpack`). */
        const val PROPERTY = "channel"

        /** Default `central`; JitPack is explicit opt-in (`-Pchannel=jitpack`). */
        val DEFAULT: PublicationChannel = CENTRAL

        /**
         * Parses the raw `-Pchannel` value.
         *
         * @throws IllegalArgumentException for an unknown value: a silent
         *   fallback to `jitpack` would publish to the wrong channel.
         */
        fun parse(raw: String?): PublicationChannel {
            val value = raw?.trim()?.lowercase()
            if (value.isNullOrEmpty()) return DEFAULT
            return entries.firstOrNull { it.id == value }
                ?: throw IllegalArgumentException(
                    "Unknown publication channel '$raw'. " +
                        "Expected 'central' or 'jitpack' (-P$PROPERTY=central|jitpack).",
                )
        }
    }
}
