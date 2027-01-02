# Changelog

All notable changes to `conventions-gradle` (`education.cccp.build.*` build
convention plugins) are documented here.
The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/)
and this project adheres to
[Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [0.0.63] - 2027-01-02

### Changed

- Renamed the CNV-27 ergonomic facade from `borough` to `components`:
  plugin ids `education.cccp.build.components.plugin` /
  `education.cccp.build.components.library`, package `build.components`,
  classes `PluginConventionsPlugin`, `LibraryConventionsPlugin`, `Role`,
  `Facade`; registration names `componentsPlugin`/`componentsLibrary`.
  Consumer builds migrated to the new facade ids.

## [0.0.62] - 2026-12-31

### Added

- **CNV-20.7 / issue #5 (session 143)** — `publishingConventions {
  publishedPomRequireBomImport = false }` opt-out of the BOM-import rule for
  Gradle plugins that keep the workspace BOM build-time only (coordinates and
  marker still verified). Unblocks `verifyPublishedPom` on `codebase` and
  removal of its last local guard copy.
- **CNV-20.7 (session 142)** — `verifyShardCoverage` parity: `CucumberShardPartition`
  parses multi-line/concatenated `FEATURES_PROPERTY_NAME` values, resolves
  string constants/templates, expands `@SelectClasspathResource("features")`
  directory selectors, supports tag-partitioned overlaps and scenario tag-split
  coverage; new pure `CucumberShardWiring` (runner/task/CI wiring, unit job
  command) and `FunctionalShardCoverage` (functional shard partition, task
  wiring, empty ktlint baseline) audits; `cucumberConventions` gains
  `configureSourceSets`/`configureTestDependencies` and the corresponding
  opt-in properties (backward compatible defaults). Replaces the five local
  `*CucumberShardCoverageTest` copies (codebase, bakery, slider, capsule,
  plantuml); no version bump, tag or publication.
- **CNV-20.7 (session 140)** — V3 anti-regression guard
  `verifyNoGuardDuplication` (pure `build.guards.GuardDuplicationAudit`:
  detects a reintroduced local copy of the publication-pin / published-POM /
  Cucumber-shard guards; opt-in `-PverifyNoGuardDuplication.enabled=true`) and
  `check` overhead measurement (`CheckOverheadBudget`,
  `GuardOverheadService`, `reportCheckOverhead` finalizer, budget 5000 ms,
  opt-in `-PmeasureCheckOverhead.enabled=true`).
- **CNV-27 (session 134)** — ergonomic components facade: plugin ids
  `education.cccp.build.components.plugin` (`gradle-plugin`, `publishing`,
  `quality`, `lint`, `kover`, `hygiene`) and
  `education.cccp.build.components.library` (`library`, `quality`, `lint`,
  `kover`). Purely additive composition of the existing conventions; opt-ins
  stay explicit and combining both roles fails explicitly.
- **CNV-HYG-1 (session 118)** — convention
  `education.cccp.build.hygiene` with DSL
  `hygieneConventions { actionsPinned { enabled; rootDir } }` and task
  `verifyActionsPinned` wired to `check`. Pure domain
  `build.hygiene.ActionsPinningScanner` scans `.github/workflows` and
  `.github/actions`: external `uses:` references must be pinned to a full
  40-hex commit SHA; local `./…` and `docker://…` references are allowed;
  a version comment (`# vX…`) is reported as a non-blocking warning.
- **CNV-HYG-4 (session 119)** — convention
  `education.cccp.build.hygiene` extended with
  `hygieneConventions { changelog { enabled; file; version; requireValidationSection } }`
  and task `verifyChangelogEntry` wired to `check`. Pure domain
  `build.hygiene.ChangelogValidator` validates Keep a Changelog 1.1.0 + SemVer
  entries (`# Changelog`, `Unreleased` or dated version heading, non-empty
  categories, bump-linked `expectedVersion` via `missing-version-entry`,
  `### Validation` as warning by default or error when
  `requireValidationSection = true`). Classpath resource
  `build/hygiene/CHANGELOG.template.md` provides the canonical English template.
- **CNV-HYG-5 (session 120)** — pilot rollout of the Keep a Changelog 1.1.0 /
  SemVer `CHANGELOG.md` at the repository root (documentation only, no code or
  build changes; the convention is not yet enabled on the `conventions-plugin`
  build itself).
