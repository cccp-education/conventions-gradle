package build.workspace

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WorkspaceCatalogCoordinatesTest {

    @Test
    fun `absent or jitpack channel is normalised`() {
        assertEquals("central", WorkspaceCatalogCoordinates.normalizeChannel(null))
        assertEquals("central", WorkspaceCatalogCoordinates.normalizeChannel("central"))
        assertEquals("jitpack", WorkspaceCatalogCoordinates.normalizeChannel("jitpack"))
        assertTrue(WorkspaceCatalogCoordinates.isJitpack("jitpack"))
        assertFalse(WorkspaceCatalogCoordinates.isJitpack(null))
    }

    @Test
    fun `central catalog notation uses the education cccp coordinates`() {
        assertEquals(
            "education.cccp:workspace-catalog:0.0.267",
            WorkspaceCatalogCoordinates.catalogNotation("central", "0.0.267"),
        )
    }

    @Test
    fun `jitpack catalog notation is prefixed with v by default and can be overridden`() {
        assertEquals(
            "com.github.cccp-education.workspace-bom:workspace-catalog:v0.0.267",
            WorkspaceCatalogCoordinates.catalogNotation("jitpack", "0.0.267"),
        )
        assertEquals(
            "com.github.cccp-education.workspace-bom:workspace-catalog:v0.0.267",
            WorkspaceCatalogCoordinates.catalogNotation("jitpack", "0.0.267", "v0.0.267"),
        )
    }

    @Test
    fun `central workspace bom notation uses the education cccp coordinates`() {
        assertEquals(
            "education.cccp:workspace-bom:0.0.278",
            WorkspaceCatalogCoordinates.workspaceBomNotation("central", "0.0.278"),
        )
        assertEquals(
            "education.cccp:workspace-bom:0.0.278",
            WorkspaceCatalogCoordinates.workspaceBomNotation(null, "0.0.278"),
        )
    }

    @Test
    fun `jitpack workspace bom notation keeps the plain version unless overridden`() {
        assertEquals(
            "com.github.cccp-education.workspace-bom:workspace-bom:0.0.278",
            WorkspaceCatalogCoordinates.workspaceBomNotation("jitpack", "0.0.278"),
        )
        assertEquals(
            "com.github.cccp-education.workspace-bom:workspace-bom:v0.0.278",
            WorkspaceCatalogCoordinates.workspaceBomNotation("jitpack", "0.0.278", "v0.0.278"),
        )
    }

    @Test
    fun `jitpack conventions shim targets the relabelled module`() {
        assertEquals(
            "com.github.cccp-education.conventions-gradle:conventions-plugin:0.0.56",
            WorkspaceCatalogCoordinates.jitpackConventionsModule("0.0.56"),
        )
    }

    @Test
    fun `conventions plugin ids are recognised`() {
        assertTrue(WorkspaceCatalogCoordinates.isConventionsPluginId("education.cccp.build.gradle-plugin"))
        assertFalse(WorkspaceCatalogCoordinates.isConventionsPluginId("com.gradleup.nmcp.settings"))
    }
}
