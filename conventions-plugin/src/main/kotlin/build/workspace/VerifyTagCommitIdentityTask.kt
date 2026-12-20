package build.workspace

import build.sources.SourceManifest
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * GBL-026 US-1 — the train lock must be the commit actually tagged.
 *
 * Reads the train lock (`release.lock.yml`, `tag`/`ref` per artefact) and a
 * `git ls-remote --tags` snapshot **keyed by repository** (a train spans many
 * repos whose tag namespaces collide, `v0.0.2` exists in several boroughs);
 * for annotated tags the dereferenced `vX^{}` commit is compared to the lock
 * `ref`. The HTTP proof stays in `awaitPropagation`; this guard is local and
 * read-only.
 */
@DisableCachingByDefault(because = "Compares the lock to a git snapshot; cheap and always evaluated.")
abstract class VerifyTagCommitIdentityTask : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val lock: RegularFileProperty

    /** `sources.yml` — the alias → repo mapping that scopes each tag namespace. */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val manifest: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val remoteTags: RegularFileProperty

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun verify() {
        val lockFile = lock.get().asFile
        if (!lockFile.isFile) {
            throw GradleException("no train lock at ${lockFile.path} — run workspaceTrainPlan first")
        }
        val repos =
            SourceManifest
                .parse(manifest.get().asFile.readText())
                .entries
                .mapValues { (_, source) -> source.repo }
        val refsByRepo = TagCommitIdentity.parseRemoteTagsByRepo(remoteTags.get().asFile.readText())
        val findings = TagCommitIdentity.verify(lockFile.readText(), repos, refsByRepo)
        if (findings.isNotEmpty()) {
            throw GradleException(
                "GBL-026 — the train lock does not match the tagged commits (${findings.size} finding(s)):\n" +
                    findings.joinToString("\n") { "  - $it" },
            )
        }
        logger.lifecycle("TAG COMMIT OK: ${refsByRepo.size} repo(s), every lock ref is its tagged commit")
    }
}
