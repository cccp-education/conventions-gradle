package build.workspace

import build.sources.SourceLock
import build.sources.SourceManifest
import java.io.File
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * CNV-22.2 — materializes the repositories declared by `sources.yml` into the
 * repository-local cache and writes the run lock
 * `build/workspace/sources.ci.lock.yml` (alias → resolved commit SHA).
 *
 * Resolution:
 *  * a refs source is supplied (`-Pworkspace.sources.refs=<lock.yml>` or the
 *    extension `sourcesRefsFile`) → its pinned refs are used (SHA or tag);
 *  * per-alias overrides (`workspace.sources.ref.<alias>` or the extension
 *    `sourceRefOverrides`) win over the lock;
 *  * otherwise the latest commit of each repository is resolved with
 *    `git ls-remote <url> HEAD` and frozen to a full SHA — a branch is never
 *    written to the lock.
 *
 * Cache layout under [cacheRoot] (default `.gradle/workspace-cache`, inside the
 * authority repository and ignored by `.gitignore` `.gradle/`):
 *  * `repos/<repo>.git` — bare mirror;
 *  * `checkouts/<repo>` — detached work tree at the resolved SHA;
 *  * `refs/<repo>.sha` — last materialized SHA pointer.
 *
 * A remote SHA equal to the cached pointer with a present checkout **whose real
 * HEAD equals the target SHA** is reused without fetch or checkout. A moved SHA
 * (commit/push on the remote) or a desynchronized/corrupt checkout (actual HEAD
 * differs from the target even though the pointer matches) triggers a mirror
 * fetch and a forced reassignment of the same checkout slot to the new SHA, then
 * the pointer is updated.
 *
 * Concurrency limit (documented, deliberate): `checkouts/<repo>` is a single
 * shared slot per repository. Two parallel runs sharing the same cache root can
 * race on the same checkout/mirror; there is no cross-process lock. Parallel CI
 * jobs must use distinct cache roots or serialize materialization.
 *
 * Always evaluated (`upToDateWhen { false }`): the remote HEAD must be probed on
 * every run to detect a new commit, so the task cannot be UP-TO-DATE. The
 * per-repository reuse is an internal cache decision, and the lock is rewritten
 * deterministically. Configuration-cache safe: only declared task properties
 * are read.
 */
@DisableCachingByDefault(
    because =
        "Probes each remote HEAD on every run; per-repository reuse is an internal cache decision, not task up-to-dateness.",
)
abstract class MaterializeWorkspaceSourcesTask : DefaultTask() {

    /** `sources.yml` — provenance only, never a version (D2). */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val manifest: RegularFileProperty

    /** Optional refs source (a `sources.lock.yml`-shaped file). */
    @get:Optional
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val refsFile: RegularFileProperty

    /** Optional per-alias ref overrides (pinned SHA or tag). */
    @get:Input
    abstract val refOverrides: MapProperty<String, String>

    /** Repository-local cache root (mirrors, checkouts, SHA pointers). */
    @get:Internal
    abstract val cacheRoot: DirectoryProperty

    /** Git executable used by [GitRepositoryMaterializer] (defaults to `git`). */
    @get:Input
    abstract val gitExecutable: Property<String>

