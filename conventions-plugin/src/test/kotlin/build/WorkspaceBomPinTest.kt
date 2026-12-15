package build

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WorkspaceBomPinTest {

    @Test
    fun `normalize strips an optional tag prefix`() {
        assertEquals("0.0.227", WorkspaceBomPin.normalize("v0.0.227"))
        assertEquals("0.0.227", WorkspaceBomPin.normalize("V0.0.227"))
        assertEquals("0.0.227", WorkspaceBomPin.normalize(" 0.0.227 "))
    }

    @Test
    fun `compare is numeric per segment, not lexical`() {
        assertTrue(WorkspaceBomPin.compare("0.0.99", "0.0.100") < 0)
        assertTrue(WorkspaceBomPin.compare("0.0.227", "0.0.176") > 0)
        assertEquals(0, WorkspaceBomPin.compare("0.1", "0.1.0"))
        assertEquals(0, WorkspaceBomPin.compare("v0.0.227", "0.0.227"))
    }

    @Test
    fun `isOutdated only when the pin is strictly older`() {
        assertTrue(WorkspaceBomPin.isOutdated("0.0.176", "0.0.227"))
        assertFalse(WorkspaceBomPin.isOutdated("0.0.227", "0.0.227"))
        assertFalse(WorkspaceBomPin.isOutdated("0.0.228", "0.0.227"))
    }

    @Test
    fun `latestFromMetadata prefers release`() {
        val xml =
            """
            <metadata>
              <versioning>
                <latest>0.0.230</latest>
                <release>0.0.227</release>
                <versions>
                  <version>0.0.176</version>
                  <version>0.0.227</version>
                </versions>
              </versioning>
            </metadata>
            """.trimIndent()
        assertEquals("0.0.227", WorkspaceBomPin.latestFromMetadata(xml))
    }

    @Test
    fun `latestFromMetadata falls back to the maximum version`() {
        val xml =
            """
            <metadata>
              <versioning>
                <versions>
                  <version>0.0.99</version>
                  <version>0.0.100</version>
                  <version>v0.0.98</version>
                </versions>
              </versioning>
            </metadata>
            """.trimIndent()
        assertEquals("0.0.100", WorkspaceBomPin.latestFromMetadata(xml))
    }

    @Test
    fun `latestFromMetadata returns null when no version is present`() {
        assertNull(WorkspaceBomPin.latestFromMetadata("<metadata></metadata>"))
    }
}
