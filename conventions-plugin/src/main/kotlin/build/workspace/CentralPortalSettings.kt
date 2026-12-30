package build.workspace

import java.io.File
import java.util.Properties

/**
 * CNV-25 (S-111) — resolved Central Portal (nmcp) values.
 *
 * [toString] never exposes the credentials: the workspace convention logs
 * freely and a secret must not reach the terminal.
 */
data class CentralPortalValues(
    val username: String,
    val password: String,
    val publishingType: String,
) {
    override fun toString(): String =
        "CentralPortalValues(username=${if (username.isEmpty()) "<empty>" else "<redacted>"}, " +
            "password=${if (password.isEmpty()) "<empty>" else "<redacted>"}, " +
            "publishingType=$publishingType)"
}

/**
 * CNV-25 (S-111) — pure resolution of the Maven Central Portal (nmcp)
 * configuration centralized in the `education.cccp.build.workspace` settings
 * convention.
 *
 * Defaults preserve the historic repository-local block: credentials come from
 * `~/.gradle/gradle.properties` (`ossrhUsername` / `ossrhPassword`) with an
 * empty-string fallback so an isolated CI checkout still configures; when the
 * file is absent publishing fails later without credentials. Optional
 * `workspaceConventions` fields override each value. No secret is ever
 * hardcoded and [resolve] is a pure function on an in-memory properties map.
 */
object CentralPortalSettings {

    const val DEFAULT_PUBLISHING_TYPE: String = "AUTOMATIC"

    const val USERNAME_PROPERTY: String = "ossrhUsername"

    const val PASSWORD_PROPERTY: String = "ossrhPassword"

    const val DEFAULT_GLOBAL_PROPERTIES_PATH: String = ".gradle/gradle.properties"

    /**
     * Resolves username, password and publishing type from the settings
     * extension (highest precedence) then the global Gradle properties, then the
     * defaults (`""` for credentials, [DEFAULT_PUBLISHING_TYPE] for the type).
     */
    fun resolve(
        extension: WorkspaceSettingsExtension,
        globalProperties: Map<String, String>,
    ): CentralPortalValues {
        val username = extension.centralPortalUsername ?: globalProperties[USERNAME_PROPERTY] ?: ""
        val password = extension.centralPortalPassword ?: globalProperties[PASSWORD_PROPERTY] ?: ""
        val publishingType =
            extension.centralPortalPublishingType
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: DEFAULT_PUBLISHING_TYPE
        return CentralPortalValues(
            username = username,
            password = password,
            publishingType = publishingType,
        )
    }

    /** [Properties] convenience overload of [resolve]. */
    fun resolve(
        extension: WorkspaceSettingsExtension,
        globalProperties: Properties,
    ): CentralPortalValues =
        resolve(
            extension,
            globalProperties.stringPropertyNames().associateWith { name ->
                globalProperties.getProperty(name)
            },
        )

    /**
     * Reads `~/.gradle/gradle.properties` under [homeDirectory]. A missing file
     * yields an empty map (credentials fall back to `""`, never an error).
     */
    fun readGlobalProperties(homeDirectory: File): Map<String, String> {
        val file = File(homeDirectory, DEFAULT_GLOBAL_PROPERTIES_PATH)
        if (!file.isFile) return emptyMap()
        val properties = Properties()
        file.inputStream().use { properties.load(it) }
        return properties.stringPropertyNames().associateWith { name ->
            properties.getProperty(name)
        }
    }

    /** Reads the current user's `~/.gradle/gradle.properties`. */
    fun readGlobalProperties(): Map<String, String> =
        readGlobalProperties(File(System.getProperty("user.home")))
}
