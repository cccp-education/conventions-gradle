package build.publishing

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** GBL-021 D21.3 — the consumer surface is sorted and byte-stable. */
class SurfaceManifestTest {

    @Test
    fun `the surface is sorted and stable`() {
        val rendered =
            SurfaceManifest.render(
                coordinate = "education.cccp:codex-plugin:0.0.12",
                pluginIds = listOf("education.cccp.codex"),
                publications = listOf("pluginMaven", "codexPluginMarkerMaven"),
                taskNames = listOf("check", "assemble", "ingest"),
            )

        assertEquals(
            """
            # GBL-021 — consumer surface (sorted, byte-stable)
            coordinate: education.cccp:codex-plugin:0.0.12
            plugin: education.cccp.codex
            publication: codexPluginMarkerMaven
            publication: pluginMaven
            task: assemble
            task: check
            task: ingest
            """.trimIndent() + "\n",
            rendered,
        )
    }
}
