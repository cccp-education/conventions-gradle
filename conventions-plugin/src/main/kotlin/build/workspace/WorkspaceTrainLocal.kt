package build.workspace

import build.sources.SourceManifest
import java.io.File

/**
 * GBL-021 D21.2 (local-first) — the **local train** domain.
 *
 * The train ceremony is implemented as a local-only rehearsal: it never talks
 * to Maven Central, the Gradle Plugin Portal or JitPack and never runs a remote
 * publication task. The only publication it knows is `publishToMavenLocal`,
 * proofed by the presence of the POM in the local Maven repository, and
 * resumable through `build/workspace/train-state.json`.
 *
 * Pure policy: every refusal, decision and rendering is unit-testable without a
 * Gradle build or a subprocess.
 */
object LocalTrainGuard {

    const val TARGET_PROPERTY: String = "workspace.train.target"

    const val ALIASES_PROPERTY: String = "workspace.train.aliases"

    const val FORCE_PROPERTY: String = "workspace.train.force"

    const val DRY_RUN_PROPERTY: String = "workspace.train.dryRun"

    const val MAVEN_LOCAL_PROPERTY: String = "workspace.train.mavenLocal"

    const val LOCAL_TARGET: String = "local"

    const val LOCAL_TASK: String = "publishToMavenLocal"

    /** Remote publication tasks that are forbidden in the local train (no GO). */
    val REMOTE_TASKS: List<String> =
        listOf(
            "publishAggregationToCentralPortal",
            "publishAllPublicationsToCentralPortal",
            "publishPlugins",
            "publishAggregationToCentralSnapshots",
            "publishAllPublicationsToCentralSnapshots",
        )

    /**
     * `null` when the target is local; an explicit refusal otherwise. A remote
     * target is never silently downgraded to local: it needs an explicit pilot GO.
     */
    fun targetViolation(target: String): String? {
        val value = target.trim().lowercase()
        if (value.isEmpty() || value == LOCAL_TARGET) return null
        return "GBL-021 D21.2 — workspaceTrain is local-only: target '$target' is refused. " +
            "Remote publication (${REMOTE_TASKS.joinToString(", ")}, JitPack, -Pchannel) requires an " +
            "explicit pilot GO; use only '$LOCAL_TARGET' ($LOCAL_TASK)."
    }

    /** `null` only for the local publish task; every other publish task is refused. */
    fun remoteTaskViolation(taskName: String): String? {
        val simple = taskName.substringAfterLast(':')
        if (simple == LOCAL_TASK) return null
        if (REMOTE_TASKS.any { simple.startsWith(it) } || simple.startsWith("publish")) {
            return "GBL-021 — remote publication task '$taskName' is forbidden by the local train (local-only)."
        }
        return null
    }

    /** A command line is valid only when it publishes locally and never selects a channel. */
    fun commandViolation(arguments: List<String>): String? {
        arguments.forEach { argument ->
            if (argument.startsWith("-Pchannel") || argument == "-Pchannel") {
                return "GBL-021 — channel selection '$argument' is forbidden in the local train; " +
                    "only mavenLocal is used."
            }
            val simple = argument.substringAfterLast(':')
            if (argument.startsWith("publish") || simple.startsWith("publish")) {
                if (simple != LOCAL_TASK) {
                    return "GBL-021 — command argument '$argument' is not the local publish task " +
                        "($LOCAL_TASK); remote publication is forbidden."
                }
            }
        }
        return null
    }

    /** The only command the local train executes inside a build directory. */
    fun localPublishCommand(
        wrapperPath: String,
        extraArguments: List<String> = emptyList(),
    ): List<String> {
        val wrapper =
            if (wrapperPath.endsWith(".bat")) {
                listOf(wrapperPath)
            } else {
                listOf("bash", wrapperPath)
            }
        val command = wrapper + listOf(LOCAL_TASK, "--no-daemon", "--console=plain") + extraArguments
        commandViolation(command)?.let { error(it) }
        return command
    }
}

/**
 * GBL-021 D21.2 — the resumable state of a local train (`train-state.json`).
 *
 * A decision is derived from two sources of truth: the **local repository probe**
 * (the POM exists ⇒ never republished, unless `force`) and the recorded state
 * (a previous failure is retried, a stale "published" entry whose POM vanished is
 * re-run). The state is written incrementally, so a crash never loses the progress.
 */
