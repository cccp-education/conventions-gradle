package build.workspace

import build.sources.SourceManifest
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** GBL-021 D21.2 (local-first) — local train guard, state, probe, plan and report. */
class WorkspaceTrainLocalTest {

    @TempDir
    lateinit var root: File

    private fun manifest(vararg entries: String) =
        SourceManifest.parse("version: 1\nartifacts:\n" + entries.joinToString(""))

    private fun source(
        alias: String,
        layer: String,
    ) = buildString {
        appendLine("  $alias:")
        appendLine("    group: education.cccp")
        appendLine("    name: $alias")
        appendLine("    layer: $layer")
        appendLine("    repo: https://github.com/cccp-education/$alias-gradle")
        appendLine("    subdir: $alias")
        appendLine("    mode: auto")
    }

    @Test
    fun `only the local target is accepted, remote targets are refused explicitly`() {
        assertNull(LocalTrainGuard.targetViolation("local"))
        assertNull(LocalTrainGuard.targetViolation(""))

        listOf("central", "portal", "jitpack", "remote").forEach { target ->
            val finding = LocalTrainGuard.targetViolation(target)
            assertNotNull(finding, target)
            assertTrue(finding!!.contains("local-only"), finding)
            assertTrue(finding.contains("refused"), finding)
        }
    }

    @Test
    fun `remote publication tasks and channel selection are refused`() {
        assertNull(LocalTrainGuard.remoteTaskViolation("publishToMavenLocal"))
        listOf("publishPlugins", "publishAggregationToCentralPortal", "publish").forEach { task ->
            assertNotNull(LocalTrainGuard.remoteTaskViolation(task), task)
        }

        assertNull(
            LocalTrainGuard.commandViolation(listOf("bash", "gradlew", "publishToMavenLocal", "--no-daemon")),
        )
        assertNotNull(
            LocalTrainGuard.commandViolation(listOf("bash", "gradlew", "publishPlugins")),
        )
        assertNotNull(
            LocalTrainGuard.commandViolation(listOf("bash", "gradlew", "publishToMavenLocal", "-Pchannel=jitpack")),
        )
        val command = LocalTrainGuard.localPublishCommand("/tmp/x/gradlew")
        assertEquals("publishToMavenLocal", command[2])
        assertFalse(command.any { it.contains("-Pchannel") }, command.toString())
    }

    @Test
    fun `decision skips an artefact already present locally unless forced`() {
        val present = TrainState.decision(null, "a", "g:a:1.0.0", presentLocally = true, force = false)
        assertTrue(present is TrainState.Decision.Skip, present.toString())

        val absent = TrainState.decision(null, "a", "g:a:1.0.0", presentLocally = false, force = false)
        assertTrue(absent is TrainState.Decision.Publish, absent.toString())

        val forced = TrainState.decision(null, "a", "g:a:1.0.0", presentLocally = true, force = true)
        assertTrue(forced is TrainState.Decision.Publish, forced.toString())
    }

    @Test
    fun `decision retries a failure and re-runs a stale published entry`() {
        val failed =
            TrainState.State(
                entries =
                    mapOf(
                        "a" to
                            TrainState.Entry(
                                "a",
                                "g:a:1.0.0",
                                TrainState.Status.FAILED,
                                "exit 1",
                            ),
                    ),
            )
        assertTrue(
            TrainState.decision(failed, "a", "g:a:1.0.0", presentLocally = false, force = false) is
                TrainState.Decision.Publish,
        )

        val stalePublished =
            TrainState.State(
                entries =
                    mapOf(
                        "a" to
                            TrainState.Entry(
                                "a",
                                "g:a:1.0.0",
                                TrainState.Status.PUBLISHED,
                            ),
                    ),
            )
        assertTrue(
            TrainState.decision(stalePublished, "a", "g:a:1.0.0", presentLocally = false, force = false) is
                TrainState.Decision.Publish,
        )
    }

    @Test
    fun `state renders and parses back with its entries`() {
        val state =
            TrainState.State(
                train = "local",
                target = "local",
                entries =
                    linkedMapOf(
                        "a" to
                            TrainState.Entry(
                                "a",
                                "education.cccp:a:1.0.0",
                                TrainState.Status.PUBLISHED,
                                "publishToMavenLocal OK",
                            ),
                        "b" to
                            TrainState.Entry(
                                "b",
                                "education.cccp:b:2.0.0",
                                TrainState.Status.ALREADY_LOCAL,
                                "already present in mavenLocal",
                            ),
                    ),
            )
        val rendered = TrainState.render(state, "2026-12-30T00:00:00Z")
        val parsed = TrainState.parse(rendered)

        assertTrue(parsed.errors.isEmpty(), parsed.errors.toString())
        assertEquals(state, parsed.state)
        assertTrue(rendered.contains("\"status\": \"published\""), rendered)
    }

    @Test
    fun `a malformed state fails instead of silently restarting`() {
        val parsed = TrainState.parse("{\n  \"version\": 1,\n  \"artifacts\": [\n    {\"alias\": \"a\"}\n  ]\n}\n")

        assertTrue(parsed.state == null)
        assertTrue(parsed.errors.any { it.contains("malformed") }, parsed.errors.toString())
    }

    @Test
    fun `update merges entries without dropping the previous ones`() {
        val initial =
            TrainState.update(
                TrainState.State(),
                TrainState.Entry("a", "g:a:1.0.0", TrainState.Status.PUBLISHED),
            )
        val merged =
            TrainState.update(
                initial,
                TrainState.Entry("b", "g:b:1.0.0", TrainState.Status.ALREADY_LOCAL),
            )

        assertEquals(setOf("a", "b"), merged.entries.keys)
        assertEquals(TrainState.Status.PUBLISHED, merged.entry("a")?.status)
    }

