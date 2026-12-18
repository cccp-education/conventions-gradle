package build.workspace

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** GBL-022 D22.7 — the agent proposes, the pilot decides. */
class WorkspaceProposalTest {

    @Test
    fun `the proposal lists current and next versions, surface unknown by default`() {
        val lines = WorkspaceProposal.build(mapOf("b" to "0.0.2", "a" to "v0.0.4"))

        assertEquals(listOf("a", "b"), lines.map { it.alias })
        assertEquals("0.0.4", lines.first().current)
        assertEquals("0.0.5", lines.first().next)
        assertEquals("unknown", lines.first().surface)
    }

    @Test
    fun `the proposal never claims a bump and names the decision`() {
        val rendered = WorkspaceProposal.render(WorkspaceProposal.build(mapOf("a" to "0.0.1")), "surface")

        assertTrue(rendered.contains("nothing has been bumped or published"), rendered)
        assertTrue(rendered.contains("the pilot decides"), rendered)
        assertTrue(rendered.contains("confirmBump=true"), rendered)
        assertTrue(rendered.contains("| a | 0.0.1 | 0.0.2 | unknown |"), rendered)
    }

    @Test
    fun `the bump is refused without the pilot confirmation`() {
        assertNull(WorkspaceProposal.bumpRefusal(true))
        assertTrue(WorkspaceProposal.bumpRefusal(false)!!.contains("No agent may decide a bump"))
    }
}
