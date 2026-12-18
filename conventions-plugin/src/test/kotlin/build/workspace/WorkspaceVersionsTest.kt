package build.workspace

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** GBL-022 D22 — the version is published state: next (read), bump (write), pinned (guard). */
class WorkspaceVersionsTest {

    private val toml =
        """
        [versions]
        # comment kept
        workspace-bom = "0.0.247"
        conventions-plugin = "0.0.48"
        youtube-auth-plugin = "v0.0.4"
        kotlin = "2.5.0"

        [libraries]
        a = { module = "education.cccp:a", version.ref = "workspace-bom" }
        """.trimIndent() + "\n"

    @Test
    fun `the next patch keeps the prefix and refuses non x y z`() {
        assertEquals("0.0.48", WorkspaceVersions.nextPatch("0.0.47"))
        assertEquals("v0.0.5", WorkspaceVersions.nextPatch("v0.0.4"))
        assertNull(WorkspaceVersions.nextPatch("1.2"))
        assertNull(WorkspaceVersions.nextPatch("abc"))
    }

    @Test
    fun `an explicit target wins over the next patch and keeps the prefix`() {
        assertEquals("0.0.6", WorkspaceVersions.resolveTarget("0.0.4", "0.0.6"))
        assertEquals("v0.0.6", WorkspaceVersions.resolveTarget("v0.0.4", "0.0.6"))
        assertEquals("v0.0.6", WorkspaceVersions.resolveTarget("v0.0.4", "v0.0.6"))
        assertEquals("0.0.5", WorkspaceVersions.resolveTarget("0.0.4", null))
        assertNull(WorkspaceVersions.resolveTarget("0.0.4", "0.6"))
        assertNull(WorkspaceVersions.resolveTarget("0.0.4", "abc"))
    }

    @Test
    fun `a bump touches only the versions block and keeps the prefix`() {
        val bumped =
            WorkspaceVersions.bump(
                toml,
                mapOf("workspace-bom" to "0.0.248", "youtube-auth-plugin" to "v0.0.5"),
            )

        assertTrue(bumped.contains("# comment kept"), bumped)
        assertTrue(bumped.contains("workspace-bom = \"0.0.248\""), bumped)
        assertTrue(bumped.contains("youtube-auth-plugin = \"v0.0.5\""), bumped)
        assertTrue(bumped.contains("conventions-plugin = \"0.0.48\""), bumped)
        assertTrue(bumped.contains("[libraries]"), bumped)
        assertTrue(bumped.contains("version.ref = \"workspace-bom\""), bumped)
    }

    @Test
    fun `pending round-trips`() {
        val pending =
            WorkspaceVersions.Pending(
                reason = "surface change",
                artifacts = mapOf("workspace-bom" to ("0.0.247" to "0.0.248")),
            )

        val parsed = WorkspaceVersions.parsePending(WorkspaceVersions.renderPending(pending))

        assertEquals("surface change", parsed.reason)
        assertEquals(mapOf("workspace-bom" to "0.0.248"), parsed.toVersions())
    }

    @Test
    fun `without a lock the guard is inactive`() {
        assertEquals(
            emptyList<String>(),
            WorkspaceVersions.verifyPinned(mapOf("a" to "0.0.2"), null, emptyMap()),
        )
    }

    @Test
    fun `an undeclared bump is a finding, a declared one is accepted`() {
        val current = mapOf("a" to "0.0.2", "b" to "0.0.1")
        val locked = mapOf("a" to "0.0.1", "b" to "0.0.1")

        val undeclared = WorkspaceVersions.verifyPinned(current, locked, emptyMap())
        assertTrue(undeclared.single().contains("'a' is 0.0.2"), undeclared.toString())

        assertEquals(emptyList<String>(), WorkspaceVersions.verifyPinned(current, locked, mapOf("a" to "0.0.2")))
    }

    @Test
    fun `a stale pending entry is a finding`() {
        val findings = WorkspaceVersions.verifyPinned(mapOf("a" to "0.0.3"), mapOf("a" to "0.0.3"), mapOf("a" to "0.0.2"))

        assertTrue(findings.single().contains("stale pending"), findings.toString())
    }
}
