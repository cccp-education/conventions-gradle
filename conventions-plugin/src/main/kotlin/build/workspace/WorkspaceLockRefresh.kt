package build.workspace

import build.sources.SourceManifest

/**
 * CNV-22 / EPIC pins BOM (S-110) — pure plan for `workspaceRefreshLocks`.
 *
 * Derives the builds whose dependency locks must be refreshed from the
 * provenance manifest (`sources.yml`): one target per `(repository, subdir)`
 * pair, the authority build (`workspace-bom`) first, deterministic order.
 * `mode: artifact` entries are skipped (same escape hatch as
 * [WorkspaceComposite.plan]); `mode: source|auto` entries are included whether
 * or not their checkout exists (the task fails explicitly on a missing build).
 *
 * The process invocation lives in [WorkspaceRefreshLocksTask]; this object only
 * computes the plan and the command line, so both are unit-testable without a
 * Gradle build or a subprocess.
 */
object WorkspaceLockRefresh {

    const val DEFAULT_GRADLEW = "gradlew"

    const val WINDOWS_GRADLEW = "gradlew.bat"

    /** Arguments appended to the build wrapper: refresh locks only, never tests or publication. */
    val LOCK_ARGUMENTS: List<String> =
        listOf("dependencies", "--write-locks", "--no-daemon", "--console=plain")

    /** A build whose locks must be refreshed. */
    data class Build(
        /** Project-relative path under the workspace root (`<repo>/<subdir>`). */
        val path: String,
        val repo: String,
        val subdir: String,
        val aliases: List<String>,
        val plugin: Boolean,
    )

    data class Plan(
        val builds: List<Build>,
        val errors: List<String>,
    )

    private class Holder(
        val path: String,
        val repo: String,
        val subdir: String,
    ) {
        val aliases: MutableList<String> = mutableListOf()
        var plugin: Boolean = false
    }

    fun plan(manifest: SourceManifest): Plan {
        val errors = manifest.errors.toMutableList()
        val holders = linkedMapOf<String, Holder>()

        manifest.entries.values.sortedBy { it.alias }.forEach { entry ->
            if (entry.mode == "artifact") return@forEach
            if (entry.mode != "source" && entry.mode != "auto") {
                errors += "'${entry.alias}': unsupported mode '${entry.mode}' (expected source, artifact or auto)"
                return@forEach
            }
            val repoKey = WorkspaceMaterialization.repoKey(entry.repo)
            if (repoKey == null) {
                errors += "'${entry.alias}': cannot derive a repository key from '${entry.repo}'"
                return@forEach
            }
            val subdir = entry.subdir.trim().trim('/')
            if (subdir == ".." || subdir.startsWith("../") || subdir.contains("/../") || subdir.endsWith("/..")) {
                errors += "'${entry.alias}': unsafe subdir '$subdir' (must stay inside the repository checkout)"
                return@forEach
            }
            val path =
                if (subdir.isEmpty() || subdir == "." || subdir == repoKey) {
                    repoKey
                } else {
                    "$repoKey/$subdir"
                }
            val holder = holders.getOrPut(path) { Holder(path, repoKey, if (path == repoKey) "" else subdir) }
            holder.aliases += entry.alias
            if (entry.alias.endsWith("-plugin")) holder.plugin = true
        }

        // GBL-017 D5 — the authority build always participates in the workspace.
        val authority = WorkspaceComposite.AUTHORITY_BUILD
        val authorityHolder =
            holders.getOrPut(authority) { Holder(authority, authority, "") }
        if (authority !in authorityHolder.aliases) authorityHolder.aliases += authority

        val builds =
            holders.values
                .sortedWith(compareBy({ it.path != authority }, { it.path }))
                .map { holder ->
                    Build(
                        path = holder.path,
                        repo = holder.repo,
                        subdir = holder.subdir,
                        aliases = holder.aliases.toList(),
                        plugin = holder.plugin,
                    )
                }
        return Plan(builds = builds, errors = errors)
    }

    /** Wrapper invocation for [wrapperPath] (`bash gradlew` on POSIX, direct `.bat` on Windows). */
    fun wrapperCommand(wrapperPath: String): List<String> =
        if (wrapperPath.endsWith(".bat")) listOf(wrapperPath) else listOf("bash", wrapperPath)

    /** Full command line executed inside a build directory. */
    fun command(wrapperPath: String): List<String> = wrapperCommand(wrapperPath) + LOCK_ARGUMENTS
}
