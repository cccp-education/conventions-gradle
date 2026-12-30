package build.workspace

import java.io.File

/** A single finding of the Central Portal centralization audit. */
data class CentralPortalSettingsFinding(
    val path: String,
    val line: Int,
    val message: String,
) {
    fun render(): String = if (line > 0) "$path:$line: $message" else "$path: $message"
}

/** Result of auditing a consumer's settings script. */
data class CentralPortalSettingsAuditResult(
    val analyzedFiles: Int,
    val findings: List<CentralPortalSettingsFinding>,
) {
    val ok: Boolean get() = findings.isEmpty()
}

/**
 * CNV-25 (S-111) — pure rollout guard for the Central Portal (nmcp)
 * centralization.
 *
 * Scans `settings.gradle.kts` / `settings.gradle` and flags local adherences
 * that must move to the `education.cccp.build.workspace` settings convention:
 *  * a local `nmcpSettings { ... }` block;
 *  * a local `com.gradleup.nmcp.settings` plugin declaration;
 *  * a local `globalProps` / `ossrhUsername` / `ossrhPassword` block.
 *
 * Comments are masked so a commented-out legacy block is not a finding — the
 * plugin id inside string literals stays visible so a real declaration is
 * caught. Anti-vacuity: a missing settings file or an empty settings file is an
 * explicit finding, never a silent pass. No Gradle dependency: every rule is
 * unit-testable on in-memory fixtures and on a real directory.
 */
object CentralPortalSettingsAudit {

    val SETTINGS_FILES: List<String> = listOf("settings.gradle.kts", "settings.gradle")

    private val NMCP_SETTINGS_BLOCK = Regex("""\bnmcpSettings\s*\{""")

    private val NMCP_PLUGIN_ID = Regex("""com\.gradleup\.nmcp\.settings""")

    private val LOCAL_OSSHRH = Regex("""\b(?:globalProps|ossrhUsername|ossrhPassword)\b""")

    /** Audits the given relative-path → content map (settings scripts only). */
    fun audit(contents: Map<String, String>): CentralPortalSettingsAuditResult {
        val findings = mutableListOf<CentralPortalSettingsFinding>()
        val analyzed = contents.keys.count { it in SETTINGS_FILES }

        if (analyzed == 0) {
            findings +=
                CentralPortalSettingsFinding(
                    path = "<project>",
                    line = 0,
                    message =
                        "no settings file analyzed (expected at least one of " +
                            "${SETTINGS_FILES.joinToString(", ")}) — refusing a vacuous pass",
                )
        }

        SETTINGS_FILES.forEach { path ->
            val raw = contents[path] ?: return@forEach
            if (raw.isBlank()) {
                findings +=
                    CentralPortalSettingsFinding(
                        path = path,
                        line = 0,
                        message = "settings file is empty — refusing a vacuous pass",
                    )
                return@forEach
            }
            val masked = maskSlashComments(raw)
            masked.lines().forEachIndexed { index, line ->
                val lineNumber = index + 1
                if (NMCP_SETTINGS_BLOCK.containsMatchIn(line)) {
                    findings +=
                        CentralPortalSettingsFinding(
                            path = path,
                            line = lineNumber,
                            message =
                                "local 'nmcpSettings { ... }' block — Central Portal settings are " +
                                    "centralized by education.cccp.build.workspace (use workspaceConventions)",
                        )
                }
                if (NMCP_PLUGIN_ID.containsMatchIn(line)) {
                    findings +=
                        CentralPortalSettingsFinding(
                            path = path,
                            line = lineNumber,
                            message =
                                "local 'com.gradleup.nmcp.settings' plugin declaration — the settings " +
                                    "convention applies and configures nmcp by default",
                        )
                }
                if (LOCAL_OSSHRH.containsMatchIn(line)) {
                    findings +=
                        CentralPortalSettingsFinding(
                            path = path,
                            line = lineNumber,
                            message =
                                "local ossrh credentials/globalProps block — resolution is centralized " +
                                    "(~/.gradle/gradle.properties, optional workspaceConventions overrides)",
                        )
                }
            }
        }

        return CentralPortalSettingsAuditResult(
            analyzedFiles = analyzed,
            findings =
                findings.sortedWith(
                    compareBy({ it.path }, { it.line }, { it.message }),
                ),
        )
    }

    /** Audits a real project directory (its existing settings scripts). */
    fun auditDirectory(root: File): CentralPortalSettingsAuditResult {
        val contents = linkedMapOf<String, String>()
        SETTINGS_FILES.forEach { relative ->
            val file = File(root, relative)
            if (file.isFile) contents[relative] = file.readText()
        }
        return audit(contents)
    }

    private fun maskSlashComments(source: String): String {
        val out = StringBuilder(source.length)
        var index = 0
        while (index < source.length) {
            val current = source[index]
            when {
                current == '/' && source.getOrNull(index + 1) == '/' -> {
                    while (index < source.length && source[index] != '\n') index++
                }
                current == '/' && source.getOrNull(index + 1) == '*' -> {
                    out.append(' ')
                    out.append(' ')
                    index += 2
                    while (
                        index < source.length &&
                        !(source[index] == '*' && source.getOrNull(index + 1) == '/')
                    ) {
                        out.append(if (source[index] == '\n') '\n' else ' ')
                        index++
                    }
                    if (index < source.length) {
                        out.append(' ')
                        out.append(' ')
                        index += 2
                    }
                }
                current == '"' -> {
                    out.append(current)
                    index++
                    while (index < source.length) {
                        val character = source[index]
                        out.append(character)
                        index++
                        if (character == '\\') {
                            if (index < source.length) {
                                out.append(source[index])
                                index++
                            }
                        } else if (character == '"') {
                            break
                        }
                    }
                }
                else -> {
                    out.append(current)
                    index++
                }
            }
        }
        return out.toString()
    }
}
