package build.workspace

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** GBL-021 D21.2 — the propagation probe: lock/coordinates parsing and URLs. */
class PropagationProbeTest {

    private val lock =
        """
        version: 1
        train: t1
        artifacts:
          conventions-plugin:
            layer: N0
            coordinate: education.cccp.build:conventions-plugin:0.0.48
            tag: v0.0.48
            ref: ${"a".repeat(40)}
          workspace-catalog:
            layer: N0
            coordinate: education.cccp:workspace-catalog:0.0.247
            tag: v0.0.247
            ref: ${"b".repeat(40)}
        """.trimIndent() + "\n"

    @Test
    fun `the lock yields one artefact per coordinate`() {
        val artifacts = PropagationProbe.parseLock(lock)

        assertEquals(listOf("conventions-plugin", "workspace-catalog"), artifacts.map { it.alias })
        assertEquals("education.cccp:workspace-catalog:0.0.247", artifacts[1].coordinate)
    }

    @Test
    fun `explicit coordinates are accepted and the version is the tag`() {
        val artifacts = PropagationProbe.parseCoordinates("education.cccp.build:conventions-plugin:0.0.48, education.cccp:a:0.0.1")

        assertEquals(2, artifacts.size)
        assertEquals("0.0.48", artifacts.first().tag)
    }

    @Test
    fun `the central path mirrors the maven layout`() {
        assertEquals(
            "https://repo1.maven.org/maven2/education/cccp/build/conventions-plugin/0.0.48/conventions-plugin-0.0.48.pom",
            PropagationProbe.pomUrl("https://repo1.maven.org/maven2", "education.cccp.build:conventions-plugin:0.0.48"),
        )
        assertTrue(
            PropagationProbe.jarUrl("https://repo1.maven.org/maven2/", "education.cccp:a:0.0.1")
                .endsWith("/education/cccp/a/0.0.1/a-0.0.1.jar"),
        )
    }

    @Test
    fun `the summary is sorted and status-bearing`() {
        assertEquals(listOf("a: 200", "b: 404"), PropagationProbe.summarize(mapOf("b" to 404, "a" to 200)))
    }

    @Test
    fun `every required file is probed with its own per-file url`() {
        val files = PropagationProbe.files("https://repo1.maven.org/maven2", "education.cccp:a:0.0.1")

        assertEquals(PropagationProbe.REQUIRED_SUFFIXES.size, files.size)
        assertTrue(files.any { it.first == ".pom" })
        assertTrue(files.any { it.first == ".module" })
        assertTrue(files.any { it.first == ".jar" })
        assertTrue(files.any { it.first == ".pom.sha256" })
        assertTrue(files.any { it.first == ".pom.asc" })
        assertTrue(files.any { it.first == ".module.sha256" })
        assertTrue(files.any { it.first == ".module.asc" })
        assertTrue(files.any { it.first == ".jar.sha256" })
        assertTrue(files.any { it.first == ".jar.asc" })
        assertEquals(
            "https://repo1.maven.org/maven2/education/cccp/a/0.0.1/a-0.0.1.jar.sha256",
            PropagationProbe.fileUrl("https://repo1.maven.org/maven2", "education.cccp:a:0.0.1", ".jar.sha256"),
        )
    }

    @Test
    fun `an artefact is green only when every file is 200`() {
        assertEquals(200, PropagationProbe.aggregate(listOf(200, 200, 200)))
        assertEquals(404, PropagationProbe.aggregate(listOf(200, 404, 200)))
        assertEquals(0, PropagationProbe.aggregate(emptyList()))
    }
}
