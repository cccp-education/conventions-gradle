package build.workspace

import java.io.File
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * CNV-22.2 — `workspaceMaterializeSources` through a real build and real local
 * git repositories (no network): first run clones into the repository-local
 * cache, a second unchanged run reuses it, a new commit on the remote reassigns
 * the same checkout slot and updates the run lock, and a branch in a supplied
 * lock is refused.
 */
class WorkspaceMaterializationFunctionalTest {

    @TempDir
    lateinit var root: File

    private val cache: File get() = root.resolve(".gradle/workspace-cache")
    private val lockFile: File get() = root.resolve("build/workspace/sources.ci.lock.yml")

    private fun gitOutput(
        vararg arguments: String,
        cwd: File = root,
    ): String {
        val process =
            ProcessBuilder(listOf("git") + arguments)
                .directory(cwd)
                .redirectErrorStream(true)
                .start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        val exit = process.waitFor()
        if (exit != 0) {
            error("git ${arguments.joinToString(" ")} failed (exit $exit): $output")
        }
        return output
    }

    private fun commit(
        remote: File,
        relativePath: String,
        content: String,
        message: String,
    ): String {
        File(remote, relativePath).apply {
            parentFile?.mkdirs()
            writeText(content)
        }
        gitOutput("add", ".", cwd = remote)
        gitOutput(
            "-c",
            "user.name=Test",
            "-c",
            "user.email=test@example.com",
            "commit",
            "-m",
            message,
            cwd = remote,
        )
        return gitOutput("rev-parse", "HEAD", cwd = remote).trim()
    }

    private fun newRemote(): File {
        val remote = root.resolve("remotes/codex-gradle")
        remote.mkdirs()
        gitOutput("init", cwd = remote)
        return remote
    }

    private fun writeProject(
        repoUrl: String,
        manifestAlias: String = "codex-plugin",
        lock: String = "version: 1\nartifacts: {}\n",
    ) {
        File(root, "settings.gradle.kts").writeText("rootProject.name = \"materialize-fixture\"\n")
        File(root, "build.gradle.kts").writeText(
            """
            plugins {
                id("education.cccp.build.sources")
            }
            """.trimIndent(),
        )
        File(root, "gradle").mkdirs()
        File(root, "gradle/libs.versions.toml").writeText("[versions]\ncodex-plugin = \"0.0.1\"\n")
        File(root, "gradle/central").mkdirs()
        File(root, "gradle/central/libs.versions.toml").writeText("[versions]\ncodex-plugin = \"0.0.1\"\n")
        File(root, "sources.yml").writeText(
            """
            version: 1
            artifacts:
              $manifestAlias:
                group: education.cccp
                name: codex-plugin
                layer: N2
                repo: $repoUrl
                subdir: codex-plugin
                mode: source
            """.trimIndent() + "\n",
        )
        File(root, "sources.lock.yml").writeText(lock)
    }

    private fun runner(vararg arguments: String): GradleRunner =
        GradleRunner.create()
            .withProjectDir(root)
            .withArguments(*arguments)
            .withPluginClasspath()

