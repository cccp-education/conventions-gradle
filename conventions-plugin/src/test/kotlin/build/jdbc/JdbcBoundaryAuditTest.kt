package build.jdbc

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * GBL-034 US-1 — fixtures RED/GREEN of the JDBC boundary audit.
 */
class JdbcBoundaryAuditTest {

    @Test
    fun `a clean source has no finding`() {
        val content =
            """
            package demo
            import io.r2dbc.spi.ConnectionFactory
            class Repository(private val factory: ConnectionFactory)
            """.trimIndent()

        assertTrue(JdbcBoundaryAudit.audit("src/main/kotlin/Repo.kt", content).isEmpty())
    }

    @Test
    fun `DriverManager is flagged`() {
        val content = "val connection = DriverManager.getConnection(url)"

        val finding = JdbcBoundaryAudit.audit("src/main/kotlin/Legacy.kt", content).single()
        assertEquals("DriverManager", finding.token)
        assertEquals(1, finding.line)
        assertEquals("src/main/kotlin/Legacy.kt:1: DriverManager", finding.render())
    }

    @Test
    fun `a jdbc postgresql url is flagged`() {
        val content = """val url = "jdbc:postgresql://localhost:5432/codex""""

        val finding = JdbcBoundaryAudit.audit("src/main/kotlin/PgVectorConfig.kt", content).single()
        assertEquals("jdbc:postgresql", finding.token)
    }

    @Test
    fun `a java sql import is flagged`() {
        val content = "import java.sql.Connection"

        val finding = JdbcBoundaryAudit.audit("src/main/kotlin/Legacy.kt", content).single()
        assertEquals("import java.sql", finding.token)
    }

    @Test
    fun `a javax sql import is flagged`() {
        val finding = JdbcBoundaryAudit.audit("src/main/kotlin/Legacy.kt", "import javax.sql.DataSource").single()
        assertEquals("javax.sql", finding.token)
    }

    @Test
    fun `the postgres jdbc driver is flagged`() {
        val finding = JdbcBoundaryAudit.audit("src/main/kotlin/Legacy.kt", "import org.postgresql.Driver").single()
        assertEquals("org.postgresql.", finding.token)
    }

    @Test
    fun `a token in a line comment is ignored`() {
        val content = "// never use DriverManager or java.sql here"

        assertTrue(JdbcBoundaryAudit.audit("src/main/kotlin/Legacy.kt", content).isEmpty())
    }

    @Test
    fun `a token in a block comment is ignored without shifting line numbers`() {
        val content =
            """
            /*
             * DriverManager and jdbc:postgresql
             */
            val forbidden = DriverManager
            """.trimIndent()

        val finding = JdbcBoundaryAudit.audit("src/main/kotlin/Legacy.kt", content).single()
        assertEquals("DriverManager", finding.token)
        assertEquals(4, finding.line)
    }

    @Test
    fun `an excluded path yields no finding`() {
        val content = "val connection = DriverManager.getConnection(url)"

        val findings = JdbcBoundaryAudit.audit("src/test/kotlin/Legacy.kt", content, listOf("**/test/**"))

        assertTrue(findings.isEmpty())
    }

    @Test
    fun `a directory exclusion respects the double star glob`() {
        val content = "import java.sql.Connection"

        assertTrue(
            JdbcBoundaryAudit.audit("src/main/kotlin/generated/Legacy.kt", content, listOf("**/generated/**"))
                .isEmpty(),
        )
        assertEquals(
            1,
            JdbcBoundaryAudit
                .audit("src/main/kotlin/domain/Legacy.kt", content, listOf("**/generated/**"))
                .size,
        )
    }

    @Test
    fun `a single-star exclusion stays inside one segment`() {
        val content = "import java.sql.Connection"

        assertTrue(
            JdbcBoundaryAudit
                .audit("src/main/kotlin/Legacy.kt", content, listOf("src/main/kotlin/*.kt"))
                .isEmpty(),
        )
        assertTrue(
            JdbcBoundaryAudit
                .audit("src/main/kotlin/nested/Legacy.kt", content, listOf("src/main/kotlin/*.kt"))
                .isNotEmpty(),
        )
    }

    @Test
    fun `findings are sorted and de-duplicated`() {
        val content =
            """
            val a = DriverManager
            val b = DriverManager
            val c = DriverManager
            """.trimIndent()

        val findings = JdbcBoundaryAudit.audit("src/main/kotlin/Legacy.kt", content)

        assertEquals(listOf(1, 2, 3), findings.map { it.line })
        assertEquals(findings.size, findings.distinct().size)
    }

    @Test
    fun `a line with repeated tokens yields one finding per token`() {
        val content = "DriverManager.getConnection(\"jdbc:postgresql://localhost/db\")"

        val tokens = JdbcBoundaryAudit.audit("src/main/kotlin/Legacy.kt", content).map { it.token }.toSet()

        assertEquals(setOf("DriverManager", "jdbc:postgresql"), tokens)
    }
}
