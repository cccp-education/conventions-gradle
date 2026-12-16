package build.publishing

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * GBL-018 / CNV-20 US-1/US-3 — the stale-literal rule and the next-patch helper.
 * The expected version is injected, so the audit is pure and reproducible.
 */
class PublishedPinAuditTest {

    private val files =
        mapOf(
            "build.gradle.kts" to
                """
                dependencies {
                    implementation("education.cccp:codex-plugin:0.0.12")
                    implementation("com.github.cccp-education.codex-gradle:codex-plugin:0.0.12")
                }
                """.trimIndent(),
            "settings.gradle.kts" to
                """
                resolutionStrategy.eachPlugin {
                    useModule("com.github.cccp-education.conventions-gradle:conventions-plugin:0.0.18")
                }
                """.trimIndent(),
            "build.gradle.kts.plugin" to
                """
                plugins {
                    id("education.cccp.codex") version "0.0.12"
                }
                """.trimIndent(),
        )

    @Test
    fun `accepts literals that match the expected version`() {
        assertEquals(emptyList<PublishedPinAudit.Finding>(), PublishedPinAudit.audit(files, "codex-plugin", "0.0.12"))
    }

    @Test
    fun `reports a stale central coordinate`() {
        val findings = PublishedPinAudit.audit(files, "codex-plugin", "0.0.13")

        assertTrue(findings.any { it.literal.contains("education.cccp:codex-plugin:0.0.12") }, findings.toString())
        assertTrue(findings.all { it.version == "0.0.12" }, findings.toString())
    }

    @Test
    fun `reports a stale jitpack coordinate`() {
        val findings = PublishedPinAudit.audit(files, "codex-plugin", "0.0.13")

        assertTrue(
            findings.any { it.literal.contains("com.github.cccp-education.codex-gradle:codex-plugin:0.0.12") },
            findings.toString(),
        )
    }

    @Test
    fun `reports a stale useModule shim`() {
        val findings = PublishedPinAudit.audit(files, "conventions-plugin", "0.0.19")

        assertTrue(findings.any { it.literal.startsWith("useModule(") && it.version == "0.0.18" }, findings.toString())
    }

    @Test
    fun `reports a stale plugin id version only when the plugin id is known`() {
        val withId = PublishedPinAudit.audit(files, "codex-plugin", "0.0.13", pluginId = "education.cccp.codex")

        assertTrue(withId.any { it.literal.contains("id(\"education.cccp.codex\")") }, withId.toString())
        assertTrue(PublishedPinAudit.audit(files, "codex-plugin", "0.0.13").none { it.literal.contains("id(") })
    }

    @Test
    fun `keeps the line number of a finding`() {
        val findings = PublishedPinAudit.audit(files, "codex-plugin", "0.0.13")

        assertEquals(2, findings.first { it.file == "build.gradle.kts" }.line)
    }

    @Test
    fun `returns nothing when the artefact is never referenced`() {
        assertEquals(emptyList<PublishedPinAudit.Finding>(), PublishedPinAudit.audit(files, "ghost-plugin", "1.0.0"))
    }

    @Test
    fun `computes the next patch version`() {
        assertEquals("0.0.13", PublishedPinAudit.nextPatch("0.0.12"))
        assertEquals("v0.0.13", PublishedPinAudit.nextPatch("v0.0.12"))
        assertEquals("1.3", PublishedPinAudit.nextPatch("1.2"))
    }

    @Test
    fun `rejects a non numeric version`() {
        assertNull(PublishedPinAudit.nextPatch("abc"))
        assertNull(PublishedPinAudit.nextPatch("1.x"))
        assertNull(PublishedPinAudit.nextPatch(""))
    }

    @Test
    fun `reads the version of an alias in the versions section only`() {
        val catalogue =
            """
            [versions]
            codex = "0.0.12"
            codex-plugin = "0.0.12"

            [libraries]
            codex = { module = "education.cccp:codex-plugin" }
            """.trimIndent()

        assertEquals("0.0.12", PublishedPinAudit.versionOf(catalogue, "codex-plugin"))
        assertNull(PublishedPinAudit.versionOf(catalogue, "ghost"))
    }
}