    @Test
    fun `first run clones, second reuses and a new remote commit reassigns the cache and the lock`() {
        val remote = newRemote()
        val sha1 =
            commit(
                remote,
                "codex-plugin/settings.gradle.kts",
                "rootProject.name = \"codex-plugin\"\n",
                "initial",
            )
        writeProject(remote.absolutePath)

        val first = runner("workspaceMaterializeSources").build()

        assertTrue(first.output.contains("WORKSPACE MATERIALIZE SOURCES OK"), first.output)
        assertTrue(first.output.contains("0 reused, 1 updated"), first.output)
        assertTrue(File(cache, "repos/codex-gradle.git/HEAD").isFile)
        val checkout = File(cache, "checkouts/codex-gradle")
        assertTrue(File(checkout, "codex-plugin/settings.gradle.kts").isFile)
        assertEquals(sha1, File(cache, "refs/codex-gradle.sha").readText().trim())
        assertEquals(sha1, gitOutput("-C", checkout.absolutePath, "rev-parse", "HEAD").trim())
        val lockAfterFirst = lockFile.readText()
        assertTrue(lockAfterFirst.contains("codex-plugin:"), lockAfterFirst)
        assertTrue(lockAfterFirst.contains("ref: $sha1"), lockAfterFirst)

        val second = runner("workspaceMaterializeSources").build()

        assertTrue(second.output.contains("WORKSPACE MATERIALIZE SOURCES OK"), second.output)
        assertTrue(second.output.contains("1 reused, 0 updated"), second.output)
        assertTrue(second.output.contains("unchanged at $sha1"), second.output)
        assertEquals(sha1, File(cache, "refs/codex-gradle.sha").readText().trim())
        assertEquals(lockAfterFirst, lockFile.readText())

        val sha2 =
            commit(
                remote,
                "codex-plugin/settings.gradle.kts",
                "rootProject.name = \"codex-plugin\"\n// updated\n",
                "second",
            )
        assertNotEquals(sha1, sha2)

        val third = runner("workspaceMaterializeSources").build()

        assertTrue(third.output.contains("WORKSPACE MATERIALIZE SOURCES OK"), third.output)
        assertTrue(third.output.contains("0 reused, 1 updated"), third.output)
        assertTrue(third.output.contains("reassigned $sha1 -> $sha2"), third.output)
        assertEquals(sha2, File(cache, "refs/codex-gradle.sha").readText().trim())
        assertEquals(sha2, gitOutput("-C", checkout.absolutePath, "rev-parse", "HEAD").trim())
        assertTrue(
            File(checkout, "codex-plugin/settings.gradle.kts").readText().contains("// updated"),
        )
        assertTrue(lockFile.readText().contains("ref: $sha2"), lockFile.readText())
    }

    @Test
    fun `a desynchronized checkout is refreshed instead of reused`() {
        val remote = newRemote()
        val sha1 =
            commit(
                remote,
                "codex-plugin/settings.gradle.kts",
                "rootProject.name = \"codex-plugin\"\n",
                "initial",
            )
        writeProject(remote.absolutePath)
        runner("workspaceMaterializeSources").build()

        val checkout = File(cache, "checkouts/codex-gradle")
        gitOutput(
            "-C",
            checkout.absolutePath,
            "-c",
            "user.name=Test",
            "-c",
            "user.email=test@example.com",
            "commit",
            "--allow-empty",
            "-m",
            "desync",
        )
        val desynced = gitOutput("-C", checkout.absolutePath, "rev-parse", "HEAD").trim()
        assertNotEquals(sha1, desynced)
        assertEquals(sha1, File(cache, "refs/codex-gradle.sha").readText().trim())

        val second = runner("workspaceMaterializeSources").build()

        assertTrue(second.output.contains("WORKSPACE MATERIALIZE SOURCES OK"), second.output)
        assertTrue(second.output.contains("0 reused, 1 updated"), second.output)
        assertTrue(second.output.contains("reassigned $sha1 -> $sha1"), second.output)
        assertEquals(sha1, gitOutput("-C", checkout.absolutePath, "rev-parse", "HEAD").trim())
        assertEquals(sha1, File(cache, "refs/codex-gradle.sha").readText().trim())
    }

