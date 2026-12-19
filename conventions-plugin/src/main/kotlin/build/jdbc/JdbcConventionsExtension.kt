package build.jdbc

import javax.inject.Inject

/**
 * GBL-034 US-1 — declarative configuration of the JDBC boundary guard.
 *
 * The guard is **opt-in**: `enabled` defaults to `false` because the workspace
 * is not migrated yet (`codebase` and `jhipster` still use JDBC). A consumer
 * enables it once its sources are R2DBC-only; US-3/US-5 drive the rollout.
 *
 * [sourceDirectories] and [includes] say *what* to scan; [exclusions] are glob
 * patterns applied to the project-relative path (`**` crosses directories,
 * `*` stays inside one segment).
 */
open class JdbcConventionsExtension @Inject constructor() {

    /** Opt-in switch. Overridden by `-PverifyNoJdbc.enabled=true|false`. */
    var enabled: Boolean = false

    /** Source directories scanned by `verifyNoJdbc`. Missing directories are empty. */
    var sourceDirectories: List<String> =
        listOf(
            "src/main/kotlin",
            "src/main/java",
            "src/test/kotlin",
            "src/test/java",
            "src/functionalTest/kotlin",
            "src/functionalTest/java",
        )

    /** File patterns scanned inside [sourceDirectories]. Add a kts pattern to include scripts. */
    var includes: List<String> = listOf("**/*.kt", "**/*.java")

    /** Glob patterns of project-relative paths to ignore (for example a legacy directory). */
    var exclusions: List<String> = emptyList()
}
