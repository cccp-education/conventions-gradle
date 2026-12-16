package build.sources

/**
 * GBL-017 US-1 — semantic audit of the provenance manifest and of the lock.
 *
 * The manifest is the single place that says *where* each internal artefact comes
 * from (repo, sub-directory, layer, mode). It is checked against the version
 * catalogue in both directions: a manifest entry must exist in the catalogue, and
 * every internal catalogue alias must have an entry. The lock is checked for
 * pinned refs only.
 *
 * Pure: files are injected as text, so the policy is unit-testable without Gradle
 * and without reading another repository (the D5-RACE lesson).
 */
object SourceManifestAudit {

    private val GROUP = Regex("[a-z][a-z0-9]*(\\.[a-z0-9]+)*")
    private val REPO = Regex("https://github\\.com/cccp-education/[a-z0-9-]+")
    private val SHA = Regex("[0-9a-f]{40}")
    private val TAG = Regex("v\\d+\\.\\d+\\.\\d+")
    private val LAYERS = setOf("N0", "N1", "N2", "N3", "N4")
    private val MODES = setOf("source", "artifact", "auto")

    /** Structural and bidirectional findings of the manifest. Empty means valid. */
    fun auditManifest(
        manifest: SourceManifest,
        catalogueAliases: Set<String>,
    ): List<String> {
        val findings = mutableListOf<String>()
        findings += manifest.errors
        if (manifest.version != SourceManifest.SUPPORTED_VERSION) {
            findings += "manifest version must be ${SourceManifest.SUPPORTED_VERSION} (was ${manifest.version})"
        }
        if (manifest.entries.isEmpty()) findings += "manifest declares no artefact"

        for ((alias, entry) in manifest.entries) {
            if (!GROUP.matches(entry.group)) findings += "$alias: invalid group '${entry.group}'"
            if (entry.name.isBlank()) findings += "$alias: blank name"
            if (entry.layer !in LAYERS) {
                findings += "$alias: layer must be one of $LAYERS (was '${entry.layer}')"
            }
            if (entry.mode !in MODES) {
                findings += "$alias: mode must be one of $MODES (was '${entry.mode}')"
            }
            if (!REPO.matches(entry.repo)) {
                findings += "$alias: repo must be https://github.com/cccp-education/<repo> (was '${entry.repo}')"
            }
            if (entry.subdir.isBlank() ||
                entry.subdir.startsWith("/") ||
                entry.subdir.contains("..") ||
                entry.subdir.contains("\\")
            ) {
                findings += "$alias: subdir must be a relative path inside the repository (was '${entry.subdir}')"
            }
            if (alias !in catalogueAliases) {
                findings += "$alias: not declared in the version catalogue [versions]"
            }
        }
        for (alias in catalogueAliases.sorted()) {
            if (!manifest.entries.containsKey(alias)) {
                findings += "$alias: internal artefact missing from sources.yml"
            }
        }
        return findings
    }

    /** Lock findings: every entry known to the manifest, every ref pinned. */
    fun auditLock(
        lock: SourceLock,
        manifest: SourceManifest,
    ): List<String> {
        val findings = mutableListOf<String>()
        findings += lock.errors
        if (lock.version != SourceLock.SUPPORTED_VERSION) {
            findings += "lock version must be ${SourceLock.SUPPORTED_VERSION} (was ${lock.version})"
        }
        for ((alias, ref) in lock.refs) {
            if (!manifest.entries.containsKey(alias)) {
                findings += "$alias: lock entry is not declared in sources.yml"
            }
            if (ref.isBlank()) continue
            if (!SHA.matches(ref) && !TAG.matches(ref)) {
                findings += "$alias: ref '$ref' must be a 40-hex commit SHA or a vX.Y.Z tag " +
                    "(a branch is not reproducible)"
            }
        }
        return findings
    }

    /**
     * Internal artefact aliases of the version catalogue: the `[versions]` keys
     * ending in `-plugin` or `-contracts`, plus the kernel artefacts whose
     * published name has no suffix.
     */
    fun internalAliasesFromCatalogue(toml: String): Set<String> {
        val aliases = sortedSetOf<String>()
        var inVersions = false
        for (raw in toml.split("\n")) {
            val line = raw.removeSuffix("\r").trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (line.startsWith("[")) {
                inVersions = line == "[versions]"
                continue
            }
            if (!inVersions) continue
            val equals = line.indexOf('=')
            if (equals <= 0) continue
            val key = line.substring(0, equals).trim()
            if (key.endsWith("-plugin") ||
                key.endsWith("-contracts") ||
                key == "video-kernel" ||
                key == "asciidoc-kernel" ||
                key == "conventions-plugin"
            ) {
                aliases += key
            }
        }
        return aliases
    }
}
