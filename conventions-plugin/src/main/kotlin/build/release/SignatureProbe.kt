package build.release

/**
 * GBL-028 US-4 — the served signature must be **valid** and **ours**.
 *
 * Propagation proves the `.asc` exists; it does not prove the signature
 * verifies or that the signing key is the one we trust. This object turns the
 * `gpg --status-fd` machine output into a verdict against a **pinned**
 * fingerprint (a signature check without a pin proves nothing: anyone can sign).
 *
 * Pure: the process lives in the task/adapter, never here.
 */
object SignatureProbe {

    enum class Kind { VALID, BAD, MISSING_KEY, EXPIRED, REVOKED, UNKNOWN }

    data class Report(
        val kind: Kind,
        val signingFingerprint: String? = null,
        val primaryFingerprint: String? = null,
        val detail: String = "",
    )

    private const val STATUS = "[GNUPG:] "

    /**
     * `gpg --status-fd 1 --verify` output → the decisive status.
     *
     * Precedence: a hard failure (bad/expired/revoked) always wins over a
     * `VALIDSIG`, then a missing key, then an unknown outcome. GnuPG prints one
     * decisive line per key it tried; the last one wins inside a rank.
     */
    fun parseStatus(text: String): Report {
        var report = Report(Kind.UNKNOWN)
        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (!line.startsWith(STATUS)) return@forEach
            val payload = line.removePrefix(STATUS)
            val keyword = payload.substringBefore(' ')
            val rest = payload.removePrefix(keyword).trim()
            val fields = rest.split(Regex("\\s+")).filter { it.isNotEmpty() }
            val candidate =
                when (keyword) {
                    "VALIDSIG" ->
                        Report(
                            Kind.VALID,
                            signingFingerprint = fields.firstOrNull(),
                            primaryFingerprint = fields.lastOrNull(),
                            detail = rest,
                        )
                    "BADSIG" -> Report(Kind.BAD, detail = rest)
                    "NO_PUBKEY" -> Report(Kind.MISSING_KEY, detail = rest)
                    "ERRSIG" -> Report(Kind.UNKNOWN, detail = rest)
                    "EXPKEYSIG" -> Report(Kind.EXPIRED, detail = rest)
                    "REVKEYSIG" -> Report(Kind.REVOKED, detail = rest)
                    else -> return@forEach
                }
            if (rank(candidate.kind) >= rank(report.kind)) report = candidate
        }
        return report
    }

    private fun rank(kind: Kind): Int =
        when (kind) {
            Kind.UNKNOWN -> 0
            Kind.VALID -> 1
            Kind.MISSING_KEY -> 2
            Kind.EXPIRED -> 3
            Kind.REVOKED -> 4
            Kind.BAD -> 5
        }

    /** `null` when the signature is valid **and** made by the pinned key. */
    fun verdict(
        report: Report,
        pinned: String,
    ): String? {
        val pin = pinned.trim()
        if (pin.isEmpty()) return "no pinned signing key (-Pworkspace.signingKey): a signature without a pin proves nothing"
        return when (report.kind) {
            Kind.UNKNOWN -> "no decisive gpg status (${report.detail.ifBlank { "gpg missing or unreadable output" }})"
            Kind.BAD -> "the signature is invalid (${report.detail})"
            Kind.MISSING_KEY -> "the signing key is not in the keyring (${report.detail})"
            Kind.EXPIRED -> "the signing key has expired (${report.detail})"
            Kind.REVOKED -> "the signing key has been revoked (${report.detail})"
            Kind.VALID -> {
                val signed = report.signingFingerprint.orEmpty()
                val primary = report.primaryFingerprint.orEmpty()
                if (signed.equals(pin, ignoreCase = true) || primary.equals(pin, ignoreCase = true)) {
                    null
                } else {
                    "signed by ${signed.ifBlank { primary }}, pinned key is $pin"
                }
            }
        }
    }

    /** The port the task consumes; the process-based adapter is [GpgSignatureVerifier]. */
    fun interface SignatureVerifier {
        /** Runs the verification and returns the raw `gpg --status-fd` output. */
        fun status(
            artifact: java.io.File,
            signature: java.io.File,
        ): String
    }
}
