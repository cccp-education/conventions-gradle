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

    @Test
    fun `v2_1 ivy layout data is carried and trimmed`() {
        val repository =
            WorkspaceExtraRepository.of(
                name = " Node.js ",
                url = " https://nodejs.org/dist/ ",
                kind = " ivy ",
                artifactPattern = " v[revision]/[artifact](-v[revision]-[classifier]).[ext] ",
                metadataSourcesArtifact = true,
                includeModule = " org.nodejs:node ",
            )

        assertEquals("Node.js", repository.name)
        assertEquals(WorkspaceExtraRepositories.IVY, repository.kind)
        assertEquals("v[revision]/[artifact](-v[revision]-[classifier]).[ext]", repository.artifactPattern)
        assertTrue(repository.metadataSourcesArtifact)
        assertEquals("org.nodejs:node", repository.includeModule)
    }

    @Test
    fun `v2_1 defaults are null or false`() {
        val repository = WorkspaceExtraRepository.of("example", "https://example.org/repo")

        assertEquals(null, repository.artifactPattern)
        assertEquals(false, repository.metadataSourcesArtifact)
        assertEquals(null, repository.includeModule)
    }

    @Test
    fun `v2_1 ivy layout data is rejected on maven repositories`() {
        assertFailsWith<IllegalArgumentException> {
            WorkspaceExtraRepository.of(
                name = "example",
                url = "https://example.org/repo",
                artifactPattern = "v[revision]/[artifact].[ext]",
            )
        }
        assertFailsWith<IllegalArgumentException> {
            WorkspaceExtraRepository.of(
                name = "example",
                url = "https://example.org/repo",
                includeModule = "org.nodejs:node",
            )
        }
    }

    @Test
    fun `v2_1 invalid includeModule is rejected`() {
        assertFailsWith<IllegalArgumentException> {
            WorkspaceExtraRepository.of(
                name = "Node.js",
                url = "https://nodejs.org/dist/",
                kind = "ivy",
                includeModule = "org.nodejs",
            )
        }
        assertFailsWith<IllegalArgumentException> {
            WorkspaceExtraRepository.of(
                name = "Node.js",
                url = "https://nodejs.org/dist/",
                kind = "ivy",
                includeModule = " :node",
            )
        }
    }

    @Test
    fun `extension DSL carries v2_1 ivy layout data`() {
        val extension = WorkspaceSettingsExtension()

        extension.extraRepository(
            name = "Node.js",
            url = "https://nodejs.org/dist/",
            kind = "ivy",
            artifactPattern = "v[revision]/[artifact](-v[revision]-[classifier]).[ext]",
            metadataSourcesArtifact = true,
            includeModule = "org.nodejs:node",
        )

        val repository = extension.extraRepositories.single()
        assertEquals(WorkspaceExtraRepositories.IVY, repository.kind)
        assertEquals("v[revision]/[artifact](-v[revision]-[classifier]).[ext]", repository.artifactPattern)
        assertTrue(repository.metadataSourcesArtifact)
        assertEquals("org.nodejs:node", repository.includeModule)
    }
}
