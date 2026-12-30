package build.workspace

import java.io.File

/** Actionable git failure raised by [GitRepositoryMaterializer]. */
class GitCommandException(message: String) : RuntimeException(message)

/**
 * CNV-22.2 — thin git adapter: every `ProcessBuilder("git", ...)` invocation of
 * source materialization lives here. The policy (which repository, which SHA,
 * reuse or reassign) stays in [WorkspaceMaterialization]; this class only runs
 * git and turns a non-zero exit into an actionable [GitCommandException].
 *
 * Output is merged (`redirectErrorStream`) so a verbose `clone`/`fetch` progress
 * stream can never deadlock against a full pipe; `GIT_TERMINAL_PROMPT=0` keeps a
 * missing credential from hanging the build.
 *
 * Concurrency limit: [checkout] targets one shared cache slot per repository
 * (`checkouts/<repo>`). Parallel materializations must not share a cache root
 * (no cross-process lock is implemented by design).
 */
class GitRepositoryMaterializer(private val gitExecutable: String = "git") {

    fun lsRemoteHead(repoUrl: String): String? {
        val output =
            run(
                listOf(gitExecutable, "ls-remote", repoUrl, "HEAD"),
                failure = "cannot reach repository '$repoUrl'",
            )
        return WorkspaceMaterialization.parseLsRemoteHead(output)
    }

    fun lsRemoteTag(
        repoUrl: String,
        tag: String,
    ): String? {
        val output =
            run(
                listOf(
                    gitExecutable,
                    "ls-remote",
                    repoUrl,
                    "refs/tags/$tag",
                    "refs/tags/$tag^{}",
                ),
                failure = "cannot reach repository '$repoUrl'",
            )
        return WorkspaceMaterialization.parseLsRemoteRef(output, "refs/tags/$tag")
    }

    /**
     * Returns the actual HEAD SHA of [checkoutDirectory], or `null` when the
     * directory is not a readable git work tree (missing/corrupt checkout). Used
     * to validate an `Unchanged` cache decision: a stale pointer must never hide
     * a desynchronized checkout.
     */
    fun checkoutHead(checkoutDirectory: File): String? =
        try {
            val output =
                run(
                    listOf(
                        gitExecutable,
                        "-C",
                        checkoutDirectory.absolutePath,
                        "rev-parse",
                        "HEAD",
                    ),
                    failure = "cannot read HEAD of cache checkout '${checkoutDirectory.path}'",
                )
            WorkspaceMaterialization.parseShaPointer(output)
        } catch (_: GitCommandException) {
            null
        }

    fun cloneMirror(
        repoUrl: String,
        mirrorDirectory: File,
    ) {
        mirrorDirectory.parentFile?.mkdirs()
        run(
            listOf(gitExecutable, "clone", "--mirror", repoUrl, mirrorDirectory.absolutePath),
            failure =
                "cannot clone '$repoUrl' into cache mirror '${mirrorDirectory.path}'",
        )
    }

    fun fetchMirror(
        mirrorDirectory: File,
        repoUrl: String,
    ) {
        run(
            listOf(
                gitExecutable,
                "--git-dir",
                mirrorDirectory.absolutePath,
                "remote",
                "set-url",
                "origin",
                repoUrl,
            ),
            failure = "cannot point cache mirror '${mirrorDirectory.path}' at '$repoUrl'",
        )
        run(
            listOf(
                gitExecutable,
                "--git-dir",
                mirrorDirectory.absolutePath,
                "fetch",
                "--prune",
                "origin",
            ),
            failure = "cannot fetch '$repoUrl' into cache mirror '${mirrorDirectory.path}'",
        )
    }