    /** Run lock: alias → resolved commit SHA. */
    @get:OutputFile
    abstract val lockFile: RegularFileProperty

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun materialize() {
        val manifestFile = manifest.get().asFile
        if (!manifestFile.isFile) {
            throw GradleException(
                "workspaceMaterializeSources — the provenance manifest is missing: ${manifestFile.path}",
            )
        }
        val manifestModel = SourceManifest.parse(manifestFile.readText())

        val refsSource = refsFile.orNull?.asFile
        val lockModel =
            if (refsSource != null) {
                if (!refsSource.isFile) {
                    throw GradleException(
                        "workspaceMaterializeSources — the refs source is missing: ${refsSource.path}",
                    )
                }
                SourceLock.parse(refsSource.readText())
            } else {
                null
            }

        val plan =
            WorkspaceMaterialization.plan(
                manifest = manifestModel,
                lock = lockModel,
                overrides = refOverrides.getOrElse(emptyMap()),
            )
        if (plan.errors.isNotEmpty()) {
            throw GradleException(
                "workspaceMaterializeSources is invalid (${plan.errors.size} finding(s)):\n" +
                    plan.errors.joinToString("\n") { "  - $it" } +
                    "\nPinned refs must be a 40-hex commit SHA or a vX.Y.Z tag; a branch is refused " +
                    "(GBL-017 D3).",
            )
        }
        plan.warnings.forEach { logger.warn("workspaceMaterializeSources: $it") }

        val layout = WorkspaceMaterialization.CacheLayout(cacheRoot.get().asFile)
        val git = GitRepositoryMaterializer(gitExecutable.get())
        val aliasShas = linkedMapOf<String, String>()
        var reused = 0
        var updated = 0

        plan.repositories.forEach { repository ->
            try {
                val targetSha = resolveTarget(git, repository)
                val mirror = layout.repositoryMirror(repository.key)
                val checkout = layout.repositoryCheckout(repository.key)
                val pointer = layout.repositoryShaPointer(repository.key)
                val cachedSha =
                    pointer
                        .takeIf { it.isFile }
                        ?.readText()
                        ?.let { WorkspaceMaterialization.parseShaPointer(it) }
                val mirrorPresent = mirror.isDirectory && File(mirror, "HEAD").isFile
                val checkoutPresent = File(checkout, ".git").isDirectory
                val checkoutHead = if (checkoutPresent) git.checkoutHead(checkout) else null
                val decision =
                    WorkspaceMaterialization.decide(
                        targetSha = targetSha,
                        cachedSha = cachedSha,
                        checkoutPresent = checkoutPresent,
                        mirrorPresent = mirrorPresent,
                        checkoutHeadSha = checkoutHead,
                    )
                when (decision) {
                    is WorkspaceMaterialization.CacheDecision.Unchanged -> {
                        reused++
                        logger.lifecycle(
                            "workspaceMaterializeSources: ${repository.key} unchanged at $targetSha (cache reused)",
                        )
                    }
                    is WorkspaceMaterialization.CacheDecision.Clone -> {
                        git.cloneMirror(repository.url, mirror)
                        git.ensureCommitInMirror(mirror, repository.url, decision.sha)
                        git.checkout(mirror, checkout, decision.sha)
                        writePointer(pointer, decision.sha)
                        updated++
                        logger.lifecycle(
                            "workspaceMaterializeSources: ${repository.key} cloned at ${decision.sha}",
                        )
                    }
                    is WorkspaceMaterialization.CacheDecision.Refresh -> {
                        git.fetchMirror(mirror, repository.url)
                        git.ensureCommitInMirror(mirror, repository.url, decision.sha)
                        git.checkout(mirror, checkout, decision.sha)
                        writePointer(pointer, decision.sha)
                        updated++
                        logger.lifecycle(
                            "workspaceMaterializeSources: ${repository.key} reassigned " +
                                "${decision.previousSha ?: "<none>"} -> ${decision.sha}",
                        )
                    }
                }
                repository.aliases.forEach { aliasShas[it] = targetSha }
            } catch (exception: GitCommandException) {
                throw GradleException(
                    "workspaceMaterializeSources — repository '${repository.key}' " +
                        "(${repository.url}) failed: ${exception.message}",
                    exception,
                )
            }
        }

        val target = lockFile.get().asFile
        target.parentFile?.mkdirs()
        target.writeText(WorkspaceMaterialization.renderLock(aliasShas))
        logger.lifecycle(
            "WORKSPACE MATERIALIZE SOURCES OK: ${plan.repositories.size} repo(s) " +
                "($reused reused, $updated updated), ${aliasShas.size} alias(es) -> ${target.path}",
        )
    }

    private fun resolveTarget(
        git: GitRepositoryMaterializer,
        repository: WorkspaceMaterialization.RepositoryPlan,
    ): String {
        val ref = repository.ref?.trim()
        if (ref.isNullOrEmpty()) {
            return git.lsRemoteHead(repository.url)
                ?: throw GitCommandException(
                    "cannot resolve HEAD of '${repository.url}' (repository missing, empty or unreachable)",
                )
        }
        return when {
            WorkspaceMaterialization.isSha(ref) -> ref.lowercase()
            WorkspaceMaterialization.isTag(ref) ->
                git.lsRemoteTag(repository.url, ref)
                    ?: throw GitCommandException(
                        "ref '$ref' is not a tag in '${repository.url}'",
                    )
            else ->
                throw GitCommandException(
                    "ref '$ref' is neither a 40-hex commit SHA nor a vX.Y.Z tag",
                )
        }
    }

    private fun writePointer(
        pointer: File,
        sha: String,
    ) {
        pointer.parentFile?.mkdirs()
        pointer.writeText("$sha\n")
    }
}
