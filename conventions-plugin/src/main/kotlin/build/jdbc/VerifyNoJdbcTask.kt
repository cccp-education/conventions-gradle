package build.jdbc

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * GBL-034 US-1 — fails when governed source still reaches PostgreSQL through
 * JDBC instead of R2DBC.
 *
 * Opt-in: the [JdbcConventionsPlugin] only wires it to `check` when
 * `jdbcConventions { enabled = true }` (or `-PverifyNoJdbc.enabled=true`). With
 * the opt-in absent the task is registered but skipped, so applying the
 * convention to a consumer that has not migrated yet is harmless.
 *
 * The scan is static (see [JdbcBoundaryAudit]); it never opens a connection.
 */
@DisableCachingByDefault(because = "Static source scan; cheap and source-sensitive.")
abstract class VerifyNoJdbcTask : DefaultTask() {

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:Input
    abstract val exclusions: ListProperty<String>

    /** Root used to render a file as a project-relative path in findings. */
    @get:Internal
    abstract val rootDirectory: DirectoryProperty

    @TaskAction
    fun verify() {
        val root = rootDirectory.get().asFile
        val exclusionsValue = exclusions.get()
        val findings =
            sources.files
                .filter { it.isFile }
                .sortedBy { it.path }
                .flatMap { file ->
                    val relative = file.relativeToOrNull(root)?.invariantSeparatorsPath ?: file.path
                    JdbcBoundaryAudit.audit(relative, file.readText(), exclusionsValue)
                }
        if (findings.isEmpty()) return

        val detail = findings.joinToString("\n") { "  " + it.render() }
        throw GradleException(
            "JDBC usage found (GBL-034: PostgreSQL access is R2DBC-only):\n" +
                "$detail\n" +
                "Replace java.sql / javax.sql / DriverManager / jdbc:postgresql / org.postgresql with " +
                "R2DBC: ConnectionFactory + r2dbc-pool, URL r2dbc:postgresql://…, SQL centralized in a " +
                "StoreStatements and a vector(384) codec.\n" +
                "If a path is legitimately outside the boundary, add it to jdbcConventions.exclusions.",
        )
    }
}
