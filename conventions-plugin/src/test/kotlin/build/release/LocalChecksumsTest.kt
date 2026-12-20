package build.release

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** GBL-028 US-3 — the local artefact map and the local ↔ served comparison. */
class LocalChecksumsTest {

    private val hex = "a".repeat(64)
    private val other = "b".repeat(64)

    private val artifact =
        LocalChecksums.Artifact(
            alias = "conventions-plugin",
            coordinate = "education.cccp.build:conventions-plugin:0.0.50",
            files =
                listOf(
                    LocalChecksums.FileHash("conventions-plugin-0.0.50.pom", hex),
                    LocalChecksums.FileHash("conventions-plugin-0.0.50.jar", other),
                ),
        )

    @Test
    fun `sha256 matches the reference vector`() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            LocalChecksums.sha256("abc".toByteArray()),
        )
    }

    @Test
    fun `the contract covers pom, module and jar`() {
        assertEquals(listOf(".pom", ".module", ".jar"), LocalChecksums.EXTENSIONS)
    }

    @Test
    fun `render and parse round-trip the publisher map`() {
        val text = LocalChecksums.render(listOf(artifact))

        val parsed = LocalChecksums.parse(text)

        assertEquals(listOf(artifact.copy(files = artifact.files.sortedBy { it.file })), parsed)
    }

    @Test
    fun `the served checksum is read from the central or the bare form`() {
        assertEquals(hex, LocalChecksums.servedHash("$hex  conventions-plugin-0.0.50.jar"))
        assertEquals(hex, LocalChecksums.servedHash("${hex.uppercase()}\n"))
        assertNull(LocalChecksums.servedHash("not-a-checksum"))
    }

    @Test
    fun `a matching file has no finding`() {
        assertNull(LocalChecksums.verdict(artifact.files.first(), 200, "$hex  conventions-plugin-0.0.50.pom"))
    }

    @Test
    fun `a mismatch names both sides`() {
        val finding = LocalChecksums.verdict(artifact.files.first(), 200, "$other  conventions-plugin-0.0.50.pom")

        assertTrue(finding!!.contains("served $other"), finding)
        assertTrue(finding.contains("built $hex"), finding)
    }

    @Test
    fun `a missing or unreadable served checksum is a finding`() {
        assertTrue(LocalChecksums.verdict(artifact.files.first(), 404, null)!!.contains("answered 404"))
        assertTrue(LocalChecksums.verdict(artifact.files.first(), 200, "garbage")!!.contains("unreadable"))
    }

    @Test
    fun `verify reports every unmatched file, sorted and alias-scoped`() {
        val served =
            mapOf(
                LocalChecksums.key(artifact, artifact.files[0]) to (200 to "$hex  pom"),
                LocalChecksums.key(artifact, artifact.files[1]) to (200 to "$hex  jar"),
            )

        val findings = LocalChecksums.verify(listOf(artifact), served)

        assertEquals(1, findings.size)
        assertTrue(findings.single().startsWith("conventions-plugin: conventions-plugin-0.0.50.jar"), findings.toString())
    }

    @Test
    fun `a file absent from the probe is served-status zero`() {
        val findings = LocalChecksums.verify(listOf(artifact), emptyMap())

        assertEquals(2, findings.size)
        assertTrue(findings.all { it.contains("answered 0") }, findings.toString())
    }
}
