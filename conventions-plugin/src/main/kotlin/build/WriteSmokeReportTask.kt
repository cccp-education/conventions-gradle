package build

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * GBL-019 US-1 — turns the checks recorded by a `@Tag("smoke")` test into
 * `build/smoke/report.json` and fails the build on a `FAIL` verdict.
 *
 * The report is written **before** the task throws, so a red smoke leaves its
 * evidence on disk (the S-031 lesson: a silent smoke is a useless smoke). The
 * task never reports UP-TO-DATE and is never cached: a previous `FAIL` must not
 * be skipped.
 */
@DisableCachingByDefault(because = "The smoke verdict must be re-evaluated on every run.")
abstract class WriteSmokeReportTask : DefaultTask() {

    /** Checks recorded by the smoke test; tolerant of absence so the failure is actionable (S-221). */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val checks: ConfigurableFileCollection

    @get:Input
    abstract val artifact: Property<String>

    @get:Input
    abstract val versions: MapProperty<String, String>

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun write() {
        val target = reportFile.get().asFile
        val checksFile = checks.files.firstOrNull { it.isFile }
            ?: failReport(
                target,
                "smoke checks file missing (expected ${checks.files.joinToString { it.path }}); " +
                    "a @Tag(\"$DEFAULT_TAG\") test must write it before the report is written",
                listOf(SmokeCheck(CHECKS_FILE_CHECK, passed = false, detail = "missing")),
            )

        val parsed = SmokeChecksFile.parse(checksFile.readText())
        if (parsed.errors.isNotEmpty()) {
            failReport(
                target,
                "malformed smoke checks file ${checksFile.path}:\n" +
                    parsed.errors.joinToString("\n") { "  $it" },
                listOf(SmokeCheck(CHECKS_FILE_CHECK, passed = false, detail = "malformed")),
            )
        }
        if (parsed.checks.isEmpty()) {
            failReport(
                target,
                "no check recorded in ${checksFile.path}; " +
                    "a smoke must assert at least one usage property (pages, duration, audio track, EPUB validity…)",
                listOf(SmokeCheck(CHECKS_FILE_CHECK, passed = false, detail = "no check recorded")),
            )
        }

        val report = SmokeReport(
            artifact = parsed.artifact ?: artifact.get(),
            checks = parsed.checks,
            durationMs = parsed.durationMs,
            versions = versions.get(),
        )
        writeReport(target, report)

        if (report.verdict == SmokeReport.Verdict.FAIL) {
            throw GradleException(
                "deliverable smoke FAILED (${report.artifact}):\n" +
                    report.failed.joinToString("\n") { "  - ${it.id}: ${it.detail}" } +
                    "\nreport: ${target.path}",
            )
        }
    }

    private fun failReport(
        target: java.io.File,
        message: String,
        checks: List<SmokeCheck>,
    ): Nothing {
        writeReport(target, SmokeReport(artifact.get(), checks, 0L, versions.get()))
        throw GradleException("$message\nreport: ${target.path}")
    }

    private fun writeReport(
        target: java.io.File,
        report: SmokeReport,
    ) {
        target.parentFile?.mkdirs()
        target.writeText(report.toJson())
    }

    private companion object {
        const val CHECKS_FILE_CHECK = "checks-file"
        const val DEFAULT_TAG = "smoke"
    }
}
