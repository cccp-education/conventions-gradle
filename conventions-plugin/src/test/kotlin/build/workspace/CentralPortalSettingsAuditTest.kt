package build.workspace

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CentralPortalSettingsAuditTest {

    @Test
    fun `centralized settings without local nmcp block pass`() {
        val contents =
            mapOf(
                "settings.gradle.kts" to
                    """
                    plugins {
                        id("education.cccp.build.workspace") version "0.0.60"
                    }

                    workspaceConventions {
                        catalogVersion = "0.0.279"
                        jitpackConventionsVersion = "0.0.60"
                        projectName = "fixture-plugin"
                    }
                    """.trimIndent(),
            )

        val result = CentralPortalSettingsAudit.audit(contents)

        assertTrue(result.ok, result.findings.joinToString { it.render() })
        assertEquals(1, result.analyzedFiles)
    }

    @Test
    fun `local nmcpSettings block is flagged`() {
        val contents =
            mapOf(
                "settings.gradle.kts" to
                    """
                    nmcpSettings {
                        centralPortal {
                            username = "u"
                            password = "p"
                            publishingType = "AUTOMATIC"
                        }
                    }
                    """.trimIndent(),
            )

        val result = CentralPortalSettingsAudit.audit(contents)

        assertFalse(result.ok)
        assertTrue(
            result.findings.any { it.message.contains("nmcpSettings") && it.line == 1 },
            result.findings.joinToString { it.render() },
        )
    }

    @Test
    fun `local nmcp settings plugin declaration is flagged`() {
        val contents =
            mapOf(
                "settings.gradle.kts" to
                    """
                    plugins {
                        id("com.gradleup.nmcp.settings").version("1.5.0")
                    }
                    """.trimIndent(),
            )

        val result = CentralPortalSettingsAudit.audit(contents)

        assertFalse(result.ok)
        assertTrue(
            result.findings.any { it.message.contains("com.gradleup.nmcp.settings") && it.line == 2 },
            result.findings.joinToString { it.render() },
        )
    }

    @Test
    fun `local globalProps and ossrh credentials block is flagged`() {
        val contents =
            mapOf(
                "settings.gradle.kts" to
                    """
                    val globalProps = java.util.Properties()
                    username = globalProps.getProperty("ossrhUsername") ?: ""
                    password = globalProps.getProperty("ossrhPassword") ?: ""
                    """.trimIndent(),
            )

        val result = CentralPortalSettingsAudit.audit(contents)

        assertFalse(result.ok)
        assertTrue(
            result.findings.any { it.message.contains("ossrh credentials") && it.line == 1 },
            result.findings.joinToString { it.render() },
        )
        assertTrue(result.findings.any { it.line == 2 }, result.findings.joinToString { it.render() })
        assertTrue(result.findings.any { it.line == 3 }, result.findings.joinToString { it.render() })
    }

    @Test
    fun `legacy blocks inside comments are ignored`() {
        val contents =
            mapOf(
                "settings.gradle.kts" to
                    """
                    plugins {
                        // id("com.gradleup.nmcp.settings").version("1.5.0")
                        id("education.cccp.build.workspace") version "0.0.60"
                    }
                    // nmcpSettings { centralPortal { username = globalProps.getProperty("ossrhUsername") } }
                    /*
                    val globalProps = java.util.Properties()
                    nmcpSettings { centralPortal { password = globalProps.getProperty("ossrhPassword") } }
                    */
                    """.trimIndent(),
            )

        val result = CentralPortalSettingsAudit.audit(contents)

        assertTrue(result.ok, result.findings.joinToString { it.render() })
    }

    @Test
    fun `anti-vacuity fails when no settings file is present`() {
        val result = CentralPortalSettingsAudit.audit(emptyMap())

        assertFalse(result.ok)
        assertEquals(0, result.analyzedFiles)
        assertTrue(
            result.findings.any { it.path == "<project>" && it.message.contains("no settings file analyzed") },
            result.findings.joinToString { it.render() },
        )
    }

    @Test
    fun `anti-vacuity fails when the settings file is empty`() {
        val result = CentralPortalSettingsAudit.audit(mapOf("settings.gradle.kts" to "  \n"))

        assertFalse(result.ok)
        assertEquals(1, result.analyzedFiles)
        assertTrue(
            result.findings.any { it.message.contains("empty") && it.path == "settings.gradle.kts" },
            result.findings.joinToString { it.render() },
        )
    }

    @Test
    fun `groovy settings script is analyzed too`() {
        val contents =
            mapOf(
                "settings.gradle" to
                    """
                    plugins {
                        id 'com.gradleup.nmcp.settings' version '1.5.0'
                    }
                    """.trimIndent(),
            )

        val result = CentralPortalSettingsAudit.audit(contents)

        assertFalse(result.ok)
        assertTrue(result.findings.any { it.path == "settings.gradle" && it.line == 2 })
    }
}
