package build.workspace

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WorkspaceProfileTest {

    @Test
    fun `parse accepts the three profile ids case insensitively and trimmed`() {
        assertEquals(WorkspaceProfile.LOCAL, WorkspaceProfile.parse("local"))
        assertEquals(WorkspaceProfile.CI, WorkspaceProfile.parse("  CI "))
        assertEquals(WorkspaceProfile.RELEASE, WorkspaceProfile.parse("Release"))
    }

    @Test
    fun `parse defaults to local for an absent or blank value`() {
        assertEquals(WorkspaceProfile.LOCAL, WorkspaceProfile.parse(null))
        assertEquals(WorkspaceProfile.LOCAL, WorkspaceProfile.parse(""))
        assertEquals(WorkspaceProfile.LOCAL, WorkspaceProfile.parse("   "))
        assertEquals(WorkspaceProfile.LOCAL, WorkspaceProfile.DEFAULT)
    }

    @Test
    fun `parse rejects an unknown profile with an actionable message`() {
        val error =
            assertFailsWith<IllegalArgumentException> {
                WorkspaceProfile.parse("staging")
            }

        assertTrue(error.message!!.contains("Unknown workspace profile 'staging'"), error.message)
        assertTrue(error.message!!.contains("workspace.profile"), error.message)
        assertTrue(error.message!!.contains("local"), error.message)
        assertTrue(error.message!!.contains("ci"), error.message)
        assertTrue(error.message!!.contains("release"), error.message)
    }

    @Test
    fun `resolve prefers the property then the environment then the legacy release mode`() {
        assertEquals(WorkspaceProfile.CI, WorkspaceProfile.resolve("ci", "release"))
        assertEquals(WorkspaceProfile.CI, WorkspaceProfile.resolve(null, "ci"))
        assertEquals(WorkspaceProfile.CI, WorkspaceProfile.resolve("  ", "ci"))
        assertEquals(WorkspaceProfile.RELEASE, WorkspaceProfile.resolve(null, null, "release"))
        assertEquals(WorkspaceProfile.RELEASE, WorkspaceProfile.resolve(null, "   ", " release "))
        assertEquals(WorkspaceProfile.LOCAL, WorkspaceProfile.resolve(null, null))
        assertEquals(WorkspaceProfile.LOCAL, WorkspaceProfile.resolve(null, null, "integration"))
        assertEquals(WorkspaceProfile.LOCAL, WorkspaceProfile.resolve(null, null, "artifact"))
    }

    @Test
    fun `resolve rejects an unknown environment profile`() {
        assertFailsWith<IllegalArgumentException> {
            WorkspaceProfile.resolve(null, "nope")
        }
    }

    @Test
    fun `source profiles map to integration and never publish`() {
        listOf(WorkspaceProfile.LOCAL, WorkspaceProfile.CI).forEach { profile ->
            assertEquals(WorkspaceProfile.MODE_INTEGRATION, profile.workspaceMode)
            assertTrue(profile.isSource, profile.id)
            assertFalse(profile.allowsPublication, profile.id)
            assertTrue(profile.sourceConventionsAllowed, profile.id)
        }
        assertFalse(WorkspaceProfile.LOCAL.requiresMaterializedSources)
        assertTrue(WorkspaceProfile.CI.requiresMaterializedSources)
    }

    @Test
    fun `release profile maps to release mode and is the only publisher`() {
        assertEquals(WorkspaceProfile.MODE_RELEASE, WorkspaceProfile.RELEASE.workspaceMode)
        assertFalse(WorkspaceProfile.RELEASE.isSource)
        assertTrue(WorkspaceProfile.RELEASE.allowsPublication)
        assertFalse(WorkspaceProfile.RELEASE.sourceConventionsAllowed)
        assertFalse(WorkspaceProfile.RELEASE.requiresMaterializedSources)
    }
}