- **CNV-HYG-6 (session 122)** — reusable deterministic offline `evals` motif
  in `education.cccp.build.hygiene`: pure domain `build.hygiene.evals`
  (`EvalFixtureParser`, `EvalScorer`, `EvalsValidator`) for text rubric and
  scored scenario fixtures (`.evals/rubrics/<id>.rubric`,
  `.evals/scenarios/<id>.scenario`), with a required
  `refuse-over-engineering` criterion; DSL
  `hygieneConventions { evals { enabled; fixturesDir; requireOverEngineeringCriterion } }`
  and task `verifyEvals` wired to `check`; templates
  `build/hygiene/evals/RUBRIC.template.rubric`,
  `SCENARIO.template.scenario`, `README.adoc` and the opt-in, budgeted,
  non-blocking LLM-judge workflow skeleton
  `evals-llm-judge.workflow.template.yml`. No Tessl dependency, no copied
  upstream content; per-borough fixtures remain owned by each borough.
- **Local dev loop (session 124)** — `ci/dev-local.sh` and
  `.agents/DEV_LOCAL_LOOP.adoc`: source development of the conventions
  build-logic at the constant version `0.0.61` (no bump, no release, no tag).
  The script refuses version drift and any remote publication request, purges
  only the downloaded Gradle cache entries for
  `education.cccp.build*` / `conventions-plugin` and its plugin markers at the
  current version (`~/.gradle/caches/modules-2/files-2.1/education.cccp.build*/…/<version>`),
  runs the compilation gates
  (`compileKotlin compileTestKotlin compileFunctionalTestKotlin validatePlugins --offline -q`),
  then publishes locally (`publishToMavenLocal --offline -q`) without touching
  the rest of the Gradle cache or `~/.m2`.

### Changed

- **CNV-HYG-4 (session 119)** — `education.cccp.build.hygiene` now registers
  both `verifyActionsPinned` and `verifyChangelogEntry` independently and
  idempotently (no cross short-circuit between the two tasks).
- **BOM fallback alignment (session 125)** — the source fallback `workspace-bom`
  version is aligned on the current published/served `0.0.279` in
  `conventions-plugin/gradle/libs.versions.toml` (`[versions].workspace-bom`),
  `WorkspaceBom.FALLBACK_VERSION`, and the aligned test fixtures
  (`WorkspaceBomTest`, `WorkspaceCatalogCoordinatesTest`,
  `WorkspaceBomPinAuditTest`, `CentralPortalSettingsAuditTest`). Internal
  fallback behavior only; plugin version stays `0.0.61`, no release or tag.

### Validation

- Sessions 118 and 119 local gates (compilation profile, no local tests):
  `./gradlew compileKotlin compileTestKotlin compileFunctionalTestKotlin validatePlugins --offline`
  → `BUILD SUCCESSFUL`; `ktlintCheck` / `checkKotlinAbi` are not registered in
  the standalone build (pre-existing S-088).
- Tests are committed but not run locally (Local = Build, Tests = CI):
  14 unit + 8 functional TestKit cases (session 118, `verifyActionsPinned`) and
  16 unit + 13 functional TestKit cases (session 119, `verifyChangelogEntry`).
  Session reports 118 and 119 record that no CI run was triggered for these
  changes; a manual `test.yml` run is still required (tracked under CNV-HYG-1b).
  No CI run id is recorded yet for these changes.
- Session 120 is documentation only: no code, test, or build change, so no CI
  run is required. The latest published version remains `0.0.61`; CNV-HYG-1b
  (release of `education.cccp.build.hygiene`) is frozen by pilot decision
  (session 126): no release for now (`0.0.61` kept, no Sonatype/Portal/tag/
  train).
- Session 122 (CNV-HYG-6) local gates (compilation profile, no local tests):
  `./gradlew compileKotlin compileTestKotlin compileFunctionalTestKotlin validatePlugins --offline`
  → `BUILD SUCCESSFUL`. Tests are committed but not run locally (Local = Build,
  Tests = CI): 27 parser + 9 scorer + 15 validator unit cases and 13 TestKit
  functional cases. Test expectations were fixed in commit `99ae028`; manual CI
  `test.yml` run `52853388127` is **green** (commit `99ae028`). No version
  bump, no release, no tag, no publication (`## [Unreleased]` preserved).
