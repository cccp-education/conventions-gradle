package build.sources

import javax.inject.Inject

/**
 * GBL-017 US-1 — paths of the provenance manifest, the version catalogue and the
 * resolution lock. Defaults fit the workspace authority (`workspace-bom`); a
 * consumer overrides them only for an unusual layout.
 */
open class SourcesConventionsExtension @Inject constructor() {
    var manifest: String = "sources.yml"
    var catalogue: String = "gradle/libs.versions.toml"
    var lock: String = "sources.lock.yml"
}
