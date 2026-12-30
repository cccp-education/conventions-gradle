package build.pin

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WorkspaceBomPinAuditTest {

    @Test
    fun `legitimate catalogue version declaration is not a literal finding`() {
        val contents =
            mapOf(
                "gradle/libs.versions.toml" to
                    """
                    [versions]
                    gradle = "9.9.4"
                    workspace-bom = "0.0.279"

                    [libraries]
                    workspace-bom = { module = "education.cccp:workspace-bom", version.ref = "workspace-bom" }
                    """.trimIndent(),
            )

        val result = WorkspaceBomPinAudit.audit(contents, "0.0.279")

        assertTrue(result.ok, result.findings.joinToString { it.render() })
        assertEquals(1, result.analyzedFiles)
    }

    @Test
    fun `central coordinate literal in a build script is flagged`() {
        val contents =
            mapOf(
                "build.gradle.kts" to
                    """
                    dependencies {
                        testImplementation(platform("education.cccp:workspace-bom:0.0.140"))
                    }
                    """.trimIndent(),
            )

        val result = WorkspaceBomPinAudit.audit(contents, "0.0.279")

        assertFalse(result.ok)
        assertTrue(
            result.findings.any { it.message.contains("education.cccp:workspace-bom:0.0.140") },
            result.findings.joinToString { it.render() },
        )
        assertEquals(2, result.findings.single().line)
    }

    @Test
    fun `jitpack coordinate literal in settings is flagged`() {
        val contents =
            mapOf(
                "settings.gradle.kts" to
                    """
                    dependencyResolutionManagement {
                        versionCatalogs {
                            create("ws") {
                                from("com.github.cccp-education.workspace-bom:workspace-bom:0.0.136")
                            }
                        }
                    }
                    """.trimIndent(),
            )

        val result = WorkspaceBomPinAudit.audit(contents, "0.0.279")

        assertFalse(result.ok)
        assertTrue(
            result.findings.any { it.message.contains("com.github.cccp-education.workspace-bom:workspace-bom:0.0.136") },
            result.findings.joinToString { it.render() },
        )
    }

    @Test
    fun `platform call with a hardcoded named version is flagged`() {
        val contents =
            mapOf(
                "build.gradle.kts" to
                    """
                    dependencies {
                        implementation(platform(group = "education.cccp", name = "workspace-bom", version = "0.0.140"))
                    }
                    """.trimIndent(),
            )

        val result = WorkspaceBomPinAudit.audit(contents, "0.0.279")

        assertFalse(result.ok)
        assertTrue(
            result.findings.any { it.message.contains("platform(...) pins workspace-bom") },
            result.findings.joinToString { it.render() },
        )
    }

    @Test
    fun `coordinate literal in a comment is ignored`() {
        val contents =
            mapOf(
                "build.gradle.kts" to
                    """
                    // testImplementation(platform("education.cccp:workspace-bom:0.0.140"))
                    dependencies {
                        /* testImplementation("education.cccp:workspace-bom:0.0.140") */
                    }
                    """.trimIndent(),
            )

        val result = WorkspaceBomPinAudit.audit(contents, "0.0.279")

        assertTrue(result.ok, result.findings.joinToString { it.render() })
    }

    @Test
    fun `comments in properties and toml files are ignored`() {
        val contents =
            mapOf(
                "gradle.properties" to "# workspaceCatalogVersion=0.0.279\norg.gradle.caching=true\n",
                "gradle/libs.versions.toml" to
                    """
                    [versions]
                    # workspace-bom = "0.0.136"
                    workspace-bom = "0.0.279" # inline comment
                    """.trimIndent(),
            )

        val result = WorkspaceBomPinAudit.audit(contents, "0.0.279")

        assertTrue(result.ok, result.findings.joinToString { it.render() })
    }

    @Test
    fun `aligned lockfiles pass and tolerate the jitpack v prefix`() {
        val contents =
            mapOf(
                "build.gradle.kts" to "plugins {}\n",
                "gradle.lockfile" to
                    """
                    # This is a Gradle generated file for dependency locking.
                    education.cccp:workspace-bom:0.0.279=compileClasspath,runtimeClasspath
                    education.cccp:agent-contracts:0.0.279=compileClasspath
                    empty=testCompileClasspath
                    """.trimIndent(),
                "settings-gradle.lockfile" to
                    "com.github.cccp-education.workspace-bom:workspace-catalog:v0.0.279=incremental\n",
            )

        val result = WorkspaceBomPinAudit.audit(contents, "0.0.279")

        assertTrue(result.ok, result.findings.joinToString { it.render() })
        assertEquals(3, result.analyzedFiles)
    }

    @Test
    fun `mismatched lockfile entries are flagged for bom and catalog`() {
        val contents =
            mapOf(
                "gradle.lockfile" to
                    "education.cccp:workspace-bom:0.0.277=compileClasspath\n",
                "settings-gradle.lockfile" to
                    "com.github.cccp-education.workspace-bom:workspace-catalog:0.0.276=incremental\n",
            )

        val result = WorkspaceBomPinAudit.audit(contents, "0.0.279")

        assertFalse(result.ok)
        assertEquals(2, result.findings.size)
        assertTrue(result.findings.any { it.path == "gradle.lockfile" && it.message.contains("0.0.277") })
        assertTrue(result.findings.any { it.path == "settings-gradle.lockfile" && it.message.contains("0.0.276") })
    }

    @Test
    fun `anti-vacuity fails when no file is analyzed`() {
        val result = WorkspaceBomPinAudit.audit(emptyMap(), "0.0.279")

        assertFalse(result.ok)
        assertEquals(0, result.analyzedFiles)
        assertTrue(result.findings.any { it.path == "<project>" && it.message.contains("no build file analyzed") })
    }

    @Test
    fun `anti-vacuity fails when the expected version is blank`() {
        val result = WorkspaceBomPinAudit.audit(mapOf("build.gradle.kts" to "plugins {}\n"), "  ")

        assertFalse(result.ok)
        assertTrue(
            result.findings.any { it.path == "<expected-version>" && it.message.contains("missing or blank") },
            result.findings.joinToString { it.render() },
        )
    }

    @Test
    fun `toml expected version is read from the versions section only`() {
        val content =
            """
            [libraries]
            workspace-bom = "0.0.999"

            [versions]
            gradle = "9.9.4"
            workspace-bom = "0.0.279" # trailing comment
            """.trimIndent()

        assertEquals("0.0.279", WorkspaceBomPinAudit.expectedVersionFromToml(content))
    }

    @Test
    fun `toml without a versions entry returns null`() {
        val content =
            """
            [versions]
            gradle = "9.9.4"
            """.trimIndent()

        assertEquals(null, WorkspaceBomPinAudit.expectedVersionFromToml(content))
    }
}
