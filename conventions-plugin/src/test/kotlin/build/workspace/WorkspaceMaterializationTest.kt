package build.workspace

import build.sources.SourceLock
import build.sources.SourceManifest
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * CNV-22.2 — pure domain of source materialization: repository key extraction,
 * alias grouping, ref conflicts, pinned ref validation, `ls-remote` parsing,
 * cache decision and run-lock rendering.
 */
class WorkspaceMaterializationTest {

    @TempDir
    lateinit var cacheRoot: File

    private val sha1 = "1111111111111111111111111111111111111111"
    private val sha2 = "2222222222222222222222222222222222222222"

    private fun manifest(vararg entries: String) = "version: 1\nartifacts:\n" + entries.joinToString("")

    private fun entry(
        alias: String,
        name: String = alias,
        repo: String = "https://github.com/cccp-education/${alias.removeSuffix("-plugin")}-gradle",
        subdir: String = alias,
        layer: String = "N2",
        mode: String = "auto",
    ) = buildString {
        appendLine("  $alias:")
        appendLine("    group: education.cccp")
        appendLine("    name: $name")
        appendLine("    layer: $layer")
        appendLine("    repo: $repo")
        appendLine("    subdir: $subdir")
        appendLine("    mode: $mode")
    }

    private fun lock(vararg entries: String) =
        "version: 1\nartifacts:\n" +
            entries.joinToString("") { "  ${it.substringBefore('=')}:\n    ref: ${it.substringAfter('=')}\n" }

    @Test
    fun `repo key is the last url segment without the git suffix`() {
        assertEquals(
            "workspace-bom",
            WorkspaceMaterialization.repoKey("https://github.com/cccp-education/workspace-bom"),
        )
        assertEquals(
            "codex-gradle",
            WorkspaceMaterialization.repoKey("https://github.com/cccp-education/codex-gradle.git"),
        )
        assertEquals(
            "codex-gradle",
            WorkspaceMaterialization.repoKey("https://github.com/cccp-education/codex-gradle.git/"),
        )
        assertEquals(
            "codex-gradle",
            WorkspaceMaterialization.repoKey("git@github.com:cccp-education/codex-gradle.git"),
        )
    }

    @Test
    fun `invalid repo urls yield no key`() {
        assertNull(WorkspaceMaterialization.repoKey("   "))
        assertNull(WorkspaceMaterialization.repoKey("https://github.com/cccp-education/.."))
        assertNull(WorkspaceMaterialization.repoKey("https://github.com/bad repo"))
    }

    @Test
    fun `aliases sharing a repository are grouped once`() {
        val parsed =
            SourceManifest.parse(
                manifest(
                    entry(
                        "agent-contracts",
                        repo = "https://github.com/cccp-education/workspace-bom",
                        subdir = "agent-contracts",
                        layer = "N0",
                    ),
                    entry(
                        "runtime-contracts",
                        repo = "https://github.com/cccp-education/workspace-bom",
                        subdir = "runtime-contracts",
                        layer = "N0",
                    ),
                    entry("codex-plugin"),
                ),
            )

        val plan = WorkspaceMaterialization.plan(parsed)

        assertTrue(plan.errors.isEmpty(), plan.errors.toString())
        assertEquals(listOf("codex-gradle", "workspace-bom"), plan.repositories.map { it.key })
        val authority = plan.repositories.single { it.key == "workspace-bom" }
        assertEquals(listOf("agent-contracts", "runtime-contracts"), authority.aliases)
        assertNull(authority.ref)
    }

    @Test
    fun `the same repository cannot request two different refs`() {
        val parsed =
            SourceManifest.parse(
                manifest(
                    entry(
                        "agent-contracts",
                        repo = "https://github.com/cccp-education/workspace-bom",
                        subdir = "agent-contracts",
                        layer = "N0",
                    ),
                    entry(
                        "runtime-contracts",
                        repo = "https://github.com/cccp-education/workspace-bom",
                        subdir = "runtime-contracts",
                        layer = "N0",
                    ),
                ),
            )
        val parsedLock = SourceLock.parse(lock("agent-contracts=$sha1", "runtime-contracts=$sha2"))

        val plan = WorkspaceMaterialization.plan(parsed, parsedLock)

        assertTrue(plan.errors.any { it.contains("conflicting refs") }, plan.errors.toString())
        assertTrue(plan.errors.any { it.contains("agent-contracts=$sha1") }, plan.errors.toString())
        assertTrue(plan.errors.any { it.contains("runtime-contracts=$sha2") }, plan.errors.toString())
    }

    @Test
    fun `lock and tag refs are accepted and branch refs are refused`() {
        val parsed = SourceManifest.parse(manifest(entry("codex-plugin")))
        val tagLock = SourceLock.parse(lock("codex-plugin=v0.0.12"))

        val valid = WorkspaceMaterialization.plan(parsed, tagLock)

        assertTrue(valid.errors.isEmpty(), valid.errors.toString())
        assertEquals("v0.0.12", valid.repositories.single().ref)

        val branchLock = SourceLock.parse(lock("codex-plugin=main"))
        val invalid = WorkspaceMaterialization.plan(parsed, branchLock)

        assertTrue(invalid.errors.any { it.contains("not reproducible") }, invalid.errors.toString())
        assertTrue(invalid.errors.any { it.contains("main") }, invalid.errors.toString())
    }

