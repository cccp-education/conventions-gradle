package build.pin

import build.WorkspaceBomPin
import java.io.File

/** A single finding of the workspace-bom pin audit. */
data class WorkspaceBomPinFinding(
    val path: String,
    val line: Int,
    val message: String,
) {
    fun render(): String = if (line > 0) "$path:$line: $message" else "$path: $message"
}

/** Result of auditing one consumer project. */
data class WorkspaceBomPinAuditResult(
    val expectedVersion: String,
    val analyzedFiles: Int,
    val findings: List<WorkspaceBomPinFinding>,
) {
    val ok: Boolean get() = findings.isEmpty()
}

/**
 * EPIC transverse pins BOM (S-110) — pure audit of a consumer project's
 * workspace-bom pin.
 *
 * Two rules:
 *  * build scripts (`build.gradle.kts`, `settings.gradle.kts`,
 *    `gradle.properties`, `gradle/libs.versions.toml`) must not carry a
 *    versioned `workspace-bom` coordinate literal
 *    (`education.cccp:workspace-bom:<version>` or the JitPack relabelling) nor
 *    a `platform(...)` call pinning workspace-bom with a hardcoded version. A
 *    legitimate catalogue version declaration (`workspace-bom = "x.y.z"` under
 *    `[versions]`) is **not** a finding — the catalogue is the source of truth;
 *  * lockfiles (`gradle.lockfile`, `settings-gradle.lockfile`) must not pin
 *    `workspace-bom` or `workspace-catalog` to a version different from the
 *    expected one.
 *
 * Anti-vacuity: a blank expected version or zero analysed file is an explicit
 * finding, never a silent pass. The domain has no Gradle dependency, so every
 * rule is unit-testable on in-memory fixtures and with a real directory.
 */
object WorkspaceBomPinAudit {

    val SCANNED_FILES: List<String> =
        listOf(
            "build.gradle.kts",
            "settings.gradle.kts",
            "gradle.properties",
            "gradle/libs.versions.toml",
        )

    val LOCK_FILES: List<String> = listOf("gradle.lockfile", "settings-gradle.lockfile")

    val ALL_FILES: List<String> = SCANNED_FILES + LOCK_FILES

    private val CENTRAL_COORDINATE =
        Regex("""education\.cccp:workspace-bom:v?\d[^\s"'()),]*""")

    private val JITPACK_COORDINATE =
        Regex("""com\.github\.cccp-education\.workspace-bom:workspace-bom:v?\d[^\s"'()),]*""")

    private val PLATFORM_CALL =
        Regex("""\b(?:enforced)?[Pp]latform\s*\([^\n)]*workspace-bom""")

    private val QUOTED_VERSION = Regex("""["']v?\d[^"']*["']""")

    private val LOCK_ENTRY = Regex("""^([^:\s=]+):([^:\s=]+):([^=\s]+)(?:=.*)?$""")

    private val LOCKED_GROUPS =
        setOf("education.cccp", "com.github.cccp-education.workspace-bom")

    private val LOCKED_ARTIFACTS = setOf("workspace-bom", "workspace-catalog")

    private val VERSION_ENTRY =
        Regex("""^["']?(?:workspace-bom|workspace_bom)["']?\s*=\s*["']([^"']+)["']""")

