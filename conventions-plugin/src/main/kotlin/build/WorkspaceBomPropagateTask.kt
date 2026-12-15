package build

import org.gradle.api.GradleException
import org.gradle.api.Project
import java.io.File

/**
 * EPIC BOM-PROPAGATION — registers `bumpWorkspaceBomConsumers`, the **actuator**
 * of the propagation loop. It rewrites the single catalogue pin
 * (`workspaceCatalogVersion`) across the migrated sibling consumers.
 *
 * Because this lives in the independent `conventions-plugin` (not in a repo's
 * `buildSrc`), the logic is versioned, published, unit-tested and reusable. The
 * invocation is parameterised, never coupled to one repository:
 *
 * ```
 * ./gradlew bumpWorkspaceBomConsumers \
 *   -PbumpConsumers.version=0.0.227 \
 *   -PbumpConsumers.root=/path/to/foundry/public \
 *   -PbumpConsumers.apply=true
 * ```
 *
 * Safety contract:
 * - **Opt-in**: the task only runs when `-PbumpConsumers.version` is given.
 * - **Dry-run by default**: nothing is written without `-PbumpConsumers.apply=true`.
 * - **Never runs git**: committing stays an explicit, reviewable step.
 * - **Only migrated consumers**: a build still using a literal
 *   `workspace-catalog:X` pin is reported, never silently rewritten.
 */
internal object WorkspaceBomPropagateTask {

    const val TASK_NAME = "bumpWorkspaceBomConsumers"

    private const val VERSION_PROPERTY = "bumpConsumers.version"
    private const val ROOT_PROPERTY = "bumpConsumers.root"
    private const val APPLY_PROPERTY = "bumpConsumers.apply"

    private val SKIPPED_DIRECTORIES = setOf("build", ".gradle", ".git", "node_modules", "out")

    fun register(project: Project) {
        if (project.tasks.names.contains(TASK_NAME)) return

        // Configuration-time snapshots (serializable values only): the task
        // action walks the filesystem and never captures the Project.
        val targetVersion = project.findProperty(VERSION_PROPERTY)?.toString()
        val rootPath = project.findProperty(ROOT_PROPERTY)?.toString()
        val applyChanges = project.findProperty(APPLY_PROPERTY)?.toString()?.toBoolean() == true

        project.tasks.register(TASK_NAME) { task ->
            task.group = "catalogue"
            task.description =
                "Rewrites the workspaceCatalogVersion pin across migrated consumers " +
                    "(opt-in: -P$VERSION_PROPERTY=<v>; dry-run unless -P$APPLY_PROPERTY=true)."
            task.outputs.upToDateWhen { false }
            task.onlyIf { targetVersion != null }

            task.doLast { executedTask ->
                val version = targetVersion ?: return@doLast
                val rootText = rootPath
                if (rootText.isNullOrBlank()) {
                    throw GradleException(
                        "bumpWorkspaceBomConsumers needs -P$ROOT_PROPERTY=<dir> " +
                            "(the directory that contains the consumer repositories).",
                    )
                }
                val root = File(rootText)
                if (!root.isDirectory) {
                    throw GradleException("bumpWorkspaceBomConsumers: $ROOT_PROPERTY is not a directory: $root")
                }

                val propertyFiles =
                    root.walkTopDown()
                        .onEnter { it.name !in SKIPPED_DIRECTORIES }
                        .filter { it.isFile && it.name == "gradle.properties" }
                        .toList()

                var scanned = 0
                var changed = 0
                var already = 0
                val notMigrated = mutableListOf<File>()

                for (file in propertyFiles) {
                    val rewrite = WorkspaceBomPropagation.rewrite(file.readText(), version)
                    if (!rewrite.hadPin) {
                        if (rewrite.looksUnmigrated()) notMigrated.add(file)
                        continue
                    }
                    scanned++
                    if (rewrite.changed) {
                        changed++
                        val prefix = if (applyChanges) "BUMP " else "WOULD BUMP "
                        executedTask.logger.lifecycle("$prefix${root.toPath().relativize(file.toPath())} -> $version")
                        if (applyChanges) file.writeText(rewrite.content)
                    } else {
                        already++
                    }
                }

                notMigrated.forEach { file ->
                    executedTask.logger.lifecycle(
                        "SKIP (not migrated, literal pin) ${root.toPath().relativize(file.toPath())} " +
                            "— apply EPIC BOM-PROPAGATION US-1 first",
                    )
                }

                val mode = if (applyChanges) "" else " (dry-run; pass -P$APPLY_PROPERTY=true to write)"
                executedTask.logger.lifecycle(
                    "BOM-PROPAGATION: $scanned migrated pin(s), $changed" +
                        (if (applyChanges) " bumped, " else " to bump, ") +
                        "$already already at $version, ${notMigrated.size} not migrated$mode",
                )
            }
        }
    }
}
