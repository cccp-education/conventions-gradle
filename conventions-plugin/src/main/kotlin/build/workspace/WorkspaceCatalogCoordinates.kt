package build.workspace

/**
 * CNV-20.6 — pure projection of the publication channel onto the settings
 * coordinates. The channel is a property of the build (`-Pchannel=central|jitpack`),
 * never a branch: one version, one commit, two coordinate sets.
 *
 * Pure so it is unit-testable without a Gradle build.
 */
object WorkspaceCatalogCoordinates {
    const val CENTRAL_GROUP = "education.cccp"
    const val CENTRAL_CATALOG = "workspace-catalog"
    const val JITPACK_GROUP = "com.github.cccp-education.workspace-bom"
    const val JITPACK_CATALOG = "workspace-catalog"
    const val JITPACK_CONVENTIONS_MODULE =
        "com.github.cccp-education.conventions-gradle:conventions-plugin"

    fun normalizeChannel(raw: String?): String = if (raw == "jitpack") "jitpack" else "central"

    fun isJitpack(raw: String?): Boolean = normalizeChannel(raw) == "jitpack"

    fun catalogNotation(
        channel: String?,
        catalogVersion: String,
        jitpackVersion: String? = null,
    ): String =
        if (isJitpack(channel)) {
            "$JITPACK_GROUP:$JITPACK_CATALOG:${jitpackVersion ?: "v$catalogVersion"}"
        } else {
            "$CENTRAL_GROUP:$CENTRAL_CATALOG:$catalogVersion"
        }

    fun jitpackConventionsModule(version: String): String = "$JITPACK_CONVENTIONS_MODULE:$version"

    fun isConventionsPluginId(id: String): Boolean = id.startsWith("education.cccp.build.")
}