object TrainState {

    enum class Status(val id: String) {
        PUBLISHED("published"),
        ALREADY_LOCAL("already-local"),
        FAILED("failed"),
        PLANNED("planned"),
        ;

        companion object {
            fun parse(raw: String): Status? = entries.firstOrNull { it.id == raw.trim().lowercase() }
        }
    }

    data class Entry(
        val alias: String,
        val coordinate: String,
        val status: Status,
        val detail: String = "",
    )

    data class State(
        val train: String = "local",
        val target: String = LocalTrainGuard.LOCAL_TARGET,
        val entries: Map<String, Entry> = emptyMap(),
    ) {
        fun entry(alias: String): Entry? = entries[alias]
    }

    data class Parsed(val state: State?, val errors: List<String>)

    sealed class Decision {
        data class Publish(val reason: String) : Decision()

        data class Skip(val reason: String) : Decision()
    }

    fun decision(
        state: State?,
        alias: String,
        coordinate: String,
        presentLocally: Boolean,
        force: Boolean,
    ): Decision {
        val entry = state?.entry(alias)
        return when {
            force -> Decision.Publish("force republish requested")
            presentLocally ->
                Decision.Skip(
                    "already present in mavenLocal" + (entry?.let { " (state=${it.status.id})" } ?: ""),
                )
            entry != null && entry.status == Status.FAILED ->
                Decision.Publish("previous attempt failed: ${entry.detail}")
            entry != null && entry.status == Status.PUBLISHED ->
                Decision.Publish("state says published but mavenLocal has no ${coordinate.substringAfterLast(':')} POM (re-run)")
            entry != null && entry.status == Status.ALREADY_LOCAL ->
                Decision.Publish("state says already-local but mavenLocal has no POM (re-run)")
            entry != null && entry.status == Status.PLANNED -> Decision.Publish("was planned, never executed")
            else -> Decision.Publish("not published locally")
        }
    }

    fun update(
        state: State,
        entry: Entry,
    ): State {
        val entries = linkedMapOf<String, Entry>()
        entries.putAll(state.entries)
        entries[entry.alias] = entry
        return state.copy(entries = entries)
    }

    private fun escape(text: String): String =
        text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").replace("\r", " ")

    private fun sanitizeDetail(text: String): String =
        text.replace("\\", "\\\\").replace("\"", "'").replace("\n", " ").replace("\r", " ").take(300)

    fun render(
        state: State,
        at: String,
    ): String =
        buildString {
            appendLine("{")
            appendLine("  \"version\": 1,")
            appendLine("  \"train\": \"${escape(state.train)}\",")
            appendLine("  \"target\": \"${escape(state.target)}\",")
            appendLine("  \"updatedAt\": \"${escape(at)}\",")
            appendLine("  \"artifacts\": [")
            val entries = state.entries.values.toList()
            entries.forEachIndexed { index, entry ->
                val comma = if (index == entries.lastIndex) "" else ","
                appendLine(
                    "    {\"alias\": \"${escape(entry.alias)}\", \"coordinate\": \"${escape(entry.coordinate)}\", " +
                        "\"status\": \"${entry.status.id}\", \"detail\": \"${sanitizeDetail(entry.detail)}\"}$comma",
                )
            }
            appendLine("  ]")
            appendLine("}")
        }

    private val ENTRY_LINE =
        Regex(
            """^\{"alias": "([^"]*)", "coordinate": "([^"]*)", "status": "([^"]*)", "detail": "([^"]*)"},?$""",
        )