    @Test
    fun `ref overrides win over the lock`() {
        val parsed = SourceManifest.parse(manifest(entry("codex-plugin")))
        val parsedLock = SourceLock.parse(lock("codex-plugin=$sha1"))

        val plan =
            WorkspaceMaterialization.plan(
                parsed,
                parsedLock,
                overrides = mapOf("codex-plugin" to sha2),
            )

        assertTrue(plan.errors.isEmpty(), plan.errors.toString())
        assertEquals(sha2, plan.repositories.single().ref)
    }

    @Test
    fun `a provided lock must pin every manifest alias`() {
        val parsed =
            SourceManifest.parse(
                manifest(
                    entry("codex-plugin"),
                    entry("dep-plugin"),
                ),
            )
        val parsedLock = SourceLock.parse(lock("codex-plugin=$sha1"))

        val plan = WorkspaceMaterialization.plan(parsed, parsedLock)

        assertTrue(plan.errors.any { it.contains("dep-plugin") && it.contains("no ref") }, plan.errors.toString())
    }

    @Test
    fun `artifact mode aliases are skipped and never materialized`() {
        val parsed =
            SourceManifest.parse(
                manifest(
                    entry("codex-plugin", mode = "artifact"),
                    entry("dep-plugin"),
                ),
            )

        val plan = WorkspaceMaterialization.plan(parsed)

        assertTrue(plan.errors.isEmpty(), plan.errors.toString())
        assertEquals(listOf("dep-gradle"), plan.repositories.map { it.key })
        assertTrue(plan.repositories.single().aliases == listOf("dep-plugin"))
        assertNull(plan.repositories.single().ref)
    }

    @Test
    fun `an unknown mode is refused explicitly`() {
        val parsed =
            SourceManifest.parse(
                manifest(
                    entry("codex-plugin", mode = "remote"),
                    entry("dep-plugin"),
                ),
            )

        val plan = WorkspaceMaterialization.plan(parsed)

        assertTrue(
            plan.errors.any {
                it.contains("codex-plugin") &&
                    it.contains("unsupported mode 'remote'") &&
                    it.contains("expected source, artifact or auto")
            },
            plan.errors.toString(),
        )
        assertEquals(listOf("dep-gradle"), plan.repositories.map { it.key })
    }

    @Test
    fun `a lock targeting an artifact alias is inconsistent and refused`() {
        val parsed = SourceManifest.parse(manifest(entry("codex-plugin", mode = "artifact")))
        val parsedLock = SourceLock.parse(lock("codex-plugin=$sha1"))

        val plan = WorkspaceMaterialization.plan(parsed, parsedLock)

        assertTrue(
            plan.errors.any { it.contains("codex-plugin") && it.contains("mode 'artifact'") },
            plan.errors.toString(),
        )
        assertTrue(plan.repositories.isEmpty(), plan.repositories.toString())
    }

    @Test
    fun `an override targeting an artifact alias is inconsistent and refused`() {
        val parsed = SourceManifest.parse(manifest(entry("codex-plugin", mode = "artifact")))

        val plan =
            WorkspaceMaterialization.plan(
                parsed,
                overrides = mapOf("codex-plugin" to sha1),
            )

        assertTrue(
            plan.errors.any { it.contains("codex-plugin") && it.contains("mode 'artifact'") },
            plan.errors.toString(),
        )
        assertTrue(plan.repositories.isEmpty(), plan.repositories.toString())
    }

    @Test
    fun `ls-remote HEAD is parsed from the tab separated line`() {
        assertEquals(
            sha1,
            WorkspaceMaterialization.parseLsRemoteHead("$sha1\tHEAD\n"),
        )
        assertEquals(
            sha1,
            WorkspaceMaterialization.parseLsRemoteHead("$sha2\trefs/heads/main\n$sha1\tHEAD\n"),
        )
        assertNull(WorkspaceMaterialization.parseLsRemoteHead("$sha1\trefs/heads/main\n"))
        assertNull(WorkspaceMaterialization.parseLsRemoteHead("not-a-sha\tHEAD\n"))
        assertNull(WorkspaceMaterialization.parseLsRemoteHead(""))
    }

    @Test
    fun `ls-remote tag prefers the peeled commit line`() {
        val tagObject = "3333333333333333333333333333333333333333"
        val output = "$tagObject\trefs/tags/v1.2.3\n$sha1\trefs/tags/v1.2.3^{}\n"

        assertEquals(
            sha1,
            WorkspaceMaterialization.parseLsRemoteRef(output, "refs/tags/v1.2.3"),
        )
        assertEquals(
            tagObject,
            WorkspaceMaterialization.parseLsRemoteRef("$tagObject\trefs/tags/v1.2.3\n", "refs/tags/v1.2.3"),
        )
        assertNull(WorkspaceMaterialization.parseLsRemoteRef("", "refs/tags/v1.2.3"))
    }

