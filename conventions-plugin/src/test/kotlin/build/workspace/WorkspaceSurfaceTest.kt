package build.workspace

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** GBL-017 US-4 — the consumer-surface guard (D10). */
class WorkspaceSurfaceTest {

    private val published = "education.cccp:codex-plugin\ntask:generateCapsule\n"

    @Test
    fun `an unchanged surface with the same version is fine`() {
        assertTrue(WorkspaceSurface.compare(published, published, "0.0.12", "0.0.12").ok)
    }

    @Test
    fun `a changed surface without a bump fails`() {
        val verdict = WorkspaceSurface.compare(published, published + "task:ingest\n", "0.0.12", "0.0.12")

        assertFalse(verdict.ok)
        assertTrue(verdict.findings.single().contains("surface added: task:ingest"), verdict.findings.toString())
    }

    @Test
    fun `a changed surface with a bump is fine`() {
        assertTrue(WorkspaceSurface.compare(published, published + "task:ingest\n", "0.0.12", "0.0.13").ok)
    }

    @Test
    fun `a bump with an unchanged surface warns`() {
        val verdict = WorkspaceSurface.compare(published, published, "0.0.12", "0.0.13")

        assertTrue(verdict.ok)
        assertTrue(verdict.warnings.single().contains("unchanged surface"), verdict.warnings.toString())
    }
}