    fun parse(text: String): Parsed {
        if (text.isBlank()) return Parsed(null, emptyList())
        var train = "local"
        var target = LocalTrainGuard.LOCAL_TARGET
        var sawArtifacts = false
        val errors = mutableListOf<String>()
        val entries = linkedMapOf<String, Entry>()
        text.lineSequence().forEachIndexed { index, raw ->
            val line = raw.trim()
            when {
                line.startsWith("\"train\":") ->
                    train = line.substringAfter(':').trim().trim(',').trim('"')
                line.startsWith("\"target\":") ->
                    target = line.substringAfter(':').trim().trim(',').trim('"')
                line.startsWith("\"artifacts\":") -> sawArtifacts = true
                line.startsWith("{\"alias\":") -> {
                    val match = ENTRY_LINE.find(line)
                    if (match == null) {
                        errors += "line ${index + 1}: malformed artifact entry"
                    } else {
                        val status = Status.parse(match.groupValues[3])
                        if (status == null) {
                            errors += "line ${index + 1}: unknown status '${match.groupValues[3]}'"
                        } else {
                            val alias = match.groupValues[1]
                            entries[alias] =
                                Entry(
                                    alias = alias,
                                    coordinate = match.groupValues[2],
                                    status = status,
                                    detail = match.groupValues[4],
                                )
                        }
                    }
                }
            }
        }
        if (!sawArtifacts) errors += "missing 'artifacts' array"
        if (errors.isNotEmpty()) return Parsed(null, errors)
        return Parsed(State(train = train, target = target, entries = entries), emptyList())
    }
}

/** GBL-021 D21.2 — the local repository probe: the POM in `mavenLocal` is the proof. */
object LocalTrainProbe {

    fun pomPath(
        mavenLocal: File,
        coordinate: String,
    ): File {
        val parts = coordinate.split(':')
        require(parts.size == 3) { "coordinate must be group:artifact:version (was '$coordinate')" }
        val group = parts[0].replace('.', '/')
        val artifact = parts[1]
        val version = parts[2]
        return File(File(File(mavenLocal, group), artifact), version)
            .resolve("$artifact-$version.pom")
    }

    fun present(
        mavenLocal: File,
        coordinate: String,
    ): Boolean = pomPath(mavenLocal, coordinate).isFile
}

/**
 * GBL-021 D21.2 — the local train plan: the ordered DAG steps (N0→N4) either read
 * from `release.lock.yml` or computed from `sources.yml` + catalogue, filtered by
 * the optional `-Pworkspace.train.aliases` subset. Never writes a version.
 */
object LocalTrainPlan {

    /** GBL-021 D21.2 — the authority build publishes the BOM and the catalogue. */
    const val AUTHORITY_ALIAS: String = "workspace-bom"

    const val AUTHORITY_REPO: String = "https://github.com/cccp-education/workspace-bom"

    data class Result(
        val steps: List<WorkspaceTrain.Step>,
        val warnings: List<String>,
        val errors: List<String>,
    )

    fun parseLock(
        lockText: String,
        manifest: SourceManifest,
    ): Result {
        val errors = manifest.errors.toMutableList()
        val warnings = mutableListOf<String>()
        val steps = mutableListOf<WorkspaceTrain.Step>()
        var alias: String? = null
        var layer = ""
        var coordinate = ""
        var tag = ""
        var ref: String? = null

        fun flush() {
            val current = alias ?: return
            val source = manifest.entries[current]
            if (source == null) {
                errors += "'$current' is in the train lock but missing from sources.yml"
            } else {
                val rank = WorkspaceGraph.layerRank(layer)
                if (rank < 0) errors += "'$current': invalid layer '$layer'"
                if (coordinate.isBlank()) errors += "'$current': missing coordinate in the train lock"
                if (tag.isBlank()) warnings += "'$current': missing tag in the train lock"
                steps +=
                    WorkspaceTrain.Step(
                        alias = current,
                        layer = rank,
                        coordinate = coordinate,
                        version = coordinate.substringAfterLast(':'),
                        tag = tag,
                        ref = ref,
                        repo = source.repo,
                        subdir = source.subdir,
                    )
            }
            alias = null
            layer = ""
            coordinate = ""
            tag = ""
            ref = null
        }

        lockText.lineSequence().forEach { raw ->
            val line = raw.trim()
            when {
                raw.startsWith("  ") && !raw.startsWith("    ") && line.endsWith(":") -> {
                    flush()
                    alias = line.removeSuffix(":")
                }
                line.startsWith("layer:") -> layer = line.removePrefix("layer:").trim()
                line.startsWith("coordinate:") -> coordinate = line.removePrefix("coordinate:").trim()
                line.startsWith("tag:") -> tag = line.removePrefix("tag:").trim()
                line.startsWith("ref:") -> ref = line.removePrefix("ref:").trim().ifBlank { null }
            }
        }
        flush()
        if (steps.isEmpty() && errors.isEmpty()) errors += "the train lock lists no artefact"
        return Result(
            steps = steps.sortedWith(compareBy({ it.layer }, { it.alias })),
            warnings = warnings,
            errors = errors,
        )
    }

