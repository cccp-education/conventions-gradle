package build.workspace

import build.sources.SourceLock
import java.io.File
import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * GBL-020 D20.5 — the loop is measured, not declared: one sample per
 * `workspaceVerify` run (duration), plus the size of the affected closure and the
 * pinned sources. Written next to the umbrella, never versioned.
 */
object WorkspaceLoopReport {

    data class Sample(
        val verifyMillis: Long?,
        val includes: Int,
        val closure: Int,
        val locked: Int,
    )

    fun sample(startMillis: Long?, endMillis: Long?, affectedJson: String?, lockText: String?): Sample {
        val duration =
            if (startMillis != null && endMillis != null && endMillis >= startMillis) {
                endMillis - startMillis
            } else {
                null
            }
        val includes = affectedJson?.let { WorkspaceAffected.parseStringArray(it, "closure").size } ?: 0
        val locked = lockText?.let { SourceLock.parse(it).refs.size } ?: 0
        return Sample(duration, includes, includes, locked)
    }

    fun render(sample: Sample, at: String): String =
        buildString {
            appendLine("{")
            appendLine("  \"version\": 1,")
            appendLine("  \"at\": \"$at\",")
            appendLine("  \"verifyMillis\": ${sample.verifyMillis ?: "null"},")
            appendLine("  \"includes\": ${sample.includes},")
            appendLine("  \"locked\": ${sample.locked}")
            appendLine("}")
        }
}

@DisableCachingByDefault(because = "Reads the just-finished verify run; a sample is not a cacheable artefact.")
abstract class WriteWorkspaceLoopReportTask : DefaultTask() {

    @get:Optional
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val affected: RegularFileProperty

    @get:Optional
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val lock: RegularFileProperty

    @get:Internal
    abstract val startFile: RegularFileProperty

    @get:Internal
    abstract val endFile: RegularFileProperty

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun write() {
        fun millis(file: File): Long? = if (file.isFile) file.readText().trim().toLongOrNull() else null
        val sample =
            WorkspaceLoopReport.sample(
                millis(startFile.get().asFile),
                millis(endFile.get().asFile),
                affected.orNull?.asFile?.let { if (it.isFile) it.readText() else null },
                lock.orNull?.asFile?.let { if (it.isFile) it.readText() else null },
            )
        val target = report.get().asFile
        target.parentFile?.mkdirs()
        target.writeText(WorkspaceLoopReport.render(sample, java.time.Instant.now().toString()))
        logger.lifecycle(
            "LOOP REPORT OK: verify=${sample.verifyMillis ?: "n/a"} ms, closure=${sample.includes}, locked=${sample.locked}",
        )
    }
}
