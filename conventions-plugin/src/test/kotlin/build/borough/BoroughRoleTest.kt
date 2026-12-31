package build.borough

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * CNV-27 — fixtures of the borough facade role mapping.
 */
class BoroughRoleTest {

    @Test
    fun `plugin id derives from the role id`() {
        assertEquals("education.cccp.build.borough.plugin", BoroughFacade.pluginId(BoroughRole.PLUGIN))
        assertEquals("education.cccp.build.borough.library", BoroughFacade.pluginId(BoroughRole.LIBRARY))
    }

    @Test
    fun `library role composes exactly the library conventions`() {
        assertEquals(
            listOf(
                "education.cccp.build.library",
                "education.cccp.build.quality",
                "education.cccp.build.lint",
                "education.cccp.build.kover",
            ),
            BoroughRole.LIBRARY.conventionPluginIds,
        )
    }

    @Test
    fun `plugin role composes exactly the plugin conventions`() {
        assertEquals(
            listOf(
                "education.cccp.build.gradle-plugin",
                "education.cccp.build.publishing",
                "education.cccp.build.quality",
                "education.cccp.build.lint",
                "education.cccp.build.kover",
                "education.cccp.build.hygiene",
            ),
            BoroughRole.PLUGIN.conventionPluginIds,
        )
    }

    @Test
    fun `opt-in conventions are never part of a facade preset`() {
        val optIns =
            setOf(
                "education.cccp.build.jdbc",
                "education.cccp.build.smoke",
                "education.cccp.build.cucumber",
                "education.cccp.build.functional-test",
                "education.cccp.build.sources",
                "education.cccp.build.logback-exclusion",
            )

        BoroughRole.entries.forEach { role ->
            val overlap = role.conventionPluginIds.intersect(optIns)
            assertTrue(overlap.isEmpty(), "Unexpected opt-in in ${role.id}: $overlap")
        }
    }

    @Test
    fun `convention ids are unique per role and stay in the conventions namespace`() {
        BoroughRole.entries.forEach { role ->
            assertEquals(
                role.conventionPluginIds.size,
                role.conventionPluginIds.distinct().size,
                "Duplicate convention id in ${role.id}",
            )
            role.conventionPluginIds.forEach { id ->
                assertTrue(id.startsWith("education.cccp.build."), "Unexpected id: $id")
            }
        }
    }

    @Test
    fun `a role conflicts only with the other role`() {
        assertTrue(BoroughRole.PLUGIN.conflictsWith(BoroughRole.LIBRARY))
        assertTrue(BoroughRole.LIBRARY.conflictsWith(BoroughRole.PLUGIN))
        assertFalse(BoroughRole.PLUGIN.conflictsWith(BoroughRole.PLUGIN))
        assertFalse(BoroughRole.LIBRARY.conflictsWith(BoroughRole.LIBRARY))
    }
}
