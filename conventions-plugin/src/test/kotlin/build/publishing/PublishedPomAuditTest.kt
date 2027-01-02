package build.publishing

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * GBL-018 / CNV-20 US-2 — the one rule the POM characterizations reimplemented
 * per components: the published POM must import the workspace BOM in
 * `dependencyManagement`, carry the expected coordinates, and (for a plugin) be
 * mirrored by a marker that points back at the artefact.
 *
 * The expected values are injected; the audit never reads a neighbour tree.
 */
class PublishedPomAuditTest {

    private val expected = PublishedPomAudit.Coordinates("education.cccp", "demo-plugin", "1.2.3")
    private val bom = PublishedPomAudit.Bom("education.cccp", "workspace-bom", "0.0.247")
    private val pluginId = "education.cccp.demo"

    private fun pom(
        body: String,
        groupId: String = "education.cccp",
        artifactId: String = "demo-plugin",
        version: String = "1.2.3",
    ): String =
        """
        <?xml version="1.0" encoding="UTF-8"?>
        <project xmlns="http://maven.apache.org/POM/4.0.0">
          <modelVersion>4.0.0</modelVersion>
          <groupId>$groupId</groupId>
          <artifactId>$artifactId</artifactId>
          <version>$version</version>
          $body
        </project>
        """.trimIndent()

    private fun managed(entries: String): String =
        """
        <dependencyManagement>
          <dependencies>
            $entries
          </dependencies>
        </dependencyManagement>
        """.trimIndent()

    private fun bomEntry(
        version: String = "0.0.247",
        type: String? = "pom",
        scope: String? = "import",
    ): String =
        """
        <dependency>
          <groupId>education.cccp</groupId>
          <artifactId>workspace-bom</artifactId>
          <version>$version</version>
          ${type?.let { "<type>$it</type>" } ?: ""}
          ${scope?.let { "<scope>$it</scope>" } ?: ""}
        </dependency>
        """.trimIndent()

    private fun markerPom(
        version: String = "1.2.3",
        targetArtifact: String = "demo-plugin",
        targetVersion: String = "1.2.3",
    ): String =
        pom(
            body =
                """
                <packaging>pom</packaging>
                <dependencies>
                  <dependency>
                    <groupId>education.cccp</groupId>
                    <artifactId>$targetArtifact</artifactId>
                    <version>$targetVersion</version>
                  </dependency>
                </dependencies>
                """.trimIndent(),
            groupId = pluginId,
            artifactId = "$pluginId.gradle.plugin",
            version = version,
        )

    @Test
    fun `accepts a POM whose coordinates and imported BOM match`() {
        val poms = mapOf("pluginMaven" to pom(managed(bomEntry())))

        assertEquals(emptyList<PublishedPomAudit.Finding>(), PublishedPomAudit.audit(poms, expected, bom))
    }

    @Test
    fun `reports a coordinate mismatch`() {
        val poms = mapOf("pluginMaven" to pom(managed(bomEntry()), artifactId = "other-plugin"))

        val findings = PublishedPomAudit.audit(poms, expected, bom)

        assertTrue(findings.any { it.rule == PublishedPomAudit.RULE_MISSING_POM }, findings.toString())
    }

    @Test
    fun `reports a version mismatch on the main POM`() {
        val poms = mapOf("pluginMaven" to pom(managed(bomEntry()), version = "1.2.2"))

        val findings = PublishedPomAudit.audit(poms, expected, bom)

        assertTrue(findings.any { it.rule == PublishedPomAudit.RULE_COORDINATES }, findings.toString())
    }

    @Test
    fun `reports a missing dependencyManagement`() {
        val poms = mapOf("pluginMaven" to pom(""))

        val findings = PublishedPomAudit.audit(poms, expected, bom)

        assertTrue(findings.any { it.rule == PublishedPomAudit.RULE_MISSING_DEPENDENCY_MANAGEMENT }, findings.toString())
    }

    @Test
    fun `reports a BOM that is not imported`() {
        val poms = mapOf("pluginMaven" to pom(managed("")))

        val findings = PublishedPomAudit.audit(poms, expected, bom)

        assertTrue(findings.any { it.rule == PublishedPomAudit.RULE_MISSING_BOM }, findings.toString())
    }

    @Test
    fun `reports a stale BOM version`() {
        val poms = mapOf("pluginMaven" to pom(managed(bomEntry(version = "0.0.246"))))

        val findings = PublishedPomAudit.audit(poms, expected, bom)

        assertTrue(findings.any { it.rule == PublishedPomAudit.RULE_STALE_BOM }, findings.toString())
    }

    @Test
    fun `reports a BOM declared without pom type and import scope`() {
        val poms = mapOf("pluginMaven" to pom(managed(bomEntry(type = null, scope = null))))

        val findings = PublishedPomAudit.audit(poms, expected, bom)

        assertTrue(findings.any { it.rule == PublishedPomAudit.RULE_BOM_NOT_IMPORTED }, findings.toString())
    }

    @Test
    fun `accepts a plugin marker that points back at the artefact`() {
        val poms =
            mapOf(
                "pluginMaven" to pom(managed(bomEntry())),
                "demoPluginMarkerMaven" to markerPom(),
            )

        assertEquals(emptyList<PublishedPomAudit.Finding>(), PublishedPomAudit.audit(poms, expected, bom, pluginId))
    }

    @Test
    fun `reports a missing marker when a plugin id is expected`() {
        val poms = mapOf("pluginMaven" to pom(managed(bomEntry())))

        val findings = PublishedPomAudit.audit(poms, expected, bom, pluginId)

        assertTrue(findings.any { it.rule == PublishedPomAudit.RULE_MISSING_MARKER }, findings.toString())
    }

    @Test
    fun `reports a marker that points at another version`() {
        val poms =
            mapOf(
                "pluginMaven" to pom(managed(bomEntry())),
                "demoPluginMarkerMaven" to markerPom(targetVersion = "1.2.2"),
            )

        val findings = PublishedPomAudit.audit(poms, expected, bom, pluginId)

        assertTrue(findings.any { it.rule == PublishedPomAudit.RULE_MARKER }, findings.toString())
    }

    @Test
    fun `reports a malformed POM instead of throwing`() {
        val poms = mapOf("pluginMaven" to "<project><groupId>education.cccp")

        val findings = PublishedPomAudit.audit(poms, expected, bom)

        assertTrue(findings.any { it.rule == PublishedPomAudit.RULE_MALFORMED_POM }, findings.toString())
    }

    @Test
    fun `ignores a POM for another artefact`() {
        val poms =
            mapOf(
                "pluginMaven" to pom(managed(bomEntry())),
                "other" to pom("", artifactId = "another-artifact"),
            )

        assertEquals(emptyList<PublishedPomAudit.Finding>(), PublishedPomAudit.audit(poms, expected, bom))
    }

    @Test
    fun `accepts a POM without BOM import when requireBomImport is false`() {
        val poms = mapOf("pluginMaven" to pom(""))

        val findings =
            PublishedPomAudit.audit(poms, expected, bom, pluginId = null, requireBomImport = false)

        assertEquals(emptyList<PublishedPomAudit.Finding>(), findings)
    }

    @Test
    fun `still checks coordinates when requireBomImport is false`() {
        val poms = mapOf("pluginMaven" to pom("", version = "9.9.9"))

        val findings =
            PublishedPomAudit.audit(poms, expected, bom, pluginId = null, requireBomImport = false)

        assertTrue(findings.any { it.rule == PublishedPomAudit.RULE_COORDINATES }, findings.toString())
    }
}