    /**
     * Ensures [sha] is present in the mirror; a commit not reachable from a
     * fetched ref gets one targeted fetch before failing loudly.
     */
    fun ensureCommitInMirror(
        mirrorDirectory: File,
        repoUrl: String,
        sha: String,
    ) {
        val present =
            try {
                run(
                    listOf(
                        gitExecutable,
                        "--git-dir",
                        mirrorDirectory.absolutePath,
                        "cat-file",
                        "-e",
                        "$sha^{commit}",
                    ),
                    failure = "commit '$sha' is missing from cache mirror '${mirrorDirectory.path}'",
                )
                true
            } catch (_: GitCommandException) {
                false
            }
        if (present) return
        try {
            run(
                listOf(
                    gitExecutable,
                    "--git-dir",
                    mirrorDirectory.absolutePath,
                    "fetch",
                    "origin",
                    sha,
                ),
                failure = "cannot fetch commit '$sha' from '$repoUrl'",
            )
        } catch (exception: GitCommandException) {
            throw GitCommandException(
                "commit '$sha' is not available in '$repoUrl' " +
                    "(cache mirror '${mirrorDirectory.path}'): ${exception.message}",
            )
        }
    }

    /**
     * Materializes [sha] into [checkoutDirectory] (detached HEAD, forced,
     * cleaned). A missing slot is cloned from the local mirror; an existing one
     * is fetched from the mirror then reassigned. The operation is idempotent.
     */
    fun checkout(
        mirrorDirectory: File,
        checkoutDirectory: File,
        sha: String,
    ) {
        val gitDirectory = File(checkoutDirectory, ".git")
        if (!gitDirectory.isDirectory) {
            if (checkoutDirectory.exists()) {
                throw GitCommandException(
                    "cache checkout exists but is not a git work tree: '${checkoutDirectory.path}' " +
                        "(remove it and retry)",
                )
            }
            checkoutDirectory.parentFile?.mkdirs()
            run(
                listOf(
                    gitExecutable,
                    "clone",
                    "--no-checkout",
                    mirrorDirectory.absolutePath,
                    checkoutDirectory.absolutePath,
                ),
                failure =
                    "cannot create cache checkout '${checkoutDirectory.path}' " +
                        "from mirror '${mirrorDirectory.path}'",
            )
        } else {
            run(
                listOf(
                    gitExecutable,
                    "-C",
                    checkoutDirectory.absolutePath,
                    "remote",
                    "set-url",
                    "origin",
                    mirrorDirectory.absolutePath,
                ),
                failure = "cannot point cache checkout '${checkoutDirectory.path}' at its mirror",
            )
            run(
                listOf(
                    gitExecutable,
                    "-C",
                    checkoutDirectory.absolutePath,
                    "fetch",
                    "--prune",
                    "origin",
                ),
                failure =
                    "cannot fetch cache checkout '${checkoutDirectory.path}' " +
                        "from mirror '${mirrorDirectory.path}'",
            )
        }
        run(
            listOf(
                gitExecutable,
                "-C",
                checkoutDirectory.absolutePath,
                "clean",
                "-fdx",
            ),
            failure = "cannot clean cache checkout '${checkoutDirectory.path}'",
        )
        run(
            listOf(
                gitExecutable,
                "-C",
                checkoutDirectory.absolutePath,
                "checkout",
                "--detach",
                "--force",
                sha,
            ),
            failure = "cannot checkout '$sha' in cache checkout '${checkoutDirectory.path}'",
        )
        run(
            listOf(
                gitExecutable,
                "-C",
                checkoutDirectory.absolutePath,
                "clean",
                "-fdx",
            ),
            failure = "cannot clean cache checkout '${checkoutDirectory.path}'",
        )
    }

    private fun run(
        command: List<String>,
        failure: String,
    ): String {
        val builder = ProcessBuilder(command)
        builder.redirectErrorStream(true)
        builder.environment()["GIT_TERMINAL_PROMPT"] = "0"
        val process =
            try {
                builder.start()
            } catch (exception: Exception) {
                throw GitCommandException(
                    "$failure — cannot execute '${command.joinToString(" ")}': ${exception.message}",
                )
            }
        val output = process.inputStream.bufferedReader().use { it.readText() }
        val exit = process.waitFor()
        if (exit != 0) {
            val detail =
                output.trim().lineSequence().toList().takeLast(10).joinToString("\n")
            throw GitCommandException(
                "$failure — '${command.joinToString(" ")}' exited with $exit" +
                    if (detail.isNotEmpty()) ": $detail" else "",
            )
        }
        return output
    }
}