- Session 124 (local dev loop) tooling/documentation only: `bash -n ci/dev-local.sh`
  → OK; local compilation gates
  `./gradlew compileKotlin compileTestKotlin compileFunctionalTestKotlin validatePlugins --offline -q`
  → `BUILD SUCCESSFUL`; `./gradlew publishToMavenLocal --offline -q` → artifact
  `0.0.61` refreshed in `~/.m2`. No local tests, no version bump, no release,
  no tag, no remote publication (`## [Unreleased]` preserved).
- Session 125 (BOM fallback alignment on `0.0.279`) local gates (compilation
  profile, no local tests):
  `./gradlew compileKotlin compileTestKotlin compileFunctionalTestKotlin validatePlugins --no-daemon --console=plain`
  → `BUILD SUCCESSFUL`; manual CI `test.yml` (`scope=all`) run `52855734075`
  **success** (commit `6d19e47`, 4m29s). No local tests, no version bump
  (`0.0.61` unchanged), no release, no tag, no remote publication
  (`## [Unreleased]` preserved).
- Session 126 is governance only (no code, test, or build change): CNV-HYG-6 is
  marked done (CI `52853388127` green on `99ae028`); CNV-HYG-3 is blocked/frozen
  (codebase pilot attempted then reverted, unpublished convention -> red CI);
  CNV-HYG-1b is frozen (pilot decision: no release for now, `0.0.61` constant,
  no Sonatype/Portal/tag/train). Local development loop `ci/dev-local.sh` +
  `.agents/DEV_LOCAL_LOOP.adoc` delivered in commit `01b3074`.

### Validation

- Bump commit `20089f9`; CI `test.yml` (`scope=all`) run `52982515734`
  **success**; `publishToMavenLocal` green; Maven Central bundle
  `c63188e8-abe7-4336-8364-f929465e9134` (AUTOMATIC) and Gradle Plugin Portal
  `publishPlugins` green; propagation 200 (POM/JAR/module + markers); annotated
  tag `v0.0.62` (peeled `20089f9`).
- Train MEMPHIS `0.0.280`: `workspaceBump` commit `4af45a7`, tag `v0.0.280`,
  Central BOM + catalogue bundle `7dece7f9-02ae-4906-9156-2caeadca2190`,
  propagation 200, 30-artefact train lock commit `b117881`, guards green
  (TRAIN LOCK, TAG COMMIT, SOURCES LOCK, VERSION PINNED, CATALOGUE, BOM).

## [0.0.61] - 2026-12-30

### Added

- Workspace BOM pin helpers and opt-in guards: `WorkspaceCatalogCoordinates.workspaceBomNotation(...)`,
  aligned BOM fallback `0.0.278`, opt-in `verifyWorkspaceBomPin` guard
  (`WorkspaceBomPinAudit` + `VerifyWorkspaceBomPinTask`), and the
  `workspaceRefreshLocks` task.
- Central Portal (`nmcp`) centralization: `CentralPortalSettings`,
  optional `WorkspaceSettingsExtension.centralPortalUsername`,
  `centralPortalPassword`, `centralPortalPublishingType`, idempotent
  `com.gradleup.nmcp.settings` application in `WorkspaceSettingsPlugin`, and
  the opt-in `verifyCentralPortalCentralized` guard.

### Validation

- Bump commit `040c6a2`; manual CI `test.yml` (`scope=all`) run `52734227769`
  **success**; `publishToMavenLocal` green; Maven Central bundle
  `c6040d7d-5c0b-4cec-a879-56e7a58c6851` (AUTOMATIC) and Gradle Plugin Portal
  `publishPlugins` green; propagation 9/9 files HTTP 200; annotated tag
  `v0.0.61` (peeled `040c6a2`).
- Train MEMPHIS `0.0.279`: `workspaceBump` commit `52f4f8a`, tag `v0.0.279`,
  Central BOM + catalogue bundle `c66d963a-88b9-4443-994b-27843b764ac6`,
  propagation 200, 30-artefact train lock commit `5137868`, guards green.

## [0.0.60] - 2026-12-30

### Added

