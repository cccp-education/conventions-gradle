package build.workspace

import build.catalogue.CatalogueProjection
import build.sources.SourceManifest
import java.io.File
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/** GBL-017 US-3 — writes the resolution lock from the current `.git` HEADs. */
@DisableCachingByDefault(because = "Reads every source's .git HEAD; the lock is a produced artefact, never cached.")
abstract class GenerateWorkspaceLockTask : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val manifest: RegularFileProperty

    @get:Internal
    abstract val workspaceRoot: DirectoryProperty

    @get:OutputFile
    abstract val lockFile: RegularFileProperty

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun generate() {
        val rendered =
            WorkspaceLock.render(SourceManifest.parse(manifest.get().asFile.readText()), workspaceRoot.get().asFile)
        rendered.warnings.forEach { logger.warn("workspaceLock: $it") }
        val target = lockFile.get().asFile
        target.parentFile?.mkdirs()
        target.writeText(rendered.content)
        logger.lifecycle("WORKSPACE LOCK OK: ${rendered.pinned} pinned source(s) -> ${target.path}")
    }
}

/** GBL-017 US-5 — writes the train plan (`release.lock.yml`), never publishes. */
@DisableCachingByDefault(because = "Reads the .git HEADs and writes the immutable train manifest; planning is cheap.")
abstract class GenerateWorkspaceTrainPlanTask : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val manifest: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val catalogue: RegularFileProperty

    @get:Internal
    abstract val workspaceRoot: DirectoryProperty

    @get:Input
    abstract val train: Property<String>

    /** GBL-026 US-1 — `git ls-remote --tags` snapshot; its commits are the lock refs. */
    @get:InputFile
    @get:org.gradle.api.tasks.Optional
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val remoteTags: RegularFileProperty

    @get:OutputFile
    abstract val lockFile: RegularFileProperty

    @get:OutputFile
    abstract val runbookFile: RegularFileProperty

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun plan() {
        val refsByRepo =
            remoteTags.orNull?.asFile
                ?.takeIf { it.isFile }
                ?.let { TagCommitIdentity.parseRemoteTagsByRepo(it.readText()) }
                ?: emptyMap()
        val plan =
            WorkspaceTrain.plan(
                SourceManifest.parse(manifest.get().asFile.readText()),
                CatalogueProjection.versions(catalogue.get().asFile.readText()),
                workspaceRoot.get().asFile,
                refsByRepo,
            )
        if (plan.errors.isNotEmpty()) {
            throw GradleException(
                "workspaceTrainPlan is invalid (${plan.errors.size} finding(s)):\n" +
                    plan.errors.joinToString("\n") { "  - $it" },
            )
        }
        plan.warnings.forEach { logger.warn("workspaceTrainPlan: $it") }
        val target = lockFile.get().asFile
        target.parentFile?.mkdirs()
        target.writeText(WorkspaceTrain.render(plan, train.get()))
        val runbook = runbookFile.get().asFile
        runbook.parentFile?.mkdirs()
        runbook.writeText(WorkspaceTrain.renderRunbook(plan, train.get()))
        logger.lifecycle(
            "WORKSPACE TRAIN PLAN OK: ${plan.steps.size} artefact(s) ordered by layer -> ${target.path}",
        )
    }
}

/** GBL-017 US-4 — compares the consumer surface of an artefact with the published one. */
@DisableCachingByDefault(because = "Compares two committed surface files; cheap and always evaluated.")
abstract class VerifyBumpMatchesSurfaceTask : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val publishedSurface: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val currentSurface: RegularFileProperty

    @get:Input
    abstract val publishedVersion: Property<String>

    @get:Input
    abstract val currentVersion: Property<String>

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun verify() {
        val verdict =
            WorkspaceSurface.compare(
                publishedSurface.get().asFile.readText(),
                currentSurface.get().asFile.readText(),
                publishedVersion.get(),
                currentVersion.get(),
            )
        verdict.warnings.forEach { logger.warn("verifyBumpMatchesSurface: $it") }
        if (!verdict.ok) {
            throw GradleException(
                "GBL-017 D10 — the consumer surface changed without a version bump:\n" +
                    verdict.findings.joinToString("\n") { "  - $it" } +
                    "\nPublished ${publishedVersion.get()}, current ${currentVersion.get()}.",
            )
        }
        logger.lifecycle("SURFACE OK: ${currentVersion.get()} matches its consumer surface")
    }
}

/**
 * GBL-017 US-4 — the consumer surface is a set of lines (coordinates, POM
 * dependencies, plugin ids, task names, public signatures), order-insensitive.
 * A change with the same version is a violation; a bump with no change is a
 * warning (D10: bump only when the surface changes).
 */
object WorkspaceSurface {

    data class Verdict(val ok: Boolean, val findings: List<String>, val warnings: List<String>)

    fun normalize(text: String): String =
        text.lineSequence()
            .map { it.trimEnd() }
            .filter { it.isNotBlank() }
            .sorted()
            .joinToString("\n")

    fun compare(
        published: String,
        current: String,
        publishedVersion: String,
        currentVersion: String,
    ): Verdict {
        val before = normalize(published)
        val after = normalize(current)
        if (before == after) {
            val warnings =
                if (publishedVersion != currentVersion) {
                    listOf("version bumped ($publishedVersion -> $currentVersion) with an unchanged surface")
                } else {
                    emptyList()
                }
            return Verdict(ok = true, findings = emptyList(), warnings = warnings)
        }
        val added = after.lines() - before.lines().toSet()
        val removed = before.lines() - after.lines().toSet()
        val findings =
            (added.map { "surface added: $it" } + removed.map { "surface removed: $it" }).sorted()
        if (publishedVersion == currentVersion) {
            return Verdict(ok = false, findings = findings, warnings = emptyList())
        }
        return Verdict(ok = true, findings = emptyList(), warnings = emptyList())
    }
}

/** GBL-021 D21.2 — the train lock must match the tags actually pushed. */
@DisableCachingByDefault(because = "Compares two small manifests; cheap and always evaluated.")
abstract class VerifyTrainLockTask : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val lock: RegularFileProperty

    /** Lines `alias tag` (or `alias=tag`), produced by a `git ls-remote --tags` step. */
    @get:Internal
    abstract val tags: RegularFileProperty

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun verify() {
        val lockFile = lock.get().asFile
        if (!lockFile.isFile) {
            throw GradleException("no train lock at ${lockFile.path} — run workspaceTrainPlan first")
        }
        val tagsFile = tags.get().asFile
        val tags =
            if (tagsFile.isFile) {
                tagsFile.readLines()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && !it.startsWith("#") }
                    .mapNotNull { line ->
                        val parts = line.replace("=", " ").split(Regex("\\s+")).filter { it.isNotEmpty() }
                        if (parts.size >= 2) parts[0] to parts[1] else null
                    }.toMap()
            } else {
                emptyMap()
            }
        val findings = WorkspaceTrain.verifyLock(lockFile.readText(), tags)
        if (findings.isNotEmpty()) {
            throw GradleException(
                "GBL-021 — the train lock does not match the pushed tags (${findings.size} finding(s)):\n" +
                    findings.joinToString("\n") { "  - $it" },
            )
        }
        logger.lifecycle("TRAIN LOCK OK: ${tags.size} tag(s) match the lock")
    }
}
