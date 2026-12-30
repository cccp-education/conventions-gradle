package build.workspace

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CentralPortalSettingsTest {

    @Test
    fun `defaults are empty credentials and automatic publishing`() {
        val values = CentralPortalSettings.resolve(WorkspaceSettingsExtension(), emptyMap())

        assertEquals("", values.username)
        assertEquals("", values.password)
        assertEquals("AUTOMATIC", values.publishingType)
    }

    @Test
    fun `global gradle properties supply credentials by default`() {
        val values =
            CentralPortalSettings.resolve(
                WorkspaceSettingsExtension(),
                mapOf("ossrhUsername" to "global-user", "ossrhPassword" to "global-pass"),
            )

        assertEquals("global-user", values.username)
        assertEquals("global-pass", values.password)
        assertEquals("AUTOMATIC", values.publishingType)
    }

    @Test
    fun `extension overrides global properties and publishing type`() {
        val extension =
            WorkspaceSettingsExtension().apply {
                centralPortalUsername = "ext-user"
                centralPortalPassword = "ext-pass"
                centralPortalPublishingType = "USER_MANAGED"
            }

        val values =
            CentralPortalSettings.resolve(
                extension,
                mapOf("ossrhUsername" to "global-user", "ossrhPassword" to "global-pass"),
            )

        assertEquals("ext-user", values.username)
        assertEquals("ext-pass", values.password)
        assertEquals("USER_MANAGED", values.publishingType)
    }

    @Test
    fun `blank publishing type falls back to automatic`() {
        val extension = WorkspaceSettingsExtension().apply { centralPortalPublishingType = "   " }

        val values = CentralPortalSettings.resolve(extension, emptyMap())

        assertEquals("AUTOMATIC", values.publishingType)
    }

    @Test
    fun `extension fields default to null and are writable`() {
        val extension = WorkspaceSettingsExtension()

        assertNull(extension.centralPortalUsername)
        assertNull(extension.centralPortalPassword)
        assertNull(extension.centralPortalPublishingType)

        extension.centralPortalUsername = "u"
        extension.centralPortalPassword = "p"
        extension.centralPortalPublishingType = "AUTOMATIC"

        assertEquals("u", extension.centralPortalUsername)
        assertEquals("p", extension.centralPortalPassword)
        assertEquals("AUTOMATIC", extension.centralPortalPublishingType)
    }

    @Test
    fun `global properties file is read and a missing file yields an empty map`() {
        val home = File.createTempFile("cccp-home-", "").let { file ->
            file.delete()
            file.mkdirs()
            file
        }
        try {
            assertTrue(CentralPortalSettings.readGlobalProperties(home).isEmpty())

            val gradleDir = File(home, ".gradle").apply { mkdirs() }
            File(gradleDir, "gradle.properties").writeText(
                "ossrhUsername=file-user\nossrhPassword=file-pass\n",
            )

            val properties = CentralPortalSettings.readGlobalProperties(home)

            assertEquals("file-user", properties["ossrhUsername"])
            assertEquals("file-pass", properties["ossrhPassword"])
        } finally {
            home.deleteRecursively()
        }
    }

    @Test
    fun `resolved values do not expose credentials in toString`() {
        val values =
            CentralPortalValues(
                username = "secret-user",
                password = "secret-pass",
                publishingType = "AUTOMATIC",
            )

        val rendered = values.toString()

        assertTrue(rendered.contains("<redacted>"), rendered)
        assertTrue(!rendered.contains("secret-user"), rendered)
        assertTrue(!rendered.contains("secret-pass"), rendered)
    }
}
