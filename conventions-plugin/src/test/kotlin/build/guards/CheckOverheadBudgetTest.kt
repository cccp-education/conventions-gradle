package build.guards

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CheckOverheadBudgetTest {

    @Test
    fun `total sums the guard durations`() {
        val verdict =
            CheckOverheadBudget.evaluate(
                mapOf("verifyActionsPinned" to 1200L, "verifyChangelogEntry" to 800L),
            )

        assertEquals(2000L, verdict.totalMs)
        assertEquals(CheckOverheadBudget.MAX_OVERHEAD_MS, verdict.budgetMs)
        assertTrue(verdict.ok)
    }

    @Test
    fun `total equal to the budget is accepted`() {
        val verdict = CheckOverheadBudget.evaluate(mapOf("verifyX" to 5000L))

        assertTrue(verdict.ok)
    }

    @Test
    fun `total above the budget fails`() {
        val verdict = CheckOverheadBudget.evaluate(mapOf("verifyX" to 5001L))

        assertFalse(verdict.ok)
        assertTrue(verdict.render().contains("EXCEEDED"))
    }

    @Test
    fun `negative durations are clamped to zero`() {
        val verdict = CheckOverheadBudget.evaluate(mapOf("verifyX" to -10L))

        assertEquals(0L, verdict.totalMs)
        assertTrue(verdict.ok)
    }

    @Test
    fun `render lists tasks sorted by name`() {
        val verdict =
            CheckOverheadBudget.evaluate(
                mapOf("verifyZ" to 10L, "verifyA" to 20L),
            )

        assertTrue(verdict.render().contains("verifyA=20ms, verifyZ=10ms"), verdict.render())
    }
}
