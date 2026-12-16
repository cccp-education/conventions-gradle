package build

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * GBL-019 US-1 — `verifySmokeCoverage` turns a forgotten smoke into a build
 * error. The scan is textual and local to the consuming project (never another
 * repository's tree, the D5-RACE lesson).
 */
class SmokeCoverageTest {

    private val sources =
        mapOf(
            "DemoSmokeTest.kt" to
                """
                package demo
                import org.junit.jupiter.api.Test
                import org.junit.jupiter.api.Tag
                class DemoSmokeTest {
                    @Test @Tag("smoke") fun `produces a usable pdf`() = Unit
                }
                """.trimIndent(),
        )

    @Test
    fun `finds a tagged test`() {
        assertNull(SmokeCoverage.evaluate(sources, "smoke"))
    }

    @Test
    fun `finds a tagged test with a named value`() {
        val named = mapOf("X.kt" to """class X { @Tag(value = "smoke") fun smoke() = Unit }""")

        assertNull(SmokeCoverage.evaluate(named, "smoke"))
    }

    @Test
    fun `reports a missing tagged test`() {
        val finding = SmokeCoverage.evaluate(mapOf("Plain.kt" to "class Plain"), "smoke")

        assertNotNull(finding)
        assertEquals(SmokeCoverage.Finding.Rule.NO_SMOKE_TEST, finding?.rule)
        assertEquals("Plain.kt", finding?.source)
    }

    @Test
    fun `does not accept another tag`() {
        val finding =
            SmokeCoverage.evaluate(mapOf("X.kt" to """class X { @Tag("integration") fun x() = Unit }"""), "smoke")

        assertNotNull(finding)
    }

    @Test
    fun `reports an empty source set`() {
        assertNotNull(SmokeCoverage.evaluate(emptyMap(), "smoke"))
    }

    @Test
    fun `does not match a tag inside a comment`() {
        val finding =
            SmokeCoverage.evaluate(mapOf("X.kt" to "// @Tag(\"smoke\")\nclass X"), "smoke")

        assertNotNull(finding, "a commented tag must not satisfy the coverage guard")
    }
}
