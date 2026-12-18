package build

import javax.inject.Inject

/**
 * GBL-019 US-1 — declarative configuration of the deliverable smoke.
 *
 * [deliverable] is the only required value: it names the artefact (`pdf`,
 * `mp4`, `chunks`…), seeds the [SmokeReport] and enables `verifySmokeCoverage`.
 * The paths and the tag are defaults that fit the workspace conventions; a
 * consumer overrides them only for an unusual layout.
 */
open class SmokeConventionsExtension @Inject constructor() {
    /** Artefact produced by the smoke (`pdf`, `mp4`, `site`…). Enables the coverage guard. */
    var deliverable: String? = null

    /** JUnit tag that marks a smoke test. */
    var tag: String = "smoke"

    /** Source set providing the smoke test classes (owns the test runtime classpath). */
    var sourceSetName: String = "functionalTest"

    /** Checks file written by the smoke test, relative to the project directory. */
    var checksFile: String = "build/smoke/checks.tsv"

    /** Report written by `writeSmokeReport`, relative to the build directory. */
    var reportFile: String = "smoke/report.json"

    /** Directories scanned by `verifySmokeCoverage`; defaults to the source set's Kotlin dir. */
    var coverageSources: List<String>? = null

    /**
     * GBL-019 US-5 — the workspace lock SHA that produced the artefact, written
     * in `report.json` (`versions.lockSha`). Defaults to `-Psmoke.lockSha`, then
     * to `GITHUB_SHA` in CI; omitted locally when none is available.
     */
    var lockSha: String? = null
}