    @Test
    fun `the local probe checks the POM under the Maven repository layout`() {
        val mavenLocal = root.resolve("m2")
        val coordinate = "education.cccp.build:conventions-plugin:0.0.61"
        val pom = LocalTrainProbe.pomPath(mavenLocal, coordinate)

        assertEquals(
            "m2/education/cccp/build/conventions-plugin/0.0.61/conventions-plugin-0.0.61.pom",
            pom.relativeTo(root).path.replace('\\', '/'),
        )
        assertFalse(LocalTrainProbe.present(mavenLocal, coordinate))

        pom.parentFile.mkdirs()
        pom.writeText("<project/>")

        assertTrue(LocalTrainProbe.present(mavenLocal, coordinate))
    }

    @Test
    fun `the plan parses the train lock and orders the DAG by layer`() {
        val lock =
            """
            version: 1
            train: local
            artifacts:
              n2b:
                layer: N2
                coordinate: education.cccp:n2b:0.0.3
                tag: v0.0.3
                ref: ${"c".repeat(40)}
              n0a:
                layer: N0
                coordinate: education.cccp:n0a:0.0.1
                tag: v0.0.1
                ref: ${"a".repeat(40)}
            """.trimIndent() + "\n"

        val result =
            LocalTrainPlan.plan(
                manifest(source("n2b", "N2"), source("n0a", "N0")),
                mapOf("n2b" to "0.0.3", "n0a" to "0.0.1"),
                root,
                lock,
            )

        assertTrue(result.errors.isEmpty(), result.errors.toString())
        assertEquals(listOf("n0a", "n2b"), result.steps.map { it.alias })
        assertEquals("education.cccp:n0a:0.0.1", result.steps.first().coordinate)
    }

    @Test
    fun `the plan filters aliases and refuses an unknown alias`() {
        val lock =
            """
            version: 1
            artifacts:
              a:
                layer: N0
                coordinate: education.cccp:a:0.0.1
                tag: v0.0.1
              b:
                layer: N1
                coordinate: education.cccp:b:0.0.2
                tag: v0.0.2
            """.trimIndent() + "\n"
        val m = manifest(source("a", "N0"), source("b", "N1"))

        val filtered = LocalTrainPlan.plan(m, emptyMap(), root, lock, setOf("b"))
        assertTrue(filtered.errors.isEmpty(), filtered.errors.toString())
        assertEquals(listOf("b"), filtered.steps.map { it.alias })

        val unknown = LocalTrainPlan.plan(m, emptyMap(), root, lock, setOf("nope"))
        assertTrue(unknown.errors.any { it.contains("unknown alias") }, unknown.errors.toString())
    }

    @Test
    fun `the authority alias is selectable even when absent from the lock`() {
        val lock =
            """
            version: 1
            artifacts:
              a:
                layer: N0
                coordinate: education.cccp:a:0.0.1
                tag: v0.0.1
            """.trimIndent() + "\n"
        val m = manifest(source("a", "N0"))

        val result =
            LocalTrainPlan.plan(
                m,
                mapOf("a" to "0.0.1", LocalTrainPlan.AUTHORITY_ALIAS to "0.0.279"),
                root,
                lock,
                setOf(LocalTrainPlan.AUTHORITY_ALIAS),
            )

        assertTrue(result.errors.isEmpty(), result.errors.toString())
        assertEquals(listOf(LocalTrainPlan.AUTHORITY_ALIAS), result.steps.map { it.alias })
        assertEquals("education.cccp:workspace-bom:0.0.279", result.steps.single().coordinate)
        assertEquals(0, result.steps.single().layer)
    }

    @Test
    fun `the lock referencing an unknown source is a finding`() {
        val lock =
            """
            version: 1
            artifacts:
              ghost:
                layer: N0
                coordinate: education.cccp:ghost:0.0.1
                tag: v0.0.1
            """.trimIndent() + "\n"

        val result = LocalTrainPlan.parseLock(lock, manifest(source("a", "N0")))

        assertTrue(result.errors.any { it.contains("missing from sources.yml") }, result.errors.toString())
    }

    @Test
    fun `build directory and wrapper are derived from the repository and subdir`() {
        val step =
            WorkspaceTrain.Step(
                alias = "codex-plugin",
                layer = 2,
                coordinate = "education.cccp:codex-plugin:0.0.14",
                version = "0.0.14",
                tag = "v0.0.14",
                ref = null,
                repo = "https://github.com/cccp-education/codex-gradle",
                subdir = "codex-plugin",
            )
        val directory = LocalTrainPlan.buildDirectory(root, step)

        assertEquals(root.resolve("codex-gradle/codex-plugin").path, directory.path)
        assertNull(LocalTrainPlan.wrapper(directory))

        directory.mkdirs()
        File(directory, "gradlew").writeText("#!/bin/sh\n")
        assertEquals(File(directory, "gradlew").path, LocalTrainPlan.wrapper(directory)?.path)
    }

    @Test
    fun `the report counts statuses and renders the rows`() {
        val rendered =
            LocalTrainReport.render(
                train = "local",
                target = "local",
                rows =
                    listOf(
                        LocalTrainReport.Row("a", "g:a:1", "published", "publishToMavenLocal OK"),
                        LocalTrainReport.Row("b", "g:b:1", "already-local", "already present in mavenLocal"),
                    ),
                at = "2026-12-30T00:00:00Z",
                dryRun = false,
            )

        assertTrue(rendered.contains("- published: 1"), rendered)
        assertTrue(rendered.contains("- already-local: 1"), rendered)
        assertTrue(rendered.contains("| a | g:a:1 | published |"), rendered)
    }
}