    fun plan(
        manifest: SourceManifest,
        versions: Map<String, String>,
        root: File,
        lockText: String?,
        selected: Set<String> = emptySet(),
    ): Result {
        val base =
            if (!lockText.isNullOrBlank()) {
                parseLock(lockText, manifest)
            } else {
                val plan = WorkspaceTrain.plan(manifest, versions, root)
                Result(plan.steps, plan.warnings, plan.errors)
            }
        val errors = base.errors.toMutableList()
        val allSteps = base.steps.toMutableList()
        val known = allSteps.map { it.alias }.toMutableSet()
        // The authority (workspace-bom + workspace-catalog) is not listed in
        // sources.yml (it is the manifest owner), so an explicit selection has
        // to synthesize its N0 step from the catalogue.
        if (AUTHORITY_ALIAS in selected && AUTHORITY_ALIAS !in known) {
            val version = versions[AUTHORITY_ALIAS]
            if (version == null) {
                errors +=
                    "workspaceTrain: '$AUTHORITY_ALIAS' has no version in the catalogue [versions] block"
            } else {
                allSteps +=
                    WorkspaceTrain.Step(
                        alias = AUTHORITY_ALIAS,
                        layer = WorkspaceGraph.layerRank("N0"),
                        coordinate = "education.cccp:$AUTHORITY_ALIAS:$version",
                        version = version,
                        tag = "v$version",
                        ref = null,
                        repo = AUTHORITY_REPO,
                        subdir = "",
                    )
                known += AUTHORITY_ALIAS
            }
        }
        val unknown = selected - known
        if (unknown.isNotEmpty()) errors += "workspaceTrain: unknown alias(es) ${unknown.sorted()}"
        val steps =
            if (selected.isEmpty()) {
                base.steps
            } else {
                allSteps
                    .filter { it.alias in selected }
                    .sortedWith(compareBy({ it.layer }, { it.alias }))
            }
        return Result(steps = steps, warnings = base.warnings, errors = errors)
    }

    fun buildDirectory(
        root: File,
        step: WorkspaceTrain.Step,
    ): File {
        val repoDir = File(root, step.repo.substringAfterLast('/'))
        val subdir = step.subdir.trim().trim('/')
        return if (subdir.isEmpty() || subdir == "." || subdir == repoDir.name) {
            repoDir
        } else {
            File(repoDir, subdir)
        }
    }

    fun wrapper(directory: File): File? =
        listOf("gradlew", "gradlew.bat")
            .map { File(directory, it) }
            .firstOrNull { it.isFile }
}

/** GBL-021 D21.2 — the final local train report (human-readable, never versioned). */
object LocalTrainReport {

    data class Row(
        val alias: String,
        val coordinate: String,
        val status: String,
        val detail: String,
    )

    fun render(
        train: String,
        target: String,
        rows: List<Row>,
        at: String,
        dryRun: Boolean,
    ): String =
        buildString {
            appendLine("# Local train report — $train")
            appendLine()
            appendLine("- target: $target (local only, no remote publication)")
            appendLine("- at: $at")
            appendLine("- mode: ${if (dryRun) "dry-run (no publication)" else "local publication"}")
            appendLine("- published: ${rows.count { it.status == TrainState.Status.PUBLISHED.id }}")
            appendLine("- already-local: ${rows.count { it.status == TrainState.Status.ALREADY_LOCAL.id }}")
            appendLine("- planned: ${rows.count { it.status == TrainState.Status.PLANNED.id }}")
            appendLine("- failed: ${rows.count { it.status == TrainState.Status.FAILED.id }}")
            appendLine()
            appendLine("| alias | coordinate | status | detail |")
            appendLine("|---|---|---|---|")
            rows.forEach { row ->
                val detail = row.detail.replace("|", "/").replace("\n", " ")
                appendLine("| ${row.alias} | ${row.coordinate} | ${row.status} | $detail |")
            }
        }
}
