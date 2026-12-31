package build.guards

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GuardDuplicationAuditTest {

    @Test
    fun `a local plugin publication guard is flagged`() {
        val findings =
            GuardDuplicationAudit.audit(
                "src/test/kotlin/codebase/CodebasePluginPublicationTest.kt",
                "class CodebasePluginPublicationTest { }",
            )

        assertEquals(1, findings.size)
        val finding = findings.single()
        assertEquals("plugin-publication-guard-duplicate", finding.code)
        assertTrue(finding.message.contains("verifyPublishedPin"))
        assertEquals(1, finding.line)
    }

    @Test
    fun `a local published pom characterization is flagged`() {
        val findings =
            GuardDuplicationAudit.audit(
                "src/test/kotlin/PublishedPomCharacterizationTest.kt",
                "package x\nclass PublishedPomCharacterizationTest",
            )

        assertEquals(1, findings.size)
        assertEquals("published-pom-guard-duplicate", findings.single().code)
        assertEquals(2, findings.single().line)
    }

    @Test
    fun `a local cucumber shard coverage test is flagged`() {
        val findings =
            GuardDuplicationAudit.audit(
                "src/test/kotlin/BakeryCucumberShardCoverageTest.kt",
                "class BakeryCucumberShardCoverageTest",
            )

        assertEquals(1, findings.size)
        assertEquals("shard-coverage-guard-duplicate", findings.single().code)
    }

    @Test
    fun `a convention functional test is not a duplicate`() {
        val findings =
            GuardDuplicationAudit.audit(
                "src/functionalTest/kotlin/ShardCoverageConventionsFunctionalTest.kt",
                "class ShardCoverageConventionsFunctionalTest",
            )

        assertTrue(findings.isEmpty())
    }

    @Test
    fun `comment lines are ignored`() {
        val findings =
            GuardDuplicationAudit.audit(
                "src/test/kotlin/Doc.kt",
                "// class CodebasePluginPublicationTest\n/* class PublishedPomCharacterizationTest */",
            )

        assertTrue(findings.isEmpty())
    }
}
