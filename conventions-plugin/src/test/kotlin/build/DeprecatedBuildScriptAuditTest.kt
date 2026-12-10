package build

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * MEM-WARN-ZERO US-7 — fixtures RED/GREEN of the static build-script audit.
 */
class DeprecatedBuildScriptAuditTest {
    @Test
    fun `a clean build script has no finding`() {
        val content =
            """
            plugins { `java-library` }
            tasks.register<Test>("unit") { useJUnitPlatform() }
            val out = layout.buildDirectory.dir("x")
            """.trimIndent()

        assertTrue(DeprecatedBuildScriptAudit.audit("build.gradle.kts", content).isEmpty())
    }

    @Test
    fun `tasks registering is flagged`() {
        val content =
            """
            val unit by tasks.registering(Test::class) { useJUnitPlatform() }
            """.trimIndent()

        val finding = DeprecatedBuildScriptAudit.audit("build.gradle.kts", content).single()
        assertEquals("tasks.registering", finding.rule)
        assertEquals(1, finding.line)
    }

    @Test
    fun `the by tasks named delegate is flagged`() {
        val finding =
            DeprecatedBuildScriptAudit.audit("build.gradle.kts", """val t by tasks.named("x")""").single()

        assertEquals("by-tasks.named", finding.rule)
    }

    @Test
    fun `buildDir is flagged but buildDirectory is not`() {
        val flagged = DeprecatedBuildScriptAudit.audit("build.gradle.kts", "buildDir = file(\"out\")").single()
        assertEquals("buildDir", flagged.rule)

        assertTrue(
            DeprecatedBuildScriptAudit.audit("build.gradle.kts", "layout.buildDirectory.dir(\"out\")").isEmpty(),
        )
    }

    @Test
    fun `kotlinOptions is flagged`() {
        val finding = DeprecatedBuildScriptAudit.audit("build.gradle.kts", "kotlinOptions { jvmTarget = \"25\" }").single()
        assertEquals("kotlinOptions", finding.rule)
    }

    @Test
    fun `comment lines are ignored`() {
        val content =
            """
            // never use buildDir here
            * KDoc mention of tasks.registering
            /* block comment with kotlinOptions */
            """.trimIndent()

        assertTrue(DeprecatedBuildScriptAudit.audit("build.gradle.kts", content).isEmpty())
    }

    @Test
    fun `a line can carry several findings`() {
        val findings =
            DeprecatedBuildScriptAudit.audit("build.gradle.kts", "buildDir = file(\"x\"); kotlinOptions { }")

        assertEquals(setOf("buildDir", "kotlinOptions"), findings.map { it.rule }.toSet())
    }

    @Test
    fun `advice is actionable per rule`() {
        assertTrue(DeprecatedBuildScriptAudit.adviceFor("buildDir").contains("layout.buildDirectory"))
        assertTrue(DeprecatedBuildScriptAudit.adviceFor("kotlinOptions").contains("compilerOptions"))
    }
}