    @Test
    fun `artifact mode aliases are skipped and absent from the run lock`() {
        val remote = newRemote()
        val sha1 =
            commit(
                remote,
                "dep-plugin/settings.gradle.kts",
                "rootProject.name = \"dep-plugin\"\n",
                "initial",
            )
        writeProject(remote.absolutePath)
        File(root, "sources.yml").writeText(
            """
            version: 1
            artifacts:
              codex-plugin:
                group: education.cccp
                name: codex-plugin
                layer: N2
                repo: https://example.invalid/artifact-gradle
                subdir: codex-plugin
                mode: artifact
              dep-plugin:
                group: education.cccp
                name: dep-plugin
                layer: N1
                repo: ${remote.absolutePath}
                subdir: dep-plugin
                mode: source
            """.trimIndent() + "\n",
        )

        val result = runner("workspaceMaterializeSources").build()

        assertTrue(result.output.contains("WORKSPACE MATERIALIZE SOURCES OK"), result.output)
        val lock = lockFile.readText()
        assertTrue(lock.contains("dep-plugin:"), lock)
        assertTrue(lock.contains("ref: $sha1"), lock)
        assertTrue(!lock.contains("codex-plugin:"), lock)
        assertTrue(!File(cache, "checkouts/artifact-gradle").exists())
    }

    @Test
    fun `configuration cache is reusable across materialize runs`() {
        val remote = newRemote()
        commit(
            remote,
            "codex-plugin/settings.gradle.kts",
            "rootProject.name = \"codex-plugin\"\n",
            "initial",
        )
        writeProject(remote.absolutePath)

        val first = runner("workspaceMaterializeSources", "--configuration-cache").build()
        assertTrue(first.output.contains("WORKSPACE MATERIALIZE SOURCES OK"), first.output)

        val second = runner("workspaceMaterializeSources", "--configuration-cache").build()

        assertTrue(second.output.contains("Configuration cache entry reused"), second.output)
        assertTrue(second.output.contains("1 reused, 0 updated"), second.output)
    }

    @Test
    fun `a pinned tag in a supplied lock materializes the tagged commit`() {
        val remote = newRemote()
        val sha1 =
            commit(
                remote,
                "codex-plugin/settings.gradle.kts",
                "rootProject.name = \"codex-plugin\"\n",
                "initial",
            )
        gitOutput("-c", "user.name=Test", "-c", "user.email=test@example.com", "tag", "v0.0.1", cwd = remote)
        val sha2 =
            commit(
                remote,
                "codex-plugin/settings.gradle.kts",
                "rootProject.name = \"codex-plugin\"\n// newer\n",
                "second",
            )
        assertNotEquals(sha1, sha2)
        writeProject(
            remote.absolutePath,
            lock = "version: 1\nartifacts:\n  codex-plugin:\n    ref: v0.0.1\n",
        )

        val result =
            runner(
                "workspaceMaterializeSources",
                "-Pworkspace.sources.refs=sources.lock.yml",
            ).build()

        assertTrue(result.output.contains("WORKSPACE MATERIALIZE SOURCES OK"), result.output)
        val checkout = File(cache, "checkouts/codex-gradle")
        assertEquals(sha1, gitOutput("-C", checkout.absolutePath, "rev-parse", "HEAD").trim())
        assertEquals(sha1, File(cache, "refs/codex-gradle.sha").readText().trim())
        assertTrue(lockFile.readText().contains("ref: $sha1"), lockFile.readText())
    }

    @Test
    fun `a branch ref in a supplied lock is refused`() {
        val remote = newRemote()
        commit(
            remote,
            "codex-plugin/settings.gradle.kts",
            "rootProject.name = \"codex-plugin\"\n",
            "initial",
        )
        writeProject(
            remote.absolutePath,
            lock = "version: 1\nartifacts:\n  codex-plugin:\n    ref: main\n",
        )

        val result =
            runner(
                "workspaceMaterializeSources",
                "-Pworkspace.sources.refs=sources.lock.yml",
            ).buildAndFail()

        assertTrue(result.output.contains("not reproducible"), result.output)
        assertTrue(result.output.contains("main"), result.output)
    }

    @Test
    fun `an unreachable repository fails loudly`() {
        val missing = root.resolve("remotes/does-not-exist").absolutePath
        writeProject(missing)

        val result = runner("workspaceMaterializeSources").buildAndFail()

        assertTrue(result.output.contains("workspaceMaterializeSources"), result.output)
        assertTrue(result.output.contains("does-not-exist"), result.output)
        assertTrue(result.output.contains("cannot reach repository"), result.output)
    }
}
