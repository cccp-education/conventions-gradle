package build.workspace

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** GBL-020 D20.5 — the loop sample (duration, closure size, lock size). */
class WorkspaceLoopReportTest {

    private val affected =
        """
        {
          "version": 1,
          "affected": ["codex-plugin"],
          "closure": ["codex-plugin", "codebase-plugin"],
          "edges": []
        }
        """.trimIndent()

    private val lock = "version: 1\nartifacts:\n  codex-plugin:\n    ref: ${"a".repeat(40)}\n"

    @Test
    fun `duration is the end minus the start`() {
        val sample = WorkspaceLoopReport.sample(1_000, 4_250, affected, lock)

        assertEquals(3_250, sample.verifyMillis)
        assertEquals(2, sample.includes)
        assertEquals(1, sample.locked)
    }

    @Test
    fun `a missing timestamp is reported as null, never invented`() {
        val sample = WorkspaceLoopReport.sample(null, 4_250, null, null)

        assertEquals(null, sample.verifyMillis)
        assertEquals(0, sample.includes)
        assertEquals(0, sample.locked)
        assertTrue(WorkspaceLoopReport.render(sample, "2026-12-17T00:00:00Z").contains("\"verifyMillis\": null"))
    }
}
