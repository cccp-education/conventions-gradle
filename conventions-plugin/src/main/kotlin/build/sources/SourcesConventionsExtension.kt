package build.sources

import javax.inject.Inject

/**
 * GBL-017 — paths of the workspace authority: the provenance manifest, its lock,
 * the two catalogue projections, the composite umbrella and the BOM POM checked
 * per channel. Defaults fit `workspace-bom`; a consumer overrides them only for
 * an unusual layout.
 *
 * The publication channel is not a field: it is the GBL-014 build property
 * (`-Pchannel`, default `central`), read by the plugin itself.
 */
open class SourcesConventionsExtension @Inject constructor() {

    /** `sources.yml` — provenance only, never a version (D2). */
    var manifest: String = "sources.yml"

    /** Historical (JitPack) catalogue — the single source of versions. */
    var jitpackCatalogue: String = "gradle/libs.versions.toml"

    /** Generated Central projection of the catalogue (also the `ws` source of the umbrella). */
    var centralCatalogue: String = "gradle/central/libs.versions.toml"

    /** The catalogue audited by `verifySourceManifest` (versions, source of truth). */
    var catalogue: String = "gradle/libs.versions.toml"

    /** `sources.lock.yml` — the resolution lock (D3). */
    var lock: String = "sources.lock.yml"

    /** Parent of the authority build; composite include paths are derived from it. */
    var workspaceRoot: String = ".."

    /** Where the umbrella is generated (always rewritten, never versioned). */
    var compositeOutput: String = "build/workspace-composite"

    /** The affected-sources report consumed by the umbrella (US-2b). */
    var affectedOutput: String = "build/workspace/affected.json"

    /** CNV-22.2 — repository-local cache of materialized sources (mirrors, checkouts, SHA pointers). */
    var sourcesCacheRoot: String = ".gradle/workspace-cache"

    /** CNV-22.2 — run lock written by `workspaceMaterializeSources` (alias → resolved SHA). */
    var sourcesCiLockOutput: String = "build/workspace/sources.ci.lock.yml"

    /** CNV-22.2 — optional refs source (lock-shaped file) used instead of remote HEAD. */
    var sourcesRefsFile: String? = null

    /** CNV-22.2 — optional per-alias ref overrides (pinned SHA or tag; CLI `workspace.sources.ref.<alias>` wins). */
    var sourceRefOverrides: Map<String, String> = emptyMap()

    /** The lock produced by `workspaceLock` (US-3). */
    var lockOutput: String = "build/workspace/sources.lock.yml"

    /** The train manifest produced by `workspaceTrainPlan` (US-5). */
    var trainOutput: String = "build/workspace/release.lock.yml"

    /** GBL-021-2 — resumable state of the local-only `workspaceTrain` (D21.2). */
    var trainState: String = "build/workspace/train-state.json"

    /** GBL-021-2 — final local train report (human-readable, never versioned). */
    var trainReport: String = "build/workspace/train-report.md"

    /** GBL-021-3 — directory where `workspaceSurfaces` collects the per-component surfaces. */
    var surfacesOutput: String = "build/workspace/surfaces"

    /** The throw-away fixture of the local loop gate (`workspaceVerify`, D20.2). */
    var verifyFixture: String = "build/workspace-verify"

    /** `alias tag` lines used by `verifyTrainLockMatchesTags` (D21.2). */
    var trainTags: String = "build/workspace/tags.txt"

    /** Raw `git ls-remote --tags` snapshot used by `verifyTagCommitIdentity` (GBL-026). */
    var trainTagsRemote: String = "build/workspace/tags-remote.txt"

    /** The ordered runbook of the train (D21.2). */
    var trainRunbook: String = "build/workspace/release-runbook.md"

    /** The loop sample written after each `workspaceVerify` (D20.5). */
    var loopReport: String = "build/workspace/loop-report.json"

    /** `release/pending.yml` — the explicit bump intent (D22). */
    var pendingFile: String = "release/pending.yml"

    /** The read-only train proposal (D22.7). */
    var proposalFile: String = "build/workspace/train-proposal.md"

    /** The committed lock of the last train (D22 guard baseline). */
    var releaseLock: String = "release/release.lock.yml"

    /** The single propagation probe of a train (D21.2). */
    var propagationBaseUrl: String = "https://repo1.maven.org/maven2"

    var propagationTimeoutSeconds: Long = 900

    var propagationIntervalSeconds: Long = 30

    var propagationReport: String = "build/workspace/propagation.json"

    /** GBL-028 US-3 — the publisher's local artefact map (local ↔ served proof). */
    var localChecksums: String = "build/workspace/checksums-local.yml"

    /** GBL-028 US-3 — Maven-layout staging directory the publisher wrote. */
    var localChecksumsRepo: String = "build/local-repo"

    /** GBL-028 US-4 — the OpenPGP binary used to verify the served `.asc`. */
    var gpgCommand: String = "gpg"

    /** GBL-028 US-4 — bound for one `gpg --verify` invocation. */
    var signatureTimeoutSeconds: Long = 60

    /** GBL-028 US-5 — Maven-layout staging directory holding the train POMs. */
    var sbomRepo: String = "build/local-repo"

    /** GBL-028 US-5 — where the CycloneDX SBOMs are written. */
    var sbomOutput: String = "build/workspace/sbom"

    /** GBL-031 — throw-away consumer (Maven Central only) of the release smoke. */
    var smokeFixture: String = "build/release-smoke"

    /** GBL-030 — versioned allowlist of accepted advisories, and the scan settings. */
    var cveAllowlist: String = "release/cve-allowlist.txt"

    var cveBaseUrl: String = "https://api.osv.dev"

    var cveIntervalMillis: Long = 100

    var cveReport: String = "build/workspace/cve.json"

    /** Opt-in US-4: current consumer surface, published snapshot and their versions. */
    var surfaceCurrent: String? = null

    var surfacePublished: String? = null

    var surfacePublishedVersion: String? = null

    var surfaceCurrentVersion: String? = null

    /** The BOM POM checked for coordinate mixing (`verifyBomChannel`). */
    var bomPom: String = "build/publications/maven/pom-default.xml"
}
