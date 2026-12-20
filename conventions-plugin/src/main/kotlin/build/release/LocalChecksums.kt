package build.release

import java.io.File
import java.security.MessageDigest

/**
 * GBL-028 US-3 — the publisher's **local artefact map**, the missing input of
 * the checksum proof.
 *
 * `awaitPropagation` proves the files exist (200); it cannot prove they are the
 * ones we built. US-3 compares the served `.sha256` to the SHA-256 of the
 * artefact the publisher produced, so the chain is *local ↔ served* (served ↔
 * its own checksum would be circular).
 *
 * The map is an explicit manifest (`build/workspace/checksums-local.yml`),
 * written by `recordLocalChecksums` from a Maven-layout staging directory. The
 * format is deliberately hand-parseable: no YAML dependency in the build logic.
 */
object LocalChecksums {

    const val FORMAT_VERSION = 1

    /**
     * The files a train claims (GBL-026 US-2): the POM, the Gradle module and
     * the primary JAR. Secondary artefacts (`-sources`, `-javadoc`) are served
     * but not part of the integrity contract in v1.
     */
    val EXTENSIONS: List<String> = listOf(".pom", ".module", ".jar")

    /** One published file and the SHA-256 of the bytes we built. */
    data class FileHash(val file: String, val sha256: String)

    /** One artefact: its coordinate and every file the publisher wrote. */
    data class Artifact(val alias: String, val coordinate: String, val files: List<FileHash>)

    /** A served `.sha256` document (Central serves `<hex>  <file>` or a bare hex). */
    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun sha256(file: File): String = sha256(file.readBytes())

    /** First 64-hex token, lower-cased; `null` when the served text is unreadable. */
    fun servedHash(text: String): String? = HEX.find(text)?.value?.lowercase()

    private val HEX = Regex("\\b[0-9a-fA-F]{64}\\b")

    /**
     * GBL-028 US-3 — one file's verdict: `null` when the served checksum equals
     * the local one, otherwise a finding naming both sides.
     */
    fun verdict(
        file: FileHash,
        servedStatus: Int,
        servedText: String?,
    ): String? {
        if (servedStatus != 200) return "${file.file}: served .sha256 answered $servedStatus"
        val served = servedText?.let { servedHash(it) }
        if (served == null) return "${file.file}: served .sha256 is unreadable"
        if (!served.equals(file.sha256, ignoreCase = true)) {
            return "${file.file}: served $served, built ${file.sha256}"
        }
        return null
    }

    /** Every file of every artefact must match; the finding list is sorted. */
    fun verify(
        artifacts: List<Artifact>,
        served: Map<String, Pair<Int, String?>>,
    ): List<String> {
        val findings = mutableListOf<String>()
        artifacts.forEach { artifact ->
            artifact.files.forEach { file ->
                val key = key(artifact, file)
                val (status, text) = served[key] ?: (0 to null)
                verdict(file, status, text)?.let { findings += "${artifact.alias}: $it" }
            }
        }
        return findings.sorted()
    }

    /** Stable probe key (`alias:file`) shared by the task and its tests. */
    fun key(
        artifact: Artifact,
        file: FileHash,
    ): String = "${artifact.alias}:${file.file}"

    fun render(artifacts: List<Artifact>): String =
        buildString {
            appendLine("version: $FORMAT_VERSION")
            appendLine("# GBL-028 US-3 — SHA-256 of the artefacts the publisher built.")
            appendLine("# Written by recordLocalChecksums; verified by verifyPublishedChecksum.")
            appendLine("artifacts:")
            artifacts.sortedBy { it.alias }.forEach { artifact ->
                appendLine("  ${artifact.alias}:")
                appendLine("    coordinate: ${artifact.coordinate}")
                appendLine("    files:")
                artifact.files.sortedBy { it.file }.forEach { file ->
                    appendLine("      - file: ${file.file}")
                    appendLine("        sha256: ${file.sha256.lowercase()}")
                }
            }
        }

    /** Inverse of [render]; unknown lines are ignored so the format can grow. */
    fun parse(text: String): List<Artifact> {
        val artifacts = mutableListOf<Artifact>()
        var alias: String? = null
        var coordinate: String? = null
        var files = mutableListOf<FileHash>()
        var currentFile: String? = null

        fun flush() {
            val currentAlias = alias ?: return
            val currentCoordinate = coordinate ?: return
            artifacts += Artifact(currentAlias, currentCoordinate, files)
            alias = null
            coordinate = null
            files = mutableListOf()
            currentFile = null
        }

        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            when {
                line.startsWith("#") || line.isEmpty() || line.startsWith("version:") ||
                    line == "artifacts:" || line == "files:" -> Unit
                raw.startsWith("  ") && !raw.startsWith("    ") && line.endsWith(":") -> {
                    flush()
                    alias = line.removeSuffix(":")
                }
                line.startsWith("coordinate:") -> coordinate = line.removePrefix("coordinate:").trim()
                line.startsWith("- file:") -> currentFile = line.removePrefix("- file:").trim()
                line.startsWith("sha256:") -> {
                    val file = currentFile
                    if (file != null) {
                        files += FileHash(file, line.removePrefix("sha256:").trim().lowercase())
                        currentFile = null
                    }
                }
            }
        }
        flush()
        return artifacts
    }
}
