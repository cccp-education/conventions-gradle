package build.workspace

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
 * `git ls-remote --tags` snapshot; for annotated tags the dereferenced
 * `vX^{}` commit is compared to the lock `ref`. The HTTP proof stays in
 * `awaitPropagation`; this guard is local and read-only.
 */
@DisableCachingByDefault(because = "Compares the lock to a git snapshot; cheap and always evaluated.")
abstract class VerifyTagCommitIdentityTask : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val lock: RegularFileProperty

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
        val refs =
            TagCommitIdentity.parseRemoteTags(
                remoteTags.get().asFile.readText(),
            )
        val findings = TagCommitIdentity.verify(lockFile.readText(), refs)
        if (findings.isNotEmpty()) {
            throw GradleException(
                "GBL-026 — the train lock does not match the tagged commits (${findings.size} finding(s)):\n" +
                    findings.joinToString("\n") { "  - $it" },
            )
        }
        logger.lifecycle("TAG COMMIT OK: ${refs.size} tag(s) match the lock refs")
    }
}
