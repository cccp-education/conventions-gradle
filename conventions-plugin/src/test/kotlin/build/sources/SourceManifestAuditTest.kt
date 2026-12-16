package build.sources

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * GBL-017 US-1 — strict manifest/lock parsing and the bidirectional catalogue
 * audit. The manifest carries provenance only: a `version` field is refused, and
 * the lock accepts a SHA or a tag, never a branch.
 */
class SourceManifestAuditTest {

    private val catalogue =
        """
        [versions]
        agent-contracts = "0.0.136"
        codex-plugin = "0.0.12"
        codex = "ignored-here"
        some-library = "1.0.0"

        [libraries]
        agent-contracts = { module = "education.cccp:agent-contracts" }
        """.trimIndent()

    private fun manifest(
        layer: String = "N0",
        mode: String = "source",
        repo: String = "https://github.com/cccp-education/workspace-bom",
        subdir: String = "agent-contracts",
    ) = """
        version: 1
        artifacts:
          agent-contracts:
            group: education.cccp
            name: agent-contracts
            layer: $layer
            repo: $repo
            subdir: $subdir
            mode: $mode
          codex-plugin:
            group: education.cccp
            name: codex-plugin
            layer: N2
            repo: https://github.com/cccp-education/codex-gradle
            subdir: codex-plugin
            mode: auto
        """.trimIndent() + "\n"

    private fun audit(
        text: String,
        catalogueText: String = catalogue,
    ) = SourceManifestAudit.auditManifest(
        SourceManifest.parse(text),
        SourceManifestAudit.internalAliasesFromCatalogue(catalogueText),
    )

    @Test
    fun `parses a valid manifest`() {
        val parsed = SourceManifest.parse(manifest())

        assertTrue(parsed.errors.isEmpty(), parsed.errors.toString())
        assertEquals(1, parsed.version)
        assertEquals(2, parsed.entries.size)
        assertEquals("N0", parsed.entries.getValue("agent-contracts").layer)
    }

    @Test
    fun `refuses a version inside an entry`() {
        val text = manifest().replace("    mode: source\n", "    mode: source\n    version: 1.0.0\n")

        assertTrue(SourceManifest.parse(text).errors.any { it.contains("forbidden") }, text)
    }

    @Test
    fun `refuses an unknown field`() {
        val text = manifest().replace("    mode: source\n", "    mode: source\n    colour: red\n")

        assertTrue(SourceManifest.parse(text).errors.any { it.contains("unknown field") }, text)
    }

    @Test
    fun `refuses a missing required field`() {
        val text = manifest().replace("    mode: source\n", "")

        assertTrue(SourceManifest.parse(text).errors.any { it.contains("missing required field") }, text)
    }

    @Test
    fun `refuses a duplicate entry`() {
        val text = manifest().replace("  codex-plugin:", "  agent-contracts:")

        assertTrue(SourceManifest.parse(text).errors.any { it.contains("duplicate entry") }, text)
    }

    @Test
    fun `accepts a coherent manifest`() {
        assertEquals(emptyList<String>(), audit(manifest()))
    }

    @Test
    fun `refuses an invalid layer`() {
        assertTrue(audit(manifest(layer = "N9")).any { it.contains("layer") })
    }

    @Test
    fun `refuses an invalid mode`() {
        assertTrue(audit(manifest(mode = "mirror")).any { it.contains("mode") })
    }

    @Test
    fun `refuses a foreign repository`() {
        assertTrue(audit(manifest(repo = "https://github.com/someone/x")).any { it.contains("repo") })
    }

    @Test
    fun `refuses an escaping subdirectory`() {
        assertTrue(audit(manifest(subdir = "../x")).any { it.contains("subdir") })
    }

    @Test
    fun `refuses an alias absent from the catalogue`() {
        val catalogueWithoutAgent = catalogue.replace("agent-contracts = \"0.0.136\"\n", "")
        val text = manifest().replace("  codex-plugin:", "  unknown-plugin:")

        assertTrue(
            audit(text, catalogueWithoutAgent).any { it.contains("not declared in the version catalogue") },
        )
    }

    @Test
    fun `refuses an internal alias missing from the manifest`() {
        val text = manifest().replace("  codex-plugin:", "  other-plugin:")

        assertTrue(audit(text).any { it.contains("missing from sources.yml") })
    }

    @Test
    fun `extracts the internal aliases of the catalogue`() {
        assertEquals(setOf("agent-contracts", "codex-plugin"), SourceManifestAudit.internalAliasesFromCatalogue(catalogue))
    }

    @Test
    fun `accepts a pinned lock`() {
        val lock =
            SourceLock.parse(
                """
                version: 1
                artifacts:
                  agent-contracts:
                    ref: 0123456789abcdef0123456789abcdef01234567
                  codex-plugin:
                    ref: v0.0.12
                """.trimIndent() + "\n",
            )

        assertEquals(emptyList<String>(), SourceManifestAudit.auditLock(lock, SourceManifest.parse(manifest())))
    }

    @Test
    fun `refuses a branch ref`() {
        val lock = SourceLock.parse("version: 1\nartifacts:\n  codex-plugin:\n    ref: main\n")

        assertTrue(
            SourceManifestAudit.auditLock(lock, SourceManifest.parse(manifest()))
                .any { it.contains("not reproducible") },
        )
    }

    @Test
    fun `refuses a lock entry unknown to the manifest`() {
        val lock = SourceLock.parse("version: 1\nartifacts:\n  ghost-plugin:\n    ref: v1.0.0\n")

        assertTrue(
            SourceManifestAudit.auditLock(lock, SourceManifest.parse(manifest()))
                .any { it.contains("not declared in sources.yml") },
        )
    }

    @Test
    fun `accepts an empty lock`() {
        val lock = SourceLock.parse("version: 1\nartifacts: {}\n")

        assertTrue(lock.errors.isEmpty(), lock.errors.toString())
        assertEquals(emptyList<String>(), SourceManifestAudit.auditLock(lock, SourceManifest.parse(manifest())))
    }
}
