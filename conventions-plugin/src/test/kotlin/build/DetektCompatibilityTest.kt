package build

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** CNV-15.2 / detekt 2.x — the detekt JVM policy is pure and unit-tested. */
class DetektCompatibilityTest {

    @Test
    fun `java 17 is the inclusive lower bound`() {
        assertTrue(DetektCompatibility.supports("17"))
        assertTrue(DetektCompatibility.supports("17.0.9"))
    }

    @Test
    fun `java 16 is not supported`() {
        assertFalse(DetektCompatibility.supports("16"))
        assertFalse(DetektCompatibility.supports("16.0.2"))
    }

    @Test
    fun `modern java versions are supported`() {
        assertTrue(DetektCompatibility.supports("21.0.1"))
        assertTrue(DetektCompatibility.supports("22.0.2"))
        assertTrue(DetektCompatibility.supports("25.0.5"))
        assertTrue(DetektCompatibility.supports("26"))
    }

    @Test
    fun `legacy java 1_8 is not supported`() {
        assertFalse(DetektCompatibility.supports("1.8.0_402"))
    }

    @Test
    fun `an unparsable version is not supported`() {
        assertFalse(DetektCompatibility.supports("unknown"))
        assertFalse(DetektCompatibility.supports(""))
    }

    @Test
    fun `diagnostic names the lower bound and the current version`() {
        assertEquals(
            "detekt 2.x requires JVM >= 17 (current: 25.0.5) — skipped.",
            DetektCompatibility.diagnostic("25.0.5")
        )
    }
}
