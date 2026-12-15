package build

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WorkspaceBomPropagationTest {

    @Test
    fun `rewrites a stale pin and leaves the rest untouched`() {
        val content = "org.gradle.configuration-cache=true\nworkspaceCatalogVersion=0.0.176\n"
        val rewrite = WorkspaceBomPropagation.rewrite(content, "0.0.227")
        assertTrue(rewrite.hadPin)
        assertTrue(rewrite.changed)
        assertEquals("org.gradle.configuration-cache=true\nworkspaceCatalogVersion=0.0.227\n", rewrite.content)
    }

    @Test
    fun `a pin already at the target is a byte-identical no-op`() {
        val content = "workspaceCatalogVersion=0.0.227\n"
        val rewrite = WorkspaceBomPropagation.rewrite(content, "0.0.227")
        assertTrue(rewrite.hadPin)
        assertFalse(rewrite.changed)
        assertEquals(content, rewrite.content)
    }

    @Test
    fun `spaces around the equals sign are preserved`() {
        val content = "workspaceCatalogVersion = 0.0.100\n"
        val rewrite = WorkspaceBomPropagation.rewrite(content, "0.0.227")
        assertTrue(rewrite.changed)
        assertEquals("workspaceCatalogVersion = 0.0.227\n", rewrite.content)
    }

    @Test
    fun `a build without the pin is not touched and reported as unmigrated`() {
        val content = "\"education.cccp:workspace-catalog:0.0.176\"\n"
        val rewrite = WorkspaceBomPropagation.rewrite(content, "0.0.227")
        assertFalse(rewrite.hadPin)
        assertFalse(rewrite.changed)
        assertTrue(rewrite.looksUnmigrated())
    }

    @Test
    fun `a build with neither pin nor literal is untouched and not flagged`() {
        val content = "org.gradle.configuration-cache=true\n"
        val rewrite = WorkspaceBomPropagation.rewrite(content, "0.0.227")
        assertFalse(rewrite.hadPin)
        assertFalse(rewrite.changed)
        assertFalse(rewrite.looksUnmigrated())
    }
}
