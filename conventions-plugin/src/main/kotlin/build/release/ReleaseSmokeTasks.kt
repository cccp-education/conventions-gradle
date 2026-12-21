package build.release

import build.workspace.PropagationProbe
import java.io.File
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * GBL-031 — writes the throw-away consumer (Central only) that resolves the
 * locked coordinates; regenerated on every run, never versioned.
 */
@DisableCachingByDefault(because = "Regenerates the throw-away consumer scripts; always evaluated.")
abstract class PrepareReleaseSmokeTask : DefaultTask() {

    @get:Input
    abstract val coordinates: ListProperty<String>

    @get:Optional
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val lock: RegularFileProperty

    @get:Internal
    abstract val fixtureDirectory: DirectoryProperty

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun prepare() {
        val coordinates = resolveCoordinates()
        val fixture = fixtureDirectory.get().asFile
        fixture.mkdirs()
        File(fixture, "settings.gradle.kts").writeText(ReleaseSmoke.settingsScript())
        File(fixture, "build.gradle.kts").writeText(ReleaseSmoke.buildScript(coordinates.map { it.coordinate }))
        File(fixture, "gradle.properties").writeText("org.gradle.configuration-cache=false\n")
        File(fixture, "served.txt").delete()
        logger.lifecycle("RELEASE SMOKE PREPARED: ${coordinates.size} coordinate(s) -> ${fixture.path}")
    }

    internal fun resolveCoordinates(): List<PropagationProbe.Artifact> {
        val explicit = PropagationProbe.parseCoordinates(coordinates.get().joinToString(","))
        val lockFile = lock.orNull?.asFile
        return when {
            explicit.isNotEmpty() -> explicit
            lockFile != null && lockFile.isFile -> PropagationProbe.parseLock(lockFile.readText())
            else -> throw GradleException("release smoke — no -Pworkspace.smoke.coordinates and no train lock")
        }.also { if (it.isEmpty()) throw GradleException("release smoke — the lock lists no coordinate") }
    }
}

/**
 * GBL-031 — reads the resolved report and compares it to the lock. Missing or
 * drifted resolutions are a red train.
 */
@DisableCachingByDefault(because = "Reads the resolution report of the throw-away consumer; cheap.")
abstract class VerifyReleaseSmokeTask : DefaultTask() {

    @get:Input
    abstract val coordinates: ListProperty<String>

    @get:Optional
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val lock: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val report: RegularFileProperty

    @TaskAction
    fun verify() {
        val explicit = PropagationProbe.parseCoordinates(coordinates.get().joinToString(","))
        val lockFile = lock.orNull?.asFile
        val coordinates =
            when {
                explicit.isNotEmpty() -> explicit
                lockFile != null && lockFile.isFile -> PropagationProbe.parseLock(lockFile.readText())
                else -> throw GradleException("verifyReleaseSmoke — no -Pworkspace.smoke.coordinates and no train lock")
            }
        val reportFile = report.get().asFile
        if (!reportFile.isFile) {
            throw GradleException("verifyReleaseSmoke — no resolution report at ${reportFile.path}; did releaseSmoke run?")
        }
        val expectations =
            coordinates.map { ReleaseSmoke.Expectation(it.alias, it.coordinate) }
        val findings = ReleaseSmoke.verdict(expectations, ReleaseSmoke.parseReport(reportFile.readText()))
        if (findings.isNotEmpty()) {
            throw GradleException(
                "GBL-031 — the served artefacts are not usable as locked (${findings.size} finding(s)):\n" +
                    findings.joinToString("\n") { "  - $it" },
            )
        }
        logger.lifecycle(
            "RELEASE SMOKE OK: ${expectations.size} coordinate(s) resolve from Maven Central at the locked version",
        )
    }
}
