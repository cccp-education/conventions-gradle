package build.hygiene.evals

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.io.File

/**
 * CNV-HYG-6 — deterministic offline stage of the reusable `evals` motif.
 *
 * Reads the rubric fixtures (`.evals/rubrics/<id>.rubric`) and scored scenario
 * fixtures (`.evals/scenarios/<id>.scenario`), validates them through the pure
 * [EvalsValidator] and fails on any error. Warnings (for example a rubric
 * without a scenario) are logged and never fail the build. With no fixture
 * files the task succeeds (mirror of `verifyActionsPinned`: the convention is
 * opt-in by application, a component without fixtures has nothing to validate).
 *
 * The task is registered and wired to `check` by [build.hygiene.HygieneConventionsPlugin]
 * unless disabled. It never calls an LLM or the network.
 */
@DisableCachingByDefault(because = "Static validation of eval fixtures; cheap and source-sensitive.")
abstract class VerifyEvalsTask : DefaultTask() {

    /** Rubric fixture files (`.eval`-style rubrics). */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val rubricFiles: ConfigurableFileCollection

    /** Scored scenario fixture files (golden expectations). */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val scenarioFiles: ConfigurableFileCollection

    /** Root used to render fixture paths relative to the project. */
    @get:Internal
    abstract val rootDirectory: DirectoryProperty

    /** When true every rubric must declare a `refuse-over-engineering` criterion. */
    @get:Input
    abstract val requireOverEngineeringCriterion: Property<Boolean>

    @TaskAction
    fun verify() {
        val root = rootDirectory.get().asFile
        fun toFixtures(files: Set<File>): List<EvalFixtureFile> =
            files
                .filter { it.isFile }
                .sortedBy { it.path }
                .map { file ->
                    val relative = file.relativeToOrNull(root)?.invariantSeparatorsPath ?: file.path
                    EvalFixtureFile(path = relative, content = file.readText())
                }

        val rubrics = toFixtures(rubricFiles.files)
        val scenarios = toFixtures(scenarioFiles.files)
        val result =
            EvalsValidator.validate(
                rubrics = rubrics,
                scenarios = scenarios,
                requireOverEngineeringCriterion = requireOverEngineeringCriterion.get(),
            )

        result.findings.forEach { finding -> logger.lifecycle(finding.render()) }

        if (result.hasErrors) {
            val detail = result.errors.joinToString("\n") { "  " + it.render() }
            throw GradleException(
                "Eval fixtures are not compliant (CNV-HYG-6, ${result.errors.size} error(s)):\n" +
                    "$detail\n" +
                    "Fixtures live in .evals/rubrics/*.rubric and .evals/scenarios/*.scenario. " +
                    "Templates: build/hygiene/evals/RUBRIC.template.rubric and " +
                    "build/hygiene/evals/SCENARIO.template.scenario.",
            )
        }

        logger.lifecycle(
            "EVALS OK: ${result.rubricFiles} rubric(s), ${result.scenarioFiles} scenario(s), " +
                "${result.warnings.size} warning(s)",
        )
    }
}
