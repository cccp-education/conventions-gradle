package build.publishing

import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

/**
 * GBL-018 / CNV-20 US-2 — the rule the per-component POM characterizations
 * reimplemented by hand: a published POM must
 *
 *  - carry the **expected coordinates** (group, artifact, version);
 *  - import the **workspace BOM** in `dependencyManagement` (`type=pom`,
 *    `scope=import`, expected version) so consumers inherit aligned versions;
 *  - for a Gradle plugin, be mirrored by a **marker** POM whose dependency
 *    points back at the artefact at the same version.
 *
 * The expected values are *injected* by the consumer; this object never reads a
 * neighbour repository (D5-RACE). Pure, so it is unit-testable without a build.
 */
object PublishedPomAudit {

    const val RULE_MISSING_POM = "missing-pom"
    const val RULE_COORDINATES = "coordinates"
    const val RULE_MISSING_DEPENDENCY_MANAGEMENT = "missing-dependency-management"
    const val RULE_MISSING_BOM = "missing-bom"
    const val RULE_STALE_BOM = "stale-bom"
    const val RULE_BOM_NOT_IMPORTED = "bom-not-imported"
    const val RULE_MISSING_MARKER = "missing-marker"
    const val RULE_MARKER = "marker"
    const val RULE_MALFORMED_POM = "malformed-pom"

    data class Coordinates(
        val groupId: String,
        val artifactId: String,
        val version: String,
    )

    data class Bom(
        val groupId: String,
        val artifactId: String,
        val version: String,
    )

    data class Finding(
        val rule: String,
        val detail: String,
    )

    fun audit(
        poms: Map<String, String>,
        expected: Coordinates,
        bom: Bom,
        pluginId: String? = null,
        requireBomImport: Boolean = true,
    ): List<Finding> {
        val findings = mutableListOf<Finding>()
        val parsed = mutableMapOf<String, Element>()

        poms.forEach { (name, content) ->
            val root = parse(content)
            if (root == null) {
                findings += Finding(RULE_MALFORMED_POM, "$name is not a parsable POM")
            } else {
                parsed[name] = root
            }
        }

        val main =
            parsed.filterValues { root ->
                root.text("groupId") == expected.groupId && root.text("artifactId") == expected.artifactId
            }
        if (main.isEmpty()) {
            findings +=
                Finding(
                    RULE_MISSING_POM,
                    "no generated POM declares ${expected.groupId}:${expected.artifactId}",
                )
        }
        main.forEach { (name, root) -> verifyMain(findings, name, root, expected, bom, requireBomImport) }

        if (pluginId != null) {
            verifyMarker(findings, parsed, expected, pluginId)
        }
        return findings
    }

    private fun verifyMain(
        findings: MutableList<Finding>,
        name: String,
        root: Element,
        expected: Coordinates,
        bom: Bom,
        requireBomImport: Boolean,
    ) {
        val actual = Coordinates(root.text("groupId"), root.text("artifactId"), root.text("version"))
        if (actual != expected) {
            findings +=
                Finding(
                    RULE_COORDINATES,
                    "$name declares ${actual.groupId}:${actual.artifactId}:${actual.version} " +
                        "but ${expected.groupId}:${expected.artifactId}:${expected.version} is expected",
                )
        }

        // Issue #5 — a Gradle plugin may deliberately keep the workspace BOM out
        // of its published POM (build-time only): coordinates and marker are still
        // verified, the BOM import rule is opted out explicitly by the consumer.
        if (!requireBomImport) return

        val management =
            root.child("dependencyManagement")
                ?: run {
                    findings +=
                        Finding(
                            RULE_MISSING_DEPENDENCY_MANAGEMENT,
                            "$name does not declare <dependencyManagement> (the workspace BOM import is missing)",
                        )
                    return
                }
        val entries =
            management.child("dependencies")
                ?.children("dependency")
                .orEmpty()
                .filter { it.text("groupId") == bom.groupId && it.text("artifactId") == bom.artifactId }
        if (entries.isEmpty()) {
            findings +=
                Finding(
                    RULE_MISSING_BOM,
                    "$name does not import ${bom.groupId}:${bom.artifactId} in <dependencyManagement>",
                )
            return
        }
        entries.forEach { entry ->
            val version = entry.text("version")
            if (version != bom.version) {
                findings +=
                    Finding(
                        RULE_STALE_BOM,
                        "$name imports ${bom.groupId}:${bom.artifactId}:$version but ${bom.version} is expected",
                    )
            }
            val type = entry.text("type")
            val scope = entry.text("scope")
            if (type != "pom" || scope != "import") {
                findings +=
                    Finding(
                        RULE_BOM_NOT_IMPORTED,
                        "$name declares ${bom.groupId}:${bom.artifactId} with type '$type' and scope '$scope' " +
                            "(expected type 'pom' and scope 'import')",
                    )
            }
        }
    }

    private fun verifyMarker(
        findings: MutableList<Finding>,
        parsed: Map<String, Element>,
        expected: Coordinates,
        pluginId: String,
    ) {
        val markerArtifact = "$pluginId.gradle.plugin"
        val marker = parsed.filterValues { it.text("groupId") == pluginId && it.text("artifactId") == markerArtifact }
        if (marker.isEmpty()) {
            findings +=
                Finding(
                    RULE_MISSING_MARKER,
                    "no marker POM declares $pluginId:$markerArtifact",
                )
            return
        }
        marker.forEach { (name, root) ->
            val version = root.text("version")
            if (version != expected.version) {
                findings +=
                    Finding(
                        RULE_MARKER,
                        "$name marker version is $version but ${expected.version} is expected",
                    )
            }
            val target =
                root.child("dependencies")
                    ?.children("dependency")
                    .orEmpty()
                    .any {
                        it.text("groupId") == expected.groupId &&
                            it.text("artifactId") == expected.artifactId &&
                            it.text("version") == expected.version
                    }
            if (!target) {
                findings +=
                    Finding(
                        RULE_MARKER,
                        "$name does not point at ${expected.groupId}:${expected.artifactId}:${expected.version}",
                    )
            }
        }
    }

    private fun parse(content: String): Element? =
        try {
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = false
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            factory.newDocumentBuilder().parse(InputSource(StringReader(content.trim()))).documentElement
        } catch (e: Exception) {
            null
        }

    private fun Element.children(name: String): List<Element> {
        val nodes = childNodes
        val result = mutableListOf<Element>()
        for (index in 0 until nodes.length) {
            val node = nodes.item(index)
            if (node is Element && node.tagName == name) result += node
        }
        return result
    }

    private fun Element.child(name: String): Element? = children(name).firstOrNull()

    private fun Element.text(name: String): String = child(name)?.textContent?.trim().orEmpty()
}
