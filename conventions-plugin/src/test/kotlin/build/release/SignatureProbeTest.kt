package build.release

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** GBL-028 US-4 — pinned-key signature verdicts from `gpg --status-fd`. */
class SignatureProbeTest {

    private val signing = "1".repeat(40)
    private val primary = "2".repeat(40)

    private fun valid() =
        "[GNUPG:] NEWSIG\n" +
            "[GNUPG:] KEY_CONSIDERED $primary 0\n" +
            "[GNUPG:] SIG_ID abc 2026-12-20 1766000000\n" +
            "[GNUPG:] VALIDSIG $signing 2026-12-20 1766000000 0 4 0 1 10 00 $primary\n" +
            "[GNUPG:] TRUST_ULTIMATE 0 pgp\n"

    @Test
    fun `a valid signature yields both fingerprints`() {
        val report = SignatureProbe.parseStatus(valid())

        assertEquals(SignatureProbe.Kind.VALID, report.kind)
        assertEquals(signing, report.signingFingerprint)
        assertEquals(primary, report.primaryFingerprint)
    }

    @Test
    fun `the pinned signing key accepted and a foreign key refused`() {
        assertNull(SignatureProbe.verdict(SignatureProbe.parseStatus(valid()), signing))
        assertNull(SignatureProbe.verdict(SignatureProbe.parseStatus(valid()), primary))

        val foreign = SignatureProbe.verdict(SignatureProbe.parseStatus(valid()), "3".repeat(40))
        assertTrue(foreign!!.contains("signed by $signing"), foreign)
        assertTrue(foreign.contains("pinned key is ${"3".repeat(40)}"), foreign)
    }

    @Test
    fun `a bad, missing, expired or revoked key is a finding`() {
        assertTrue(SignatureProbe.verdict(SignatureProbe.parseStatus("[GNUPG:] BADSIG ABC name"), signing)!!.contains("invalid"))
        assertTrue(
            SignatureProbe.verdict(SignatureProbe.parseStatus("[GNUPG:] NO_PUBKEY ABCD"), signing)!!
                .contains("not in the keyring"),
        )
        assertTrue(SignatureProbe.verdict(SignatureProbe.parseStatus("[GNUPG:] EXPKEYSIG ABC"), signing)!!.contains("expired"))
        assertTrue(SignatureProbe.verdict(SignatureProbe.parseStatus("[GNUPG:] REVKEYSIG ABC"), signing)!!.contains("revoked"))
    }

    @Test
    fun `a hard failure wins over a valid line`() {
        val report = SignatureProbe.parseStatus(valid() + "[GNUPG:] BADSIG ABCD name\n")

        assertEquals(SignatureProbe.Kind.BAD, report.kind)
    }

    @Test
    fun `an empty status is unknown`() {
        assertEquals(SignatureProbe.Kind.UNKNOWN, SignatureProbe.parseStatus("").kind)
        assertTrue(SignatureProbe.verdict(SignatureProbe.parseStatus(""), signing)!!.contains("no decisive gpg status"))
    }

    @Test
    fun `an absent pin refuses the check`() {
        val finding = SignatureProbe.verdict(SignatureProbe.parseStatus(valid()), "  ")

        assertTrue(finding!!.contains("no pinned signing key"), finding)
    }
}
