package build

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * MEM-WARN-ZERO US-7 — fails the build when a sibling build script uses an API
 * that Gradle 9.6 deprecates and Gradle 10 removes.
 *
 * Deterministic and cheap: the audit is static (see [DeprecatedBuildScriptAudit]),
 * never a `--warning-mode=all` log parse. Zero `@Suppress` / `-nowarn`: a finding
 * must be migrated, or the idiom justified on the rule itself.
 */
@DisableCachingByDefault(because = "Static build-script audit; cheap and version-sensitive.")
abstract class VerifyNoDeprecatedBuildScriptsTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val scripts: ConfigurableFileCollection

    @TaskAction
    fun verify() {
        val findings =
            scripts.files
                .sortedBy { it.path }
                .flatMap { file -> DeprecatedBuildScriptAudit.audit(file.name, file.readText()) }
        if (findings.isEmpty()) return

        val detail = findings.joinToString("\n") { "  " + it.render() }
        val advice =
            findings
                .map { it.rule }
                .distinct()
                .joinToString("\n") { rule -> "  - $rule → ${DeprecatedBuildScriptAudit.adviceFor(rule)}" }
        throw GradleException(
            "Deprecated build-script APIs found (Gradle 9.6 → 10 will break them):\n" +
                "$detail\n" +
                "Migrate the following families:\n$advice\n" +
                "No @Suppress / -nowarn / baseline: migrate the API, or fix the rule.",
        )
    }
}
