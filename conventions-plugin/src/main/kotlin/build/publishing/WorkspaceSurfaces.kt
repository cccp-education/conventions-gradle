package build.publishing

import build.sources.SourceManifest
import build.workspace.WorkspaceGraph
import build.workspace.WorkspaceMaterialization
import java.io.File
import java.security.MessageDigest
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
 * GBL-021 D21.3 — the **surface generated per components/artefact**.
 *
 * `printSurface` already writes one artefact's consumer surface
 * (`build/surface.txt`) in every publishing build. This object turns it into a
 * workspace-wide collection: it derives one target per source build from
 * `sources.yml` (plus the authority build) and names the deterministic output
 * files, without ever writing a version or publishing anything.
 *
 * Pure: the plan and the index are unit-tested without a build or a subprocess.
 */
object WorkspaceSurfaces {

    /** The authority build is part of the collected surfaces (its own root build). */
    const val AUTHORITY_ALIAS: String = "workspace-bom"

    data class Target(
        val alias: String,
        val path: String,
        val layer: Int,
        val authority: Boolean = false,
    )

    data class Plan(
        val targets: List<Target>,
        val errors: List<String>,
    )

    data class Collected(
        val alias: String,
        val buildPath: String,
        val surfaceFile: String,
        val sha256: String,
    )

    fun plan(
        manifest: SourceManifest,
        selected: Set<String> = emptySet(),
    ): Plan {
        val errors = manifest.errors.toMutableList()
        val targets = mutableListOf<Target>()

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
            targets += Target(entry.alias, path, WorkspaceGraph.layerRank(entry.layer))
        }

        if (targets.none { it.alias == AUTHORITY_ALIAS }) {
            targets += Target(AUTHORITY_ALIAS, AUTHORITY_ALIAS, WorkspaceGraph.layerRank("N0"), authority = true)
        }

        val known = targets.map { it.alias }.toSet()
        val unknown = selected - known
        if (unknown.isNotEmpty()) errors += "workspaceSurfaces: unknown alias(es) ${unknown.sorted()}"
        val kept = if (selected.isEmpty()) targets else targets.filter { it.alias in selected }
        val ordered =
            kept.sortedWith(
                compareBy({ !it.authority }, { it.layer }, { it.alias }),
            )
        return Plan(ordered, errors)
    }

    fun outputFile(
        outputDirectory: File,
        alias: String,
    ): File = File(outputDirectory, "$alias.surface.txt")

    fun indexFile(outputDirectory: File): File = File(outputDirectory, "index.txt")

    fun sha256(text: String): String =
        MessageDigest
            .getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }

    fun artifactOf(surfaceText: String): String =
        surfaceText.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("artifact:") }
            ?.removePrefix("artifact:")
            ?.trim()
            ?: ""

    fun renderIndex(
        entries: List<Collected>,
        planned: Boolean = false,
    ): String =
        buildString {
            appendLine("# GBL-021 D21.3 — generated consumer surfaces (no version, no publication)")
            appendLine("# alias\tbuild\tsurface\tsha256\tstatus")
            entries.sortedBy { it.alias }.forEach { entry ->
                val status = if (planned) "planned" else "generated"
                appendLine(
                    "${entry.alias}\t${entry.buildPath}\t${entry.surfaceFile}\t${entry.sha256}\t$status",
                )
            }
        }
}

/**
 * GBL-021 D21.3 — collects the `printSurface` output of every source build into
 * `build/workspace/surfaces/<alias>.surface.txt` plus a deterministic index.
 *
 * The authority target is read from the current build's own `printSurface`
 * output (no self-recursive wrapper invocation); every other build runs its
 * wrapper `printSurface`. On demand only: never in `check`, no version written,
 * no publication. `-Pworkspace.surfaces.dryRun=true` writes the plan index only.
 */
