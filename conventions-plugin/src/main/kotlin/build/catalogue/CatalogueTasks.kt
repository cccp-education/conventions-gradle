package build.catalogue

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/** GBL-014-3 — writes the Central projection of the JitPack version catalogue. */
@CacheableTask
abstract class GenerateCentralCatalogueTask : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val jitpackCatalogue: RegularFileProperty

    @get:OutputFile
    abstract val centralCatalogue: RegularFileProperty

    @TaskAction
    fun generate() {
        val source = jitpackCatalogue.get().asFile
        val target = centralCatalogue.get().asFile
        target.parentFile?.mkdirs()
        target.writeText(CatalogueProjection.project(source.readText()))
        logger.lifecycle("CATALOGUE GENERATED: ${target.name}")
    }
}

/**
 * GBL-014-3 — checks catalogue drift and forbids coordinate mixing between the
 * JitPack and Central channels.
 *
 * The catalogues are `@Internal`: the task always runs and reports a missing
 * file with an actionable message (an `@InputFile` would fail before the action
 * with a less specific error).
 */
@DisableCachingByDefault(because = "Always runs: the catalogues are @Internal and a missing file must be reported by the action.")
abstract class VerifyCatalogueChannelsTask : DefaultTask() {

    @get:Internal
    abstract val jitpackCatalogue: RegularFileProperty

    @get:Internal
    abstract val centralCatalogue: RegularFileProperty

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun verify() {
        val jitpack = jitpackCatalogue.get().asFile
        val central = centralCatalogue.get().asFile
        if (!central.isFile) {
            throw GradleException("Missing $central — run ./gradlew generateCentralCatalogue")
        }
        val findings = CatalogueProjection.findings(jitpack.readText(), central.readText())
        if (findings.isNotEmpty()) {
            findings.forEach { logger.lifecycle("  - $it") }
            throw GradleException("${findings.size} catalogue channel finding(s)")
        }
        logger.lifecycle("CATALOGUE OK: JitPack and Central projections are consistent and unmixed")
    }
}

/** GBL-014-3b — the generated BOM POM must only contain the selected channel's coordinates. */
@DisableCachingByDefault(because = "Always runs: the POM is a side product of publishing and the channel is a build property.")
abstract class VerifyBomChannelTask : DefaultTask() {

    @get:Internal
    abstract val pom: RegularFileProperty

    @get:Input
    abstract val channel: Property<String>

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun verify() {
        val selected = channel.get()
        val forbidden = if (selected == "central") "com.github.cccp-education" else "education.cccp"
        val text = pom.get().asFile.readText()
        val start = text.indexOf("<dependencyManagement>")
        val end = text.indexOf("</dependencyManagement>")
        val dependencies =
            if (start >= 0 && end > start) {
                text.substring(start + "<dependencyManagement>".length, end)
            } else {
                ""
            }
        if (dependencies.contains(forbidden)) {
            throw GradleException(
                "BOM channel=$selected contains a forbidden '$forbidden' coordinate in <dependencyManagement>",
            )
        }
        logger.lifecycle("BOM OK: channel=$selected, no '$forbidden' coordinate")
    }
}
