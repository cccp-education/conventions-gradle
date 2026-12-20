package build.release

import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/**
 * GBL-028 US-5 — provenance: a CycloneDX SBOM whose components are exactly the
 * dependencies the **published POM** declares, anchored to the train's
 * `sources.lock.yml` (its SHA-256).
 *
 * v1 publishes nothing to Central: the SBOM is a train artefact
 * (`build/workspace/sbom/`) and the **verification** is mandatory — an SBOM that
 * drifts from its POM is a red train, not a comment.
 *
 * Pure: the XML parser is the JDK's (no dependency), the renderer is
 * deterministic (no timestamp, components sorted).
 */
object Sbom {

    const val SPEC_VERSION = "1.5"

    data class Component(val group: String, val name: String, val version: String)

    data class Bom(val coordinate: String, val components: List<Component>) {
        val group: String get() = coordinate.substringBefore(':')
        val name: String get() = coordinate.split(':')[1]
        val version: String get() = coordinate.substringAfterLast(':')
    }

    /** Direct `<project><dependencies>` with a version; `dependencyManagement` and profiles are ignored. */
    fun parsePom(text: String): Bom {
        val factory =
            DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                // No external entity: the POM is remote input.
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            }
        val document = factory.newDocumentBuilder().parse(ByteArrayInputStream(text.toByteArray()))
        val project = document.documentElement
        val coordinate =
            listOf("groupId", "artifactId", "version").joinToString(":") { childText(project, it).orEmpty() }
        val components = mutableListOf<Component>()
        directChildren(project, "dependencies").forEach { dependencies ->
            directChildren(dependencies, "dependency").forEach { dependency ->
                val group = childText(dependency, "groupId") ?: return@forEach
                val name = childText(dependency, "artifactId") ?: return@forEach
                val version = childText(dependency, "version") ?: return@forEach
                components += Component(group, name, version)
            }
        }
        return Bom(coordinate, components.distinct().sortedWith(compareBy({ it.group }, { it.name }, { it.version })))
    }

    private fun directChildren(
        parent: Element,
        name: String,
    ): List<Element> {
        val nodes = parent.childNodes
        return (0 until nodes.length)
            .mapNotNull { nodes.item(it) as? Element }
            .filter { it.tagName == name }
    }

    private fun childText(
        parent: Element,
        name: String,
    ): String? =
        directChildren(parent, name)
            .firstOrNull()
            ?.textContent
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    /** Deterministic CycloneDX 1.5 JSON; `provenance` is the SHA-256 of `sources.lock.yml`. */
    fun render(
        bom: Bom,
        provenance: String?,
    ): String =
        buildString {
            appendLine("{")
            appendLine("  \"bomFormat\": \"CycloneDX\",")
            appendLine("  \"specVersion\": \"$SPEC_VERSION\",")
            appendLine("  \"version\": 1,")
            appendLine("  \"metadata\": {")
            append("    \"component\": ")
            appendLine(jsonComponent(Component(bom.group, bom.name, bom.version)))
            if (!provenance.isNullOrBlank()) {
                appendLine(",")
                appendLine("    \"properties\": [")
                appendLine("      {\"name\": \"cccp:sources.lock.sha256\", \"value\": \"${provenance.lowercase()}\"}")
                appendLine("    ]")
            } else {
                appendLine()
            }
            appendLine("  },")
            appendLine("  \"components\": [")
            bom.components.forEachIndexed { index, component ->
                append("    ")
                append(jsonComponent(component))
                appendLine(if (index == bom.components.lastIndex) "" else ",")
            }
            appendLine("  ]")
            appendLine("}")
        }

    private fun jsonComponent(component: Component): String =
        "{\"type\": \"library\", \"group\": \"${component.group}\", " +
            "\"name\": \"${component.name}\", \"version\": \"${component.version}\"}"

    /** Components of a rendered SBOM (our own format), in file order. */
    fun parseComponents(json: String): List<Component> =
        COMPONENT
            .findAll(json.substringAfter("\"components\":", ""))
            .map { match ->
                Component(
                    match.groupValues[1],
                    match.groupValues[2],
                    match.groupValues[3],
                )
            }.toList()

    fun parseProvenance(json: String): String? =
        PROVENANCE.find(json)?.groupValues?.get(1)

    private val COMPONENT =
        Regex("""\{"type": "library", "group": "([^"]+)", "name": "([^"]+)", "version": "([^"]+)"\}""")

    private val PROVENANCE = Regex(""""cccp:sources\.lock\.sha256", "value": "([0-9a-fA-F]{64})"""")

    /**
     * GBL-028 US-5 — the SBOM must name exactly the POM dependencies and carry
     * the train provenance. Findings are sorted, one per deviation.
     */
    fun verify(
        bom: Bom,
        sbomJson: String,
        expectedProvenance: String?,
    ): List<String> {
        val findings = mutableListOf<String>()
        val declared = bom.components.toSet()
        val recorded = parseComponents(sbomJson).toSet()
        (declared - recorded).sortedBy { it.name }.forEach {
            findings += "missing component ${it.group}:${it.name}:${it.version}"
        }
        (recorded - declared).sortedBy { it.name }.forEach {
            findings += "undeclared component ${it.group}:${it.name}:${it.version}"
        }
        if (!expectedProvenance.isNullOrBlank()) {
            val recordedProvenance = parseProvenance(sbomJson)
            if (recordedProvenance == null) {
                findings += "missing provenance cccp:sources.lock.sha256"
            } else if (!recordedProvenance.equals(expectedProvenance, ignoreCase = true)) {
                findings += "provenance $recordedProvenance, sources.lock.yml is ${expectedProvenance.lowercase()}"
            }
        }
        return findings.sorted()
    }
}
