package build.pin

import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension

/**
 * EPIC transverse pins BOM (S-110) — registers `verifyWorkspaceBomPin`
 * idempotently on every convention that adopts it.
 *
 * The guard is **opt-in**: `-PverifyWorkspaceBomPin.enabled=true` both runs the
 * task and wires it to `check`. Without the property the task exists but is
 * skipped, so the rollout of the pins refactor cannot turn a consumer red
 * before it is migrated (same transition as `verifyNoJdbc`). No new DSL
 * extension is introduced: the one boolean property is enough for a guard that
 * needs no per-project tuning.
 *
 * Source of truth for the expected version: the `ws` version catalogue when
 * present (`ws.versions.workspace.bom`), otherwise the project's own
 * `gradle/libs.versions.toml` `[versions].workspace-bom`. Never a sibling
 * repository (`D5-RACE`).
 */
object WorkspaceBomPinVerification {

    const val TASK_NAME = "verifyWorkspaceBomPin"

    const val ENABLED_PROPERTY = "verifyWorkspaceBomPin.enabled"

    private val VERSION_ALIASES = listOf("workspace-bom", "workspace.bom", "workspace_bom")

    fun register(project: Project) {
        if (project.tasks.names.contains(TASK_NAME)) return

        val enabled =
            project.providers
                .gradleProperty(ENABLED_PROPERTY)
                .map { value -> value.toBoolean() }
                .getOrElse(false)
        val expectedVersion = resolveExpectedVersion(project)
        val projectDirectory = project.layout.projectDirectory

        val verify =
            project.tasks.register(TASK_NAME, VerifyWorkspaceBomPinTask::class.java) { task ->
                task.group = "verification"
                task.description =
                    "EPIC pins BOM — no hardcoded workspace-bom coordinate literal and lockfiles aligned " +
                        "with the catalogue version (opt-in: -P$ENABLED_PROPERTY=true)"
                task.projectDirectory.set(projectDirectory)
                task.expectedVersion.set(expectedVersion ?: "")
                task.onlyIf { enabled }
            }

        if (enabled) {
            project.tasks.matching { it.name == "check" }.configureEach { checkTask ->
                checkTask.dependsOn(verify)
            }
        }
    }

    private fun resolveExpectedVersion(project: Project): String? {
        val catalogs = project.extensions.findByType(VersionCatalogsExtension::class.java)
        val ws = catalogs?.find("ws")?.orElse(null)
        if (ws != null) {
            for (alias in VERSION_ALIASES) {
                val value = ws.findVersion(alias).orElse(null)?.requiredVersion
                if (!value.isNullOrBlank()) return value.trim()
            }
        }
        val toml = project.layout.projectDirectory.file("gradle/libs.versions.toml").asFile
        return if (toml.isFile) WorkspaceBomPinAudit.expectedVersionFromToml(toml.readText()) else null
    }
}