    @Test
    fun `cache decision reuses an unchanged sha with a present checkout at the target head`() {
        val decision =
            WorkspaceMaterialization.decide(
                targetSha = sha1,
                cachedSha = sha1.uppercase(),
                checkoutPresent = true,
                mirrorPresent = true,
                checkoutHeadSha = sha1,
            )

        assertInstanceOf(WorkspaceMaterialization.CacheDecision.Unchanged::class.java, decision)
    }

    @Test
    fun `cache decision refreshes a desynchronized checkout whose head differs from the target`() {
        val decision =
            WorkspaceMaterialization.decide(
                targetSha = sha1,
                cachedSha = sha1,
                checkoutPresent = true,
                mirrorPresent = true,
                checkoutHeadSha = sha2,
            )

        assertInstanceOf(WorkspaceMaterialization.CacheDecision.Refresh::class.java, decision)
        val refresh = decision as WorkspaceMaterialization.CacheDecision.Refresh
        assertEquals(sha1, refresh.sha)
        assertEquals(sha1, refresh.previousSha)

        val unreadable =
            WorkspaceMaterialization.decide(
                targetSha = sha1,
                cachedSha = sha1,
                checkoutPresent = true,
                mirrorPresent = true,
                checkoutHeadSha = null,
            )
        assertInstanceOf(WorkspaceMaterialization.CacheDecision.Refresh::class.java, unreadable)
    }

    @Test
    fun `cache decision reassigns when the remote sha moved`() {
        val decision =
            WorkspaceMaterialization.decide(
                targetSha = sha2,
                cachedSha = sha1,
                checkoutPresent = true,
                mirrorPresent = true,
                checkoutHeadSha = sha1,
            )

        assertInstanceOf(WorkspaceMaterialization.CacheDecision.Refresh::class.java, decision)
        val refresh = decision as WorkspaceMaterialization.CacheDecision.Refresh
        assertEquals(sha2, refresh.sha)
        assertEquals(sha1, refresh.previousSha)
    }

    @Test
    fun `cache decision refreshes a missing checkout or clones a missing mirror`() {
        val missingCheckout =
            WorkspaceMaterialization.decide(
                targetSha = sha1,
                cachedSha = sha1,
                checkoutPresent = false,
                mirrorPresent = true,
                checkoutHeadSha = null,
            )
        assertInstanceOf(WorkspaceMaterialization.CacheDecision.Refresh::class.java, missingCheckout)

        val missingMirror =
            WorkspaceMaterialization.decide(
                targetSha = sha1,
                cachedSha = sha1,
                checkoutPresent = true,
                mirrorPresent = false,
                checkoutHeadSha = sha1,
            )
        assertInstanceOf(WorkspaceMaterialization.CacheDecision.Clone::class.java, missingMirror)
        assertEquals(sha1, (missingMirror as WorkspaceMaterialization.CacheDecision.Clone).sha)
    }

    @Test
    fun `cache layout derives mirror checkout and sha pointer paths`() {
        val layout = WorkspaceMaterialization.CacheLayout(cacheRoot)

        assertEquals(File(cacheRoot, "repos/codex-gradle.git"), layout.repositoryMirror("codex-gradle"))
        assertEquals(File(cacheRoot, "checkouts/codex-gradle"), layout.repositoryCheckout("codex-gradle"))
        assertEquals(File(cacheRoot, "refs/codex-gradle.sha"), layout.repositoryShaPointer("codex-gradle"))
    }

    @Test
    fun `sha pointer parser ignores invalid content`() {
        assertEquals(sha1, WorkspaceMaterialization.parseShaPointer("$sha1\n"))
        assertNull(WorkspaceMaterialization.parseShaPointer("main\n"))
        assertNull(WorkspaceMaterialization.parseShaPointer(""))
    }

    @Test
    fun `rendered lock is a valid canonical SourceLock`() {
        val rendered =
            WorkspaceMaterialization.renderLock(
                mapOf(
                    "codex-plugin" to sha2,
                    "agent-contracts" to sha1,
                ),
            )

        assertTrue(rendered.startsWith("version: 1\n"), rendered)
        assertTrue(rendered.contains("artifacts:"), rendered)
        assertTrue(rendered.contains("  agent-contracts:"), rendered)
        assertTrue(rendered.contains("    ref: $sha1"), rendered)
        assertTrue(rendered.indexOf("agent-contracts") < rendered.indexOf("codex-plugin"), rendered)
        val parsed = SourceLock.parse(rendered)
        assertTrue(parsed.errors.isEmpty(), parsed.errors.toString())
        assertEquals(
            mapOf("agent-contracts" to sha1, "codex-plugin" to sha2),
            parsed.refs,
        )
    }

    @Test
    fun `rendered empty lock parses as empty artifacts`() {
        val rendered = WorkspaceMaterialization.renderLock(emptyMap())

        assertTrue(rendered.contains("artifacts: {}"), rendered)
        val parsed = SourceLock.parse(rendered)
        assertTrue(parsed.errors.isEmpty(), parsed.errors.toString())
        assertTrue(parsed.refs.isEmpty(), parsed.refs.toString())
    }
}