- Workspace source profiles `local` / `ci` (CNV-22 / CNV-23):
  `WorkspaceProfile` (`-Pworkspace.profile=local|ci|release`),
  `workspaceMaterializeSources` with `.gradle/workspace-cache` pinned to the
  remote SHA, profile-aware `workspaceComposite`, build-only
  `workspaceAssemble`, seal guards, manual `source-ci.yml` workflow, and
  `WORKSPACE_PROFILES_RUNBOOK.adoc`.

### Validation

- Release commit `47ba7d7`; CI run `52692612334` (commit `a45451a`)
  **success**; Maven Central bundle
  `ce15a425-aec7-4d67-9ca5-98922e074b8e` + Portal; propagation 16/16 HTTP 200;
  tag `v0.0.60`.
- Train MEMPHIS `0.0.278`: commit `01625ea`, Central BOM + catalogue bundle
  `3a4d9d6c-d4f0-40d5-b31b-391d58aa6e17`, propagation 200, lock `d153798`,
  guards 29/29 green.
- Pilot `source-ci.yml` run `52700555438` **success** (6m01s total, 27 builds
  / 14 plugins, 19 repos, 0 tests/check/kover/publish).

## [0.0.59] - 2026-12-29

### Added

- Settings plugin v2.1 `extraRepositories` additions: `artifactPattern`,
  `metadataSourcesArtifact`, and `includeModule` (5 unit tests).

### Validation

- Commit `85b4f2b`; CI run `52539028870` **success** (4m41s); Maven Central
  bundle `af17137f-9a3d-441d-85ba-ca0457fab5aa` + Portal; propagation 200; tag
  `v0.0.59`.
- Train MEMPHIS `0.0.271`: `workspaceBump` commit `7b377d7`, tag `v0.0.271`,
  Central BOM + catalogue bundle `a732be3d-f8db-45e8-ba16-70114dc69916`,
  propagation 200, lock `c5711ed`, guards 29/29 + 19 repos + 261 files HTTP
  200; guards CI `52541677038` green; bakery pilot `c2d49449` (session 365).

## [0.0.58] - 2026-12-29

### Added

- Settings plugin v2 `extraRepositories` source: `WorkspaceExtraRepository`,
  `WorkspaceExtraRepositories`, `extraRepository(name, url, kind)` DSL and
  5 unit tests.

### Validation

- Commit `d9a10ef`; CI run `52532412081` **success** (5m5s); Maven Central
  bundle `e3b79f5b-dd6a-45b5-9b07-e49379012bc4` + Portal; propagation 200; tag
  `v0.0.58`.
- Train MEMPHIS `0.0.270`: `workspaceBump` commit `428cac8`, tag `v0.0.270`,
  Central BOM + catalogue bundle `dfd42d0a-0a27-4ca8-825f-54c6e0848dc6`,
  propagation 200, lock `895049c`, guards 29/29 + 19 repos + 261 files HTTP
  200; guards CI `52535371899` green.

## [0.0.57] - 2026-12-29

### Added

- Settings plugin `education.cccp.build.workspace` (`WorkspaceSettingsPlugin`
  + `WorkspaceCatalogCoordinates`, 5 unit tests) and the
  `education.cccp.build.quality` convention (warnings / explicit API / ABI /
  lockfiles).

### Validation

- Tag `v0.0.57` commit `834b571`; CI run `52445473578` **success**; Maven
  Central bundle `bac755a4…` + Portal; propagation 200.
- Train MEMPHIS `0.0.268`: `workspaceBump` commit `1cd242c`, tag `v0.0.268`,
  Central BOM + catalogue bundle `d2608e94…`, lock `2518e17`, guards tags 28/28,
  identity 18 repos, provenance 28, propagation 252 files HTTP 200; pilots
  `document` (`4d7b814`) and `codebase` (`1c97cb2`).

## [0.0.56] - 2026-12-29

### Changed

- Conventions over configuration (CNV-21-1): `failOnNoDiscoveredTests=false`
  frozen for all Cucumber tasks, shared TestKit home `~/.gradle-testkit` and
  frozen `gradle.properties` in `JvmProjectConventions.configureTestKitHome`
  (2 functional tests added); CNV-21-2 rollout in 10 boroughs.

### Validation

- Tag `v0.0.56`; CI run `52431051444` **success**; Maven Central bundle
  `804d4b7d…` + Portal; propagation 200.