@DisableCachingByDefault(because = "Runs printSurface in every source build and collects the generated surfaces; always evaluated.")
abstract class GenerateWorkspaceSurfacesTask : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val manifest: RegularFileProperty

    @get:Internal
    abstract val workspaceRoot: DirectoryProperty

    @get:Internal
    abstract val outputDirectory: DirectoryProperty

    /** Optional subset `-Pworkspace.surfaces.aliases=...`. */
    @get:Input
    abstract val selected: ListProperty<String>

    @get:Input
    abstract val dryRun: Property<Boolean>

    /** The current build's `printSurface` output (authority target). */
    @get:Internal
    abstract val authoritySurface: RegularFileProperty

    @get:Input
    abstract val authorityAlias: Property<String>

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun collect() {
        val manifestFile = manifest.get().asFile
        if (!manifestFile.isFile) {
            throw GradleException("workspaceSurfaces — the provenance manifest is missing: ${manifestFile.path}")
        }
        val parsedManifest = SourceManifest.parse(manifestFile.readText())
        val plan = WorkspaceSurfaces.plan(parsedManifest, selected.get().toSet())
        if (plan.errors.isNotEmpty()) {
            throw GradleException(
                "workspaceSurfaces is invalid (${plan.errors.size} finding(s)):\n" +
                    plan.errors.joinToString("\n") { "  - $it" },
            )
        }
        val outputDir = outputDirectory.get().asFile
        outputDir.mkdirs()

        if (dryRun.get()) {
            val entries =
                plan.targets.map { target ->
                    WorkspaceSurfaces.Collected(target.alias, target.path, "", "-")
                }
            WorkspaceSurfaces.indexFile(outputDir).writeText(
                WorkspaceSurfaces.renderIndex(entries, planned = true),
            )
            plan.targets.forEach { target ->
                logger.lifecycle("workspaceSurfaces (dry-run): ${target.alias} -> ${target.path}")
            }
            logger.lifecycle(
                "WORKSPACE SURFACES PLAN OK: ${plan.targets.size} target(s) -> ${outputDir.path} (dry-run, no invocation)",
            )
            return
        }

        val root = workspaceRoot.get().asFile
        val entries = mutableListOf<WorkspaceSurfaces.Collected>()
        plan.targets.forEach { target ->
            val text =
                if (target.authority && target.alias == authorityAlias.get()) {
                    val authorityFile = authoritySurface.orNull?.asFile
                    if (authorityFile == null || !authorityFile.isFile) {
                        throw GradleException(
                            "workspaceSurfaces — authority surface is missing at " +
                                "${authorityFile?.path ?: "build/surface.txt"} (run printSurface first)",
                        )
                    }
                    authorityFile.readText()
                } else {
                    val directory = File(root, target.path)
                    if (!directory.isDirectory) {
                        throw GradleException(
                            "workspaceSurfaces — build '${target.alias}' has no checkout at ${directory.path}",
                        )
                    }
                    val wrapper =
                        listOf("gradlew", "gradlew.bat")
                            .map { File(directory, it) }
                            .firstOrNull { it.isFile }
                            ?: throw GradleException(
                                "workspaceSurfaces — build '${target.alias}' has no Gradle wrapper " +
                                    "(gradlew/gradlew.bat) at ${directory.path}",
                            )
                    val command =
                        (if (wrapper.name.endsWith(".bat")) {
                            listOf(wrapper.absolutePath)
                        } else {
                            listOf("bash", wrapper.absolutePath)
                        }) +
                            listOf("printSurface", "--no-daemon", "--console=plain")
                    logger.lifecycle("workspaceSurfaces: ${target.alias} -> printSurface in ${directory.path}")
                    val (exit, output) = run(command, directory)
                    if (exit != 0) {
                        val detail = output.trim().lineSequence().toList().takeLast(20).joinToString("\n")
                        throw GradleException(
                            "workspaceSurfaces — '${target.alias}' printSurface failed (exit $exit)" +
                                if (detail.isNotEmpty()) ":\n$detail" else "",
                        )
                    }
                    val surface = File(directory, "build/surface.txt")
                    if (!surface.isFile) {
                        throw GradleException(
                            "workspaceSurfaces — '${target.alias}' did not produce ${surface.path}",
                        )
                    }
                    surface.readText()
                }
            val outputFile = WorkspaceSurfaces.outputFile(outputDir, target.alias)
            outputFile.writeText(text)
            entries +=
                WorkspaceSurfaces.Collected(
                    alias = target.alias,
                    buildPath = target.path,
                    surfaceFile = outputFile.name,
                    sha256 = WorkspaceSurfaces.sha256(text),
                )
            logger.lifecycle(
                "workspaceSurfaces: ${target.alias} -> ${outputFile.path} " +
                    "(${WorkspaceSurfaces.artifactOf(text).ifBlank { "no artifact line" }})",
            )
        }
        WorkspaceSurfaces.indexFile(outputDir).writeText(WorkspaceSurfaces.renderIndex(entries))
        logger.lifecycle(
            "WORKSPACE SURFACES OK: ${entries.size} surface(s) -> ${outputDir.path} (no version, no publication)",
        )
    }

    private fun run(
        command: List<String>,
        directory: File,
    ): Pair<Int, String> {
        val builder = ProcessBuilder(command)
        builder.directory(directory)
        builder.redirectErrorStream(true)
        val process =
            try {
                builder.start()
            } catch (exception: Exception) {
                throw GradleException(
                    "workspaceSurfaces — cannot execute '${command.joinToString(" ")}' in ${directory.path}: " +
                        "${exception.message}",
                    exception,
                )
            }
        val output = process.inputStream.bufferedReader().use { it.readText() }
        val exit = process.waitFor()
        return exit to output
    }
}
