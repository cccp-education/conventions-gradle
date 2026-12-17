package build.catalogue

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * GBL-014-3 — the JitPack → Central catalogue projection, moved from
 * `workspace-bom/buildSrc` to the plugin (S-428: no buildSrc).
 */
class CatalogueProjectionTest {

    private val jitpack =
        """
        [versions]
        workspace-bom = "v0.0.234"
        codex-plugin = "v0.0.12"
        kotlin = "2.5.0"

        [libraries]
        agent-contracts = { module = "com.github.cccp-education.workspace-bom:agent-contracts", version.ref = "agent-contracts" }
        conventions = { module = "com.github.cccp-education.conventions-gradle:conventions-plugin", version.ref = "conventions-plugin" }
        video-kernel = { module = "com.github.cccp-education:video-kernel-gradle", version.ref = "video-kernel" }
        kotlin-stdlib = { module = "org.jetbrains.kotlin:kotlin-stdlib", version.ref = "kotlin" }

        [plugins]
        codex = { id = "education.cccp.codex", version.ref = "codex-plugin" }
        """.trimIndent() + "\n"

    @Test
    fun `projects the central coordinates and strips the tag prefix`() {
        val central = CatalogueProjection.project(jitpack)

        assertTrue(central.contains("workspace-bom = \"0.0.234\""), central)
        assertTrue(central.contains("module = \"education.cccp:agent-contracts\""), central)
        assertTrue(central.contains("module = \"education.cccp.build:conventions-plugin\""), central)
        assertTrue(central.contains("module = \"education.cccp:video-kernel\""), central)
        assertTrue(central.contains("module = \"org.jetbrains.kotlin:kotlin-stdlib\""), central)
        assertTrue(central.contains("[plugins]"), central)
    }

    @Test
    fun `reads the versions block as a map`() {
        val versions = CatalogueProjection.versions(CatalogueProjection.project(jitpack))

        assertEquals("0.0.234", versions["workspace-bom"])
        assertEquals("2.5.0", versions["kotlin"])
        assertEquals(3, versions.size)
    }

    @Test
    fun `projection is idempotent on a central catalogue`() {
        val central = CatalogueProjection.project(jitpack)

        assertEquals(central, CatalogueProjection.project(central))
    }

    @Test
    fun `a coherent pair has no findings`() {
        assertEquals(emptyList<String>(), CatalogueProjection.findings(jitpack, CatalogueProjection.project(jitpack)))
    }

    @Test
    fun `drift and coordinate mixing are findings`() {
        val central = CatalogueProjection.project(jitpack)

        assertTrue(CatalogueProjection.findings(jitpack, central.replace("0.0.234", "0.0.233"))
            .any { it.contains("drifts") })

        val leaked = jitpack.replace(
            "module = \"com.github.cccp-education:video-kernel-gradle\"",
            "module = \"education.cccp:video-kernel\"",
        )
        assertTrue(CatalogueProjection.findings(leaked, CatalogueProjection.project(leaked))
            .any { it.contains("Central coordinate") })
    }
}