- Train MEMPHIS `0.0.267`: `workspaceBump` commit `11fc2fe`, tag `v0.0.267`,
  Central BOM + catalogue bundle `bced688e…`, lock `bce02a3`, guards tags 28/28,
  identity 18 repos, provenance 28, propagation 252 files HTTP 200.

## [0.0.55] - 2026-12-21

### Added

- GBL-030 CVE scan: `CveProbe` (OSV `/v1/query`, severity or `UNKNOWN`,
  allowlist, deterministic report) and `ScanReleaseCveTask`
  (`build/workspace/cve.json`, fails only with `-Pworkspace.cve.failOn=any`).
  Source-mode proof on 28 SBOMs: 103 components, 5 vulnerable, 34 advisories.

### Validation

- Tag `v0.0.55`; CI run `50842149489` **success**; Maven Central bundle
  `6c9cda90…` + Portal; propagation 9/9.
- Train MEMPHIS `0.0.256`: Central BOM + catalogue bundle `1b2468b9…`, lock
  `4ccae3e`, eight green guards.

## [0.0.54] - 2026-12-21

### Fixed

- Configuration cache: eager staging in `recordLocalChecksums` (a provider no
  longer captures `project`).

### Added

- GBL-031 US-6: `prepareReleaseSmoke`, `releaseSmoke`, and
  `verifyReleaseSmoke` (disposable consumer, Maven Central only,
  `FAIL_ON_PROJECT_REPOS`, non-transitive resolution, resolved version equals
  locked version).

### Validation

- Maven Central bundle `37dcd0e2…` + Portal; tag `v0.0.54`; CI run
  `50698093879` **success**.
- Train MEMPHIS `0.0.255`: seven green guards (smoke 28 coordinates).

## [0.0.53] - 2026-12-20

### Fixed

- `record*` reports marked `@Internal` (implicit-dependency conflict when
  record and verify run in the same graph) and staging marked `@Internal`
  (missing directory tolerated).
- Configuration cache: eager staging fix (not published in this release at the
  time of session 092).

### Validation

- Commit `f2eef5d`; tag `v0.0.53`; Maven Central bundle `3ca6c6cd…` + Portal;
  CI run `50666295172` **success**.
- Train MEMPHIS `0.0.254`: signatures 28/28, SBOM 28/28, checksums 7 files /
  3 artefacts.

## [0.0.52] - 2026-12-20

### Added

- GBL-028 US-4 `verifyPublishedSignature` (`SignatureProbe` +
  `GpgSignatureVerifier`, pinned key) and US-5 `recordReleaseSbom` /
  `verifyReleaseSbom` (deterministic CycloneDX 1.5, provenance
  `sources.lock.yml`).

### Validation

- Commit `af015e5`; tag `v0.0.52`; Maven Central bundle `14e00dc9…` + Portal;
  CI run `50663431191` **success**.
- Train MEMPHIS `0.0.254`: signatures 28/28, SBOM 28/28, checksums 7 files /
  3 artefacts.

## [0.0.51] - 2026-12-20

### Fixed

- Train lock `ref` now uses the tag commit and the tag snapshot is per
  repository (`parseRemoteTagsByRepo`, `verify(lock, repoByAlias, refsByRepo)`,
  `ci/train-tags-remote.sh`).

### Added

- GBL-028 US-3 `recordLocalChecksums` + `verifyPublishedChecksum` (local vs
  served, `CHECKSUM OK` proven on `0.0.51`) and US-4 `verifyPublishedSignature`
  (`SIGNATURE OK` proven plus falsified-key RED).

### Validation

- Commit `d822f7e`; tag `v0.0.51`; Maven Central bundle `9fc5c535…` + Portal;
  CI run `50654675451` **success**.

## [0.0.50] - 2026-12-20

### Added

- `build.jdbc` (`verifyNoJdbc`, opt-in), `verifyTagCommitIdentity`
  (GBL-026 US-1 / GBL-027), and `awaitPropagation` 9-file probing
  (GBL-026 US-2 / GBL-028).

### Validation

- Commit `91936dc`; tag `v0.0.50`; Maven Central bundle `b7d43d0e…` + Portal;
  propagation 9/9 files plus marker HTTP 200; CI run `50652099381` **success**.

----

Earlier releases (before `0.0.50`) and full session history live in
`.agents/SESSIONS_HISTORY.adoc` (and `.agents/INDEX.adoc`).
