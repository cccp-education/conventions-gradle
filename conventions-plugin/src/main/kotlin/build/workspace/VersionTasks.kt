package build.workspace

import build.catalogue.CatalogueProjection
import java.io.File
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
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

/** GBL-022 D22 — read-only: what `workspaceBump` would do. Never writes. */
@DisableCachingByDefault(because = "Prints the next versions; no output to cache.")
abstract class NextVersionTask : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val catalogue: RegularFileProperty

    /** Empty = every catalogue version. */
    @get:Input
    abstract val aliases: ListProperty<String>

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun print() {
        val versions = WorkspaceVersions.versionsFromCatalogue(catalogue.get().asFile.readText())
        val selected = aliases.get().ifEmpty { versions.keys.toList() }
        val rows =
            selected.sorted().map { alias ->
                val current = versions[alias] ?: "—"
                alias to "$current -> ${WorkspaceVersions.nextPatch(current) ?: "?"}"
            }
        logger.lifecycle("NEXT VERSIONS (read-only):")
        rows.forEach { (alias, change) -> logger.lifecycle("  $alias: $change") }
    }
}

/** GBL-022 D22 — the **only** writer of versions: catalogue + Central projection + pending. */
@DisableCachingByDefault(because = "Writes the catalogue by hand; always evaluated.")
abstract class BumpVersionsTask : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val catalogue: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val centralCatalogue: RegularFileProperty

    @get:Input
    abstract val aliases: ListProperty<String>

    /** `-Pworkspace.bump.<alias>=x.y.z` — explicit target, wins over the next patch. */
    @get:Input
    abstract val explicitTargets: MapProperty<String, String>

    @get:Input
    abstract val reason: Property<String>

    @get:Input
    abstract val confirm: Property<Boolean>

    @get:OutputFile
    abstract val pendingFile: RegularFileProperty

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun bump() {
        WorkspaceProposal.bumpRefusal(confirm.get())?.let { throw GradleException(it) }
        val selected = aliases.get()
        val explicit = explicitTargets.get()
        val text = catalogue.get().asFile.readText()
        val rawVersions = CatalogueProjection.versions(text)
        val versions = rawVersions.mapValues { (_, value) -> value.removePrefix("v") }
        val allAliases = rawVersions.keys
        val targets =
            when {
                selected == listOf("all") -> allAliases.toList()
                selected.isNotEmpty() -> selected
                // An explicit target is itself an explicit act: no separate selection needed.
                else -> explicit.keys.toList()
            }
        if (targets.isEmpty()) {
            throw GradleException(
                "workspaceBump requires -Pworkspace.bump=alias[,alias…] (or 'all', or -Pworkspace.bump.<alias>=x.y.z): " +
                    "a bump is an explicit act (D22)",
            )
        }
        val unknown = (targets - allAliases) + (explicit.keys - allAliases)
        if (unknown.isNotEmpty()) throw GradleException("workspaceBump: unknown alias(es) $unknown")
        val notSelected = explicit.keys - targets.toSet()
        if (notSelected.isNotEmpty()) {
            throw GradleException("workspaceBump: explicit target(s) $notSelected not selected by -Pworkspace.bump")
        }

        val bumps = linkedMapOf<String, String>()
        val pending = linkedMapOf<String, Pair<String, String>>()
        targets.sorted().forEach { alias ->
            val current = versions.getValue(alias)
            val explicitValue = explicit[alias]
            val target =
                if (explicitValue != null) {
                    WorkspaceVersions.resolveTarget(rawVersions.getValue(alias), explicitValue)
                        ?: throw GradleException(
                            "workspaceBump: '$alias' has an invalid explicit target '$explicitValue' (expected x.y.z)",
                        )
                } else {
                    WorkspaceVersions.nextPatch(rawVersions.getValue(alias))
                        ?: throw GradleException("workspaceBump: '$alias' has a non x.y.z version '$current'")
                }
            if (target.removePrefix("v") == current) {
                throw GradleException("workspaceBump: '$alias' target $current equals its current version")
            }
            bumps[alias] = target
            pending[alias] = current to target.removePrefix("v")
        }
        val bumped = WorkspaceVersions.bump(text, bumps)
        catalogue.get().asFile.writeText(bumped)
        centralCatalogue.get().asFile.writeText(CatalogueProjection.project(bumped))
        val pendingTarget = pendingFile.get().asFile
        pendingTarget.parentFile?.mkdirs()
        pendingTarget.writeText(WorkspaceVersions.renderPending(WorkspaceVersions.Pending(reason.get(), pending)))
        logger.lifecycle(
            "WORKSPACE BUMP OK: ${pending.size} artefact(s) — ${pending.entries.joinToString { "${it.key}->${it.value.second}" }}",
        )
        logger.lifecycle("Next: publish (workspaceTrain), await propagation, then the catalogue is already declared (D22 order).")
    }
}

/** GBL-022 D22 — refuses a catalogue version change not declared in `release/pending.yml`. */
@DisableCachingByDefault(because = "Compares two small files; cheap and always evaluated.")
abstract class VerifyVersionPinnedTask : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val catalogue: RegularFileProperty

    @get:Internal
    abstract val locked: RegularFileProperty

    @get:Internal
    abstract val pending: RegularFileProperty

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun verify() {
        val current = WorkspaceVersions.versionsFromCatalogue(catalogue.get().asFile.readText())
        val lockedFile = locked.orNull?.asFile
        val lockedVersions = lockedFile?.takeIf { it.isFile }?.let { WorkspaceVersions.versionsFromLock(it.readText()) }
        val pendingVersions =
            pending.orNull?.asFile?.takeIf { it.isFile }
                ?.let { WorkspaceVersions.parsePending(it.readText()).toVersions() }
                ?: emptyMap()

        if (lockedVersions == null) {
            logger.warn(
                "verifyVersionPinned: no release lock — the guard is inactive until the first train " +
                    "(no implicit bump can be detected yet)",
            )
            return
        }
        val findings = WorkspaceVersions.verifyPinned(current, lockedVersions, pendingVersions)
        if (findings.isNotEmpty()) {
            throw GradleException(
                "GBL-022 — catalogue version(s) not declared by a bump (${findings.size} finding(s)):\n" +
                    findings.joinToString("\n") { "  - $it" } +
                    "\nA version changes only through `workspaceBump` (explicit), never in the loop.",
            )
        }
        logger.lifecycle("VERSION PINNED OK: no undeclared bump")
    }
}

/** GBL-022 D22.7 — read-only train proposal (never writes a version). */
@DisableCachingByDefault(because = "Writes a proposal report; regenerating is cheaper than hashing it.")
abstract class ProposeTrainTask : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val catalogue: RegularFileProperty

    @get:Input
    abstract val reason: Property<String>

    @get:OutputFile
    abstract val proposalFile: RegularFileProperty

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun propose() {
        val versions = WorkspaceVersions.versionsFromCatalogue(catalogue.get().asFile.readText())
        val lines = WorkspaceProposal.build(versions)
        val target = proposalFile.get().asFile
        target.parentFile?.mkdirs()
        target.writeText(WorkspaceProposal.render(lines, reason.get()))
        logger.lifecycle("TRAIN PROPOSAL (no bump, no publication): ${target.path}")
        lines.forEach { logger.lifecycle("  ${it.alias}: ${it.current} -> ${it.next}") }
    }
}
