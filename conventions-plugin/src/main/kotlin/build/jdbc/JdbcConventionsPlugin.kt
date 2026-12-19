package build.jdbc

import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * GBL-034 US-1 — the **JDBC boundary** convention.
 *
 * Registers `verifyNoJdbc` (group `verification`) which fails when scanned
 * Kotlin/Java sources use `java.sql`, `javax.sql`, `DriverManager`,
 * `jdbc:postgresql` or the `org.postgresql` driver. PostgreSQL access is
 * R2DBC-only (pilot decision 2026-12-19).
 *
 * **Opt-in on purpose** (S-088): the workspace is not migrated yet
 * (`codebase.rag.VectorStore`, `jhipster` still use JDBC). Wiring the guard to
 * `check` by default would turn every consumer red before US-3/US-5. When the
 * opt-in is absent the task exists but is skipped and is not part of `check`.
 */
open class JdbcConventionsPlugin : Plugin<Project> {

    override fun apply(project: Project) {
        // `check` is the wiring point; `base` provides it (idempotent).
        project.pluginManager.apply("base")

        val extension = project.extensions.create("jdbcConventions", JdbcConventionsExtension::class.java)

        project.afterEvaluate { configure(project, extension) }
    }

    private fun configure(
        project: Project,
        extension: JdbcConventionsExtension,
    ) {
        val enabled =
            project.providers
                .gradleProperty(ENABLED_PROPERTY)
                .map { value -> value.toBoolean() }
                .getOrElse(extension.enabled)
        val sourceDirectories = extension.sourceDirectories
        val includes = extension.includes
        val exclusions = extension.exclusions

        val verify =
            project.tasks.register(VERIFY_TASK, VerifyNoJdbcTask::class.java) { task ->
                task.group = VERIFICATION_GROUP
                task.description =
                    "GBL-034 — fails on JDBC (java.sql, DriverManager, jdbc:postgresql): PostgreSQL access is R2DBC-only"
                sourceDirectories.forEach { directory ->
                    task.sources.from(
                        project.fileTree(project.file(directory)) { tree ->
                            tree.include(*includes.toTypedArray())
                        },
                    )
                }
                task.exclusions.set(exclusions)
                task.rootDirectory.set(project.layout.projectDirectory)
                // Opt-in absent: the task is a no-op even when invoked directly.
                task.onlyIf { enabled }
            }

        if (enabled) {
            project.tasks.matching { it.name == "check" }.configureEach { checkTask ->
                checkTask.dependsOn(verify)
            }
        }
    }

    private companion object {
        const val VERIFY_TASK = "verifyNoJdbc"
        const val ENABLED_PROPERTY = "verifyNoJdbc.enabled"
        const val VERIFICATION_GROUP = "verification"
    }
}
