package build.release

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** GBL-028 US-5 — SBOM derived from the POM, deterministic, verifiable. */
class SbomTest {

    private val provenance = "c".repeat(64)

    private val pom =
        """
        <project>
          <groupId>education.cccp</groupId>
          <artifactId>demo</artifactId>
          <version>1.2.3</version>
          <dependencyManagement>
            <dependencies>
              <dependency>
                <groupId>org.managed</groupId>
                <artifactId>pinned</artifactId>
                <version>9.9.9</version>
              </dependency>
            </dependencies>
          </dependencyManagement>
          <dependencies>
            <dependency>
              <groupId>org.b</groupId>
              <artifactId>bee</artifactId>
              <version>2.0.0</version>
            </dependency>
            <dependency>
              <groupId>org.a</groupId>
              <artifactId>ay</artifactId>
              <version>1.0.0</version>
            </dependency>
            <dependency>
              <groupId>org.managed</groupId>
              <artifactId>managed-no-version</artifactId>
            </dependency>
          </dependencies>
        </project>
        """.trimIndent()

    @Test
    fun `the SBOM lists the direct versioned dependencies of the project, sorted`() {
        val bom = Sbom.parsePom(pom)

        assertEquals(listOf("org.a:ay:1.0.0", "org.b:bee:2.0.0"), bom.components.map { "${it.group}:${it.name}:${it.version}" })
        assertEquals("education.cccp:demo:1.2.3", bom.coordinate)
    }

    @Test
    fun `the render is deterministic and carries the provenance`() {
        val bom = Sbom.parsePom(pom)

        val first = Sbom.render(bom, provenance)
        val second = Sbom.render(bom, provenance)

        assertEquals(first, second)
        assertTrue(first.contains("\"specVersion\": \"1.5\""), first)
        assertEquals(provenance, Sbom.parseProvenance(first))
        assertEquals(bom.components, Sbom.parseComponents(first))
    }

    @Test
    fun `no provenance property when the lock is absent`() {
        val rendered = Sbom.render(Sbom.parsePom(pom), null)

        assertEquals(null, Sbom.parseProvenance(rendered))
        assertTrue(!rendered.contains("cccp:sources.lock.sha256"), rendered)
    }

    @Test
    fun `verify accepts a matching SBOM`() {
        val bom = Sbom.parsePom(pom)

        assertTrue(Sbom.verify(bom, Sbom.render(bom, provenance), provenance).isEmpty())
    }

    @Test
    fun `verify reports a missing, an undeclared component and a drifted provenance`() {
        val bom = Sbom.parsePom(pom)
        val tampered =
            Sbom.render(
                Sbom.Bom(bom.coordinate, listOf(bom.components.first(), Sbom.Component("org.x", "extra", "3.3.3"))),
                provenance,
            )

        val findings = Sbom.verify(bom, tampered, "d".repeat(64))

        assertTrue(findings.any { it.contains("missing component org.b:bee") }, findings.toString())
        assertTrue(findings.any { it.contains("undeclared component org.x:extra") }, findings.toString())
        assertTrue(findings.any { it.contains("provenance") }, findings.toString())
    }
}
