package build.workspace

import build.sources.SourceManifest
import java.io.File
import java.time.Instant
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * GBL-021 D21.2 (local-first) — the **local** `workspaceTrain` task.
 *
 * Orchestrates a local-only train in DAG order (N0→N4) from
 * `release.lock.yml` (or the manifest/catalogue plan):
 *
 *  * runs only `publishToMavenLocal` in each included build (never
 *    `publishAggregationToCentralPortal`, `publishPlugins`, JitPack or a
 *    `-Pchannel` selection — refused by [LocalTrainGuard]);
 *  * resumes through `build/workspace/train-state.json`: an artefact already
 *    present in `mavenLocal` is not republished;
 *  * proves every publication with a **local probe** (POM in `mavenLocal`, no
 *    network) and writes a final report.
 *
 * `-Pworkspace.train.dryRun=true` writes the plan/report without publishing or
 * mutating the state file. Never wired to `check`, never writes a version.
 */
@DisableCachingByDefault(because = "Runs nested local publishToMavenLocal and mutates train-state.json; always evaluated.")
abstract class WorkspaceTrainLocalTask : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val manifest: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val catalogue: RegularFileProperty

    /** `release.lock.yml` when present; otherwise the plan is computed from the manifest. */
    @get:Internal
    abstract val lock: RegularFileProperty

    @get:Internal
    abstract val workspaceRoot: DirectoryProperty

    @get:Internal
    abstract val stateFile: RegularFileProperty

    @get:Internal
    abstract val reportFile: RegularFileProperty

    @get:Internal
    abstract val mavenLocal: DirectoryProperty

    @get:Input
    abstract val target: Property<String>

    @get:Input
    abstract val train: Property<String>

    /** Optional subset `-Pworkspace.train.aliases=a,b` (unknown aliases fail loudly). */
    @get:Input
    abstract val aliases: ListProperty<String>

    @get:Input
    abstract val force: Property<Boolean>

    @get:Input
    abstract val dryRun: Property<Boolean>

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun run() {
        val targetValue = target.get()
        LocalTrainGuard.targetViolation(targetValue)?.let { throw GradleException(it) }

        val manifestFile = manifest.get().asFile
        if (!manifestFile.isFile) {
            throw GradleException("workspaceTrain — the provenance manifest is missing: ${manifestFile.path}")
        }
        val parsedManifest = SourceManifest.parse(manifestFile.readText())
        val versions = WorkspaceVersions.versionsFromCatalogue(catalogue.get().asFile.readText())
        val lockText = lock.orNull?.asFile?.takeIf { it.isFile }?.readText()
        val plan =
            LocalTrainPlan.plan(
                manifest = parsedManifest,
                versions = versions,
                root = workspaceRoot.get().asFile,
                lockText = lockText,
                selected = aliases.get().toSet(),
            )
        if (plan.errors.isNotEmpty()) {
            throw GradleException(
                "workspaceTrain is invalid (${plan.errors.size} finding(s)):\n" +
                    plan.errors.joinToString("\n") { "  - $it" },
            )
        }
        plan.warnings.forEach { logger.warn("workspaceTrain: $it") }

        val trainName = train.get().ifBlank { "local" }
        val mavenLocalDir = mavenLocal.get().asFile
        val stateFileObj = stateFile.get().asFile
        val reportFileObj = reportFile.get().asFile
        val existing =
            if (stateFileObj.isFile) {
                val parsed = TrainState.parse(stateFileObj.readText())
                if (parsed.errors.isNotEmpty()) {
                    throw GradleException(
                        "workspaceTrain — cannot resume: '${stateFileObj.path}' is malformed:\n" +
                            parsed.errors.joinToString("\n") { "  - $it" },
                    )
                }
                parsed.state
            } else {
                null
            }
        var state =
            existing?.copy(train = trainName, target = LocalTrainGuard.LOCAL_TARGET)
                ?: TrainState.State(train = trainName, target = LocalTrainGuard.LOCAL_TARGET)
        val rows = mutableListOf<LocalTrainReport.Row>()
        val isDryRun = dryRun.get()
        val isForce = force.get()
        var published = 0
        var alreadyLocal = 0

        fun persist() {
            stateFileObj.parentFile?.mkdirs()
            stateFileObj.writeText(TrainState.render(state, Instant.now().toString()))
        }

        fun writeReport() {
            reportFileObj.parentFile?.mkdirs()
            reportFileObj.writeText(
                LocalTrainReport.render(
                    train = trainName,
                    target = LocalTrainGuard.LOCAL_TARGET,
                    rows = rows.toList(),
                    at = Instant.now().toString(),
                    dryRun = isDryRun,
                ),
            )
        }

        fun fail(
            step: WorkspaceTrain.Step,
            detail: String,
        ): Nothing {
            val entry = TrainState.Entry(step.alias, step.coordinate, TrainState.Status.FAILED, detail)
            state = TrainState.update(state, entry)
            persist()
            rows += LocalTrainReport.Row(step.alias, step.coordinate, entry.status.id, detail)
            writeReport()
            throw GradleException(
                "GBL-021 — local train failed at '${step.alias}' (${step.coordinate}):\n$detail\n" +
                    "State saved in ${stateFileObj.path} — fix and re-run workspaceTrain to resume.",
            )
        }

        if (isDryRun) {
            plan.steps.forEach { step ->
                val present = LocalTrainProbe.present(mavenLocalDir, step.coordinate)
                val decision = TrainState.decision(state, step.alias, step.coordinate, present, isForce)
                val status =
                    if (present && !isForce) TrainState.Status.ALREADY_LOCAL else TrainState.Status.PLANNED
                val reason =
                    when (decision) {
                        is TrainState.Decision.Skip -> decision.reason
                        is TrainState.Decision.Publish -> decision.reason
                    }
                val detail =
                    when (decision) {
                        is TrainState.Decision.Skip -> reason
                        is TrainState.Decision.Publish ->
                            "$reason; would run ${LocalTrainGuard.LOCAL_TASK}"
                    }
                rows += LocalTrainReport.Row(step.alias, step.coordinate, status.id, detail)
                if (status == TrainState.Status.PLANNED) {
                    logger.lifecycle("workspaceTrain (dry-run): would publish ${step.alias} (${step.coordinate})")
                } else {
                    logger.lifecycle("workspaceTrain (dry-run): skip ${step.alias} ($reason)")
                }
                if (status == TrainState.Status.ALREADY_LOCAL) alreadyLocal++
            }
            writeReport()
            val planned = rows.count { it.status == TrainState.Status.PLANNED.id }
            logger.lifecycle(
                "WORKSPACE TRAIN PLAN OK (dry-run, target=local): $planned to publish, " +
                    "$alreadyLocal already local — no publication, no state write",
            )
            return
        }

        val root = workspaceRoot.get().asFile
        plan.steps.forEach { step ->
            val present = LocalTrainProbe.present(mavenLocalDir, step.coordinate)
            val decision = TrainState.decision(state, step.alias, step.coordinate, present, isForce)
            if (decision is TrainState.Decision.Skip) {
                val entry =
                    TrainState.Entry(
                        step.alias,
                        step.coordinate,
                        TrainState.Status.ALREADY_LOCAL,
                        decision.reason,
                    )
                state = TrainState.update(state, entry)
                persist()
                rows += LocalTrainReport.Row(step.alias, step.coordinate, entry.status.id, entry.detail)
                logger.lifecycle("workspaceTrain: skip ${step.alias} — ${decision.reason}")
                alreadyLocal++
                return@forEach
            }

            val directory = LocalTrainPlan.buildDirectory(root, step)
            if (!directory.isDirectory) {
                fail(step, "build directory missing at ${directory.path} (workspaceRoot=${root.path})")
            }
            val wrapper =
                LocalTrainPlan.wrapper(directory)
                    ?: fail(step, "no Gradle wrapper (gradlew/gradlew.bat) in ${directory.path}")
            val command = LocalTrainGuard.localPublishCommand(wrapper.absolutePath)
            LocalTrainGuard.commandViolation(command)?.let { fail(step, it) }
            logger.lifecycle(
                "workspaceTrain: publish ${step.alias} (${step.coordinate}) in ${directory.path} " +
                    "-> ${LocalTrainGuard.LOCAL_TASK}",
            )
            val (exit, output) = run(command, directory, step.alias)
            if (exit != 0) {
                val detail = output.trim().lineSequence().toList().takeLast(20).joinToString("\n")
                fail(
                    step,
                    "local publication failed ('${command.joinToString(" ")}' exited with $exit)" +
                        if (detail.isNotEmpty()) ":\n$detail" else "",
                )
            }
            if (!LocalTrainProbe.present(mavenLocalDir, step.coordinate)) {
                fail(
                    step,
                    "${LocalTrainGuard.LOCAL_TASK} succeeded but the POM was not found in mavenLocal: " +
                        LocalTrainProbe.pomPath(mavenLocalDir, step.coordinate).path,
                )
            }
            val entry =
                TrainState.Entry(
                    step.alias,
                    step.coordinate,
                    TrainState.Status.PUBLISHED,
                    "${LocalTrainGuard.LOCAL_TASK} OK; local POM present",
                )
            state = TrainState.update(state, entry)
            persist()
            rows += LocalTrainReport.Row(step.alias, step.coordinate, entry.status.id, entry.detail)
            logger.lifecycle("workspaceTrain: published locally ${step.alias} (${step.coordinate})")
            published++
        }

        writeReport()
        logger.lifecycle(
            "WORKSPACE TRAIN OK (target=local): $published published, $alreadyLocal already local " +
                "(${plan.steps.size} artefact(s), state=${stateFileObj.path}, report=${reportFileObj.path}) — " +
                "no remote publication",
        )
    }

    private fun run(
        command: List<String>,
        directory: File,
        label: String,
    ): Pair<Int, String> {
        val builder = ProcessBuilder(command)
        builder.directory(directory)
        builder.redirectErrorStream(true)
        val process =
            try {
                builder.start()
            } catch (exception: Exception) {
                throw GradleException(
                    "workspaceTrain — cannot execute '${command.joinToString(" ")}' for '$label': " +
                        "${exception.message}",
                    exception,
                )
            }
        val output = process.inputStream.bufferedReader().use { it.readText() }
        val exit = process.waitFor()
        return exit to output
    }
}
