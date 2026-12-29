package build.workspace

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class WorkspaceExtraRepositoryTest {

    @Test
    fun `default kind is maven`() {
        val repository = WorkspaceExtraRepository.of("example", "https://example.org/repo")

        assertEquals("example", repository.name)
        assertEquals("https://example.org/repo", repository.url)
        assertEquals(WorkspaceExtraRepositories.MAVEN, repository.kind)
    }

    @Test
    fun `kind is normalised case insensitively and trimmed`() {
        assertEquals(
            WorkspaceExtraRepositories.MAVEN,
            WorkspaceExtraRepositories.normalizeKind("  MAVEN "),
        )
        assertEquals(
            WorkspaceExtraRepositories.IVY,
            WorkspaceExtraRepositories.normalizeKind("Ivy"),
        )

        val repository =
            WorkspaceExtraRepository.of("  Node.js ", " https://nodejs.org/dist/ ", " IVY ")

        assertEquals("Node.js", repository.name)
        assertEquals("https://nodejs.org/dist/", repository.url)
        assertEquals(WorkspaceExtraRepositories.IVY, repository.kind)
    }

    @Test
    fun `blank name or url is rejected`() {
        assertFailsWith<IllegalArgumentException> {
            WorkspaceExtraRepository.of("  ", "https://example.org/repo")
        }
        assertFailsWith<IllegalArgumentException> {
            WorkspaceExtraRepository.of("example", " ")
        }
    }

    @Test
    fun `unknown kind is rejected`() {
        assertFailsWith<IllegalStateException> {
            WorkspaceExtraRepositories.normalizeKind("flatDir")
        }
        assertFailsWith<IllegalStateException> {
            WorkspaceExtraRepository.of("example", "https://example.org/repo", "flatDir")
        }
    }

    @Test
    fun `extension accumulates extra repositories through the DSL helper`() {
        val extension = WorkspaceSettingsExtension()

        assertTrue(extension.extraRepositories.isEmpty())

        extension.extraRepository("Node.js", "https://nodejs.org/dist/", "ivy")
        extension.extraRepository("example", "https://example.org/repo")

        assertEquals(2, extension.extraRepositories.size)
        assertEquals("Node.js", extension.extraRepositories[0].name)
        assertEquals(WorkspaceExtraRepositories.IVY, extension.extraRepositories[0].kind)
        assertEquals("example", extension.extraRepositories[1].name)
        assertEquals(WorkspaceExtraRepositories.MAVEN, extension.extraRepositories[1].kind)
    }
}