    /**
     * Audits the given relative-path → content map. Only the known build files
     * and lockfiles are considered; the expected version comes from the caller
     * (source of truth resolved by the Gradle layer).
     */
    fun audit(
        contents: Map<String, String>,
        expectedVersion: String,
    ): WorkspaceBomPinAuditResult {
        val expected = expectedVersion.trim()
        val normalizedExpected = WorkspaceBomPin.normalize(expected)
        val findings = mutableListOf<WorkspaceBomPinFinding>()

        if (expected.isEmpty()) {
            findings +=
                WorkspaceBomPinFinding(
                    path = "<expected-version>",
                    line = 0,
                    message =
                        "expected workspace-bom version is missing or blank " +
                            "(source of truth: ws catalog or gradle/libs.versions.toml) — refusing a vacuous pass",
                )
        }

        val analyzed = contents.keys.count { it in ALL_FILES }
        if (analyzed == 0) {
            findings +=
                WorkspaceBomPinFinding(
                    path = "<project>",
                    line = 0,
                    message =
                        "no build file analyzed (expected at least one of ${ALL_FILES.joinToString(", ")}) — " +
                            "refusing a vacuous pass",
                )
        }

        SCANNED_FILES.forEach { path ->
            val raw = contents[path] ?: return@forEach
            val masked = maskComments(path, raw)
            masked.lines().forEachIndexed { index, line ->
                val lineNumber = index + 1
                val literals =
                    (CENTRAL_COORDINATE.findAll(line) + JITPACK_COORDINATE.findAll(line))
                        .map { it.value }
                        .distinct()
                        .toList()
                if (literals.isNotEmpty()) {
                    literals.forEach { literal ->
                        findings +=
                            WorkspaceBomPinFinding(
                                path = path,
                                line = lineNumber,
                                message =
                                    "hardcoded workspace-bom coordinate literal '$literal' — " +
                                        "use the channel-aware helper or the version catalogue",
                            )
                    }
                } else if (PLATFORM_CALL.containsMatchIn(line) && QUOTED_VERSION.containsMatchIn(line)) {
                    findings +=
                        WorkspaceBomPinFinding(
                            path = path,
                            line = lineNumber,
                            message =
                                "platform(...) pins workspace-bom with a hardcoded version — " +
                                    "use the channel-aware helper or the version catalogue",
                        )
                }
            }
        }

        LOCK_FILES.forEach { path ->
            val raw = contents[path] ?: return@forEach
            raw.lines().forEachIndexed { index, line ->
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEachIndexed
                val entry = LOCK_ENTRY.find(trimmed) ?: return@forEachIndexed
                val group = entry.groupValues[1]
                val artifact = entry.groupValues[2]
                val version = entry.groupValues[3]
                if (group !in LOCKED_GROUPS || artifact !in LOCKED_ARTIFACTS) {
                    return@forEachIndexed
                }
                if (expected.isNotEmpty() && WorkspaceBomPin.normalize(version) != normalizedExpected) {
                    findings +=
                        WorkspaceBomPinFinding(
                            path = path,
                            line = index + 1,
                            message =
                                "lockfile pins $group:$artifact at '$version' " +
                                    "but expected '$expected'",
                        )
                }
            }
        }

        return WorkspaceBomPinAuditResult(
            expectedVersion = expected,
            analyzedFiles = analyzed,
            findings =
                findings.sortedWith(
                    compareBy({ it.path }, { it.line }, { it.message }),
                ),
        )
    }

    /** Audits a real project directory (the known build files and lockfiles that exist). */
    fun auditDirectory(
        root: File,
        expectedVersion: String,
    ): WorkspaceBomPinAuditResult {
        val contents = linkedMapOf<String, String>()
        ALL_FILES.forEach { relative ->
            val file = File(root, relative)
            if (file.isFile) contents[relative] = file.readText()
        }
        return audit(contents, expectedVersion)
    }

    /**
     * Reads `[versions].workspace-bom` from a Gradle TOML version catalogue.
     * Scoped to the `[versions]` section so a module/alias in `[libraries]`
     * can never be mistaken for the version source of truth.
     */
    fun expectedVersionFromToml(content: String): String? {
        var inVersions = false
        var found: String? = null
        content.lines().forEach { raw ->
            val line = stripTomlComment(raw).trim()
            if (line.isEmpty()) return@forEach
            if (line.startsWith("[") && line.endsWith("]")) {
                inVersions = line.removePrefix("[").removeSuffix("]").trim() == "versions"
                return@forEach
            }
            if (!inVersions) return@forEach
            val match = VERSION_ENTRY.find(line) ?: return@forEach
            val value = match.groupValues[1].trim()
            if (value.isNotEmpty()) found = value
        }
        return found
    }

    private fun maskComments(
        path: String,
        content: String,
    ): String {
        val name = path.substringAfterLast('/').lowercase()
        return when {
            name.endsWith(".kts") || name.endsWith(".gradle") -> maskSlashComments(content)
            name.endsWith(".toml") -> maskTomlComments(content)
            name.endsWith(".properties") -> maskPropertiesComments(content)
            else -> content
        }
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

    private fun maskTomlComments(source: String): String {
        val out = StringBuilder(source.length)
        var index = 0
        var inDouble = false
        var inSingle = false
        while (index < source.length) {
            val current = source[index]
            when {
                inDouble -> {
                    out.append(current)
                    if (current == '\\' && index + 1 < source.length) {
                        out.append(source[index + 1])
                        index += 2
                        continue
                    }
                    if (current == '"') inDouble = false
                    index++
                }
                inSingle -> {
                    out.append(current)
                    if (current == '\'') inSingle = false
                    index++
                }
                current == '"' -> {
                    inDouble = true
                    out.append(current)
                    index++
                }
                current == '\'' -> {
                    inSingle = true
                    out.append(current)
                    index++
                }
                current == '#' -> {
                    while (index < source.length && source[index] != '\n') {
                        out.append(' ')
                        index++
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

    private fun maskPropertiesComments(source: String): String =
        source.split("\n").joinToString("\n") { line ->
            val trimmed = line.trimStart()
            if (trimmed.startsWith("#") || trimmed.startsWith("!")) {
                " ".repeat(line.length)
            } else {
                line
            }
        }

    private fun stripTomlComment(line: String): String {
        var inDouble = false
        var inSingle = false
        line.forEachIndexed { index, character ->
            when {
                character == '#' && !inDouble && !inSingle -> return line.substring(0, index)
                character == '"' && !inSingle -> inDouble = !inDouble
                character == '\'' && !inDouble -> inSingle = !inSingle
            }
        }
        return line
    }
}
