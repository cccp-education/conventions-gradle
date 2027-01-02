package build.workspace

import build.sources.SourceManifest
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * GBL-017 US-2/US-2b — the umbrella generator: include derivation (full and
 * affected-narrowed), guards rendering and deterministic output. The manifest is
 * read with the strict [SourceManifest] (same model as `verifySourceManifest`).
 */
class WorkspaceCompositeTest {

    @TempDir
    lateinit var root: File

    private fun build(relative: String) {
        val directory = root.resolve(relative)
        directory.mkdirs()
        File(directory, "settings.gradle.kts").writeText("rootProject.name = \"fixture\"\n")
    }

    private fun manifest(vararg entries: String) = "version: 1\nartifacts:\n" + entries.joinToString("")

    private fun entry(
        alias: String,
        name: String = alias,
        repo: String = "https://github.com/cccp-education/${alias.removeSuffix("-plugin")}-gradle",
        subdir: String = alias,
        layer: String = "N2",
        mode: String = "auto",
    ) = buildString {
        appendLine("  $alias:")
        appendLine("    group: education.cccp")
        appendLine("    name: $name")
        appendLine("    layer: $layer")
        appendLine("    repo: $repo")
        appendLine("    subdir: $subdir")
        appendLine("    mode: $mode")
    }

    private fun planOf(
        vararg entries: String,
        affected: Set<String>? = null,
        strict: Boolean = false,
        sourceRoot: File = root,
    ): WorkspaceComposite.Plan {
        val parsed = SourceManifest.parse(manifest(*entries))
        val versions =
            parsed.entries.keys.associateWith { "0.0.1" } + (WorkspaceComposite.AUTHORITY_BUILD to "0.0.9")
        return WorkspaceComposite.plan(parsed, sourceRoot, versions, affected, strict = strict)
    }

    @Test
    fun `settings and build match their golden files (fixture with an edge)`() {
        val root = java.nio.file.Files.createTempDirectory("ws-verify").toFile()
        root.deleteOnExit()
        val plan = WorkspaceVerifyFixture.write(root)
        val normalizedRoot = root.absolutePath.replace('\\', '/')
        val catalogue = File(root, "catalogue.toml")

        val settings = WorkspaceComposite.renderSettings(plan, catalogue).replace(normalizedRoot, "<ROOT>")
        val buildScript = WorkspaceComposite.renderBuild(plan).replace(normalizedRoot, "<ROOT>")

        assertEquals(golden("settings.gradle.kts"), settings.trimEnd())
        assertEquals(golden("build.gradle.kts"), buildScript.trimEnd())
    }

    private fun golden(name: String): String =
        javaClass.getResource("/golden/$name")!!.readText().trimEnd()

    @Test
    fun `derives include paths from repo and subdir, authority first`() {
        build("workspace-bom")
        build("codex-gradle/codex-plugin")
        build("video-kernel-gradle/youtube-auth-plugin")

        val plan =
            planOf(
                entry("youtube-auth-plugin", repo = "https://github.com/cccp-education/video-kernel-gradle"),
                entry("codex-plugin", repo = "https://github.com/cccp-education/codex-gradle"),
            )

        assertTrue(plan.errors.isEmpty(), plan.errors.toString())
        assertEquals(listOf("workspace-bom", "codex-plugin", "youtube-auth-plugin"), plan.includes.map { it.buildName })
        assertEquals(
            root.resolve("codex-gradle/codex-plugin").canonicalFile,
            plan.includes.first { it.buildName == "codex-plugin" }.directory.canonicalFile,
        )
        assertTrue(plan.includes.first { it.buildName == "codex-plugin" }.isPlugin)
        assertFalse(plan.includes.first { it.buildName == "workspace-bom" }.isPlugin)
        assertEquals("education.cccp:codex-plugin:0.0.1", plan.includes.first { it.buildName == "codex-plugin" }.coordinate)
    }

    @Test
    fun `the alias carries the plugin role, not the artefact name`() {
        build("workspace-bom")
        build("api-key-pool-gradle/api-key-pool-plugin")

        val plan =
            planOf(
                entry(
                    "api-key-pool-plugin",
                    name = "api-key-pool",
                    repo = "https://github.com/cccp-education/api-key-pool-gradle",
                    layer = "N0",
                ),
            )

        assertTrue(plan.errors.isEmpty(), plan.errors.toString())
        val include = plan.includes.single { it.buildName == "api-key-pool-plugin" }
        assertEquals("api-key-pool", include.name)
        assertTrue(include.isPlugin, "api-key-pool is a plugin although its name has no suffix")
    }

    @Test
    fun `includes the authority exactly once even when its contracts are declared`() {
        build("workspace-bom")
        build("workspace-bom/agent-contracts")

        val plan =
            planOf(
                entry(
                    "agent-contracts",
                    repo = "https://github.com/cccp-education/workspace-bom",
                    subdir = "agent-contracts",
                    layer = "N0",
                ),
            )

        assertTrue(plan.errors.isEmpty(), plan.errors.toString())
        assertEquals(listOf("workspace-bom", "agent-contracts"), plan.includes.map { it.buildName })
    }

    @Test
    fun `a missing auto source is skipped with a warning`() {
        build("workspace-bom")

        val plan = planOf(entry("codex-plugin"))

        assertTrue(plan.errors.isEmpty(), plan.errors.toString())
        assertEquals(listOf("workspace-bom"), plan.includes.map { it.buildName })
        assertTrue(plan.warnings.single().contains("not checked out"), plan.warnings.toString())
    }

    @Test
    fun `strict ci mode fails loud on a missing auto or source checkout`() {
        build("workspace-bom")

        val missingAuto = planOf(entry("codex-plugin"), strict = true)
        assertTrue(
            missingAuto.errors.any { it.contains("auto source 'codex-plugin'") && it.contains("strict") },
            missingAuto.errors.toString(),
        )
        assertTrue(missingAuto.warnings.isEmpty(), missingAuto.warnings.toString())
        assertEquals(listOf("workspace-bom"), missingAuto.includes.map { it.buildName })

        val missingSource = planOf(entry("codex-plugin", mode = "source"), strict = true)
        assertTrue(
            missingSource.errors.any { it.contains("source 'codex-plugin'") && it.contains("no checkout") },
            missingSource.errors.toString(),
        )
    }

    @Test
    fun `a missing source-mode artefact is a finding`() {
        build("workspace-bom")

        val plan = planOf(entry("codex-plugin", mode = "source"))

        assertTrue(plan.errors.any { it.contains("no build at") }, plan.errors.toString())
    }

    @Test
    fun `the strict plan derives include paths from the materialized cache source root`() {
        val cacheRoot = java.nio.file.Files.createTempDirectory("ws-cache-checkouts").toFile()
        cacheRoot.deleteOnExit()
        val sourceRoot = File(cacheRoot, "checkouts")
        val repo = File(sourceRoot, "codex-gradle/codex-plugin")
        repo.mkdirs()
        File(repo, "settings.gradle.kts").writeText("rootProject.name = \"codex-plugin\"\n")
        val authority = File(sourceRoot, "workspace-bom")
        authority.mkdirs()
        File(authority, "settings.gradle.kts").writeText("rootProject.name = \"workspace-bom\"\n")

        val plan = planOf(entry("codex-plugin"), strict = true, sourceRoot = sourceRoot)

        assertTrue(plan.errors.isEmpty(), plan.errors.toString())
        assertEquals(
            repo.canonicalFile,
            plan.includes.first { it.buildName == "codex-plugin" }.directory.canonicalFile,
        )
        assertEquals(
            authority.canonicalFile,
            plan.includes.first { it.buildName == "workspace-bom" }.directory.canonicalFile,
        )
    }

    @Test
    fun `artifact mode is the bisect escape hatch and is never included`() {
        build("workspace-bom")
        build("codex-gradle/codex-plugin")

        val plan = planOf(entry("codex-plugin", mode = "artifact"))

        assertTrue(plan.errors.isEmpty(), plan.errors.toString())
        assertEquals(listOf("workspace-bom"), plan.includes.map { it.buildName })
    }

    @Test
    fun `a duplicate build name is refused`() {
        build("workspace-bom")
        build("a-gradle/dup")
        build("b-gradle/dup")

        val plan =
            planOf(
                entry("dup-a", name = "dup-a-plugin", repo = "https://github.com/cccp-education/a-gradle", subdir = "dup"),
                entry("dup-b", name = "dup-b-plugin", repo = "https://github.com/cccp-education/b-gradle", subdir = "dup"),
            )

        assertTrue(plan.errors.any { it.contains("duplicate build name") }, plan.errors.toString())
    }

    @Test
    fun `a missing catalogue version is a finding`() {
        build("workspace-bom")
        build("codex-gradle/codex-plugin")
        val parsed =
            SourceManifest.parse(
                manifest(entry("codex-plugin", repo = "https://github.com/cccp-education/codex-gradle")),
            )

        val plan = WorkspaceComposite.plan(parsed, root, emptyMap())

        assertTrue(plan.errors.any { it.contains("no version in the catalogue") }, plan.errors.toString())
    }

    @Test
    fun `an affected selection keeps the N0 floor and drops the other layers`() {
        build("workspace-bom")
        build("workspace-bom/agent-contracts")
        build("codebase-gradle/codebase-plugin")
        build("codex-gradle/codex-plugin")
        build("bakery-gradle/bakery-plugin")

        val plan =
            planOf(
                entry("agent-contracts", repo = "https://github.com/cccp-education/workspace-bom", subdir = "agent-contracts", layer = "N0"),
                entry("codebase-plugin", repo = "https://github.com/cccp-education/codebase-gradle", layer = "N1"),
                entry("codex-plugin", repo = "https://github.com/cccp-education/codex-gradle"),
                entry("bakery-plugin", repo = "https://github.com/cccp-education/bakery-gradle"),
                affected = setOf("codex-plugin"),
            )

        assertTrue(plan.errors.isEmpty(), plan.errors.toString())
        // authority + N0 contracts + the affected source; the unrelated bakery is out.
        assertEquals(listOf("workspace-bom", "agent-contracts", "codex-plugin"), plan.includes.map { it.buildName })
    }

    @Test
    fun `settings repoint the catalogue, exclude the internal group and include sources`() {
        build("workspace-bom")
        build("codex-gradle/codex-plugin")
        build("codebase-gradle/codebase-plugin")
        val plan =
            planOf(
                entry("codex-plugin", repo = "https://github.com/cccp-education/codex-gradle"),
                entry("codebase-plugin", repo = "https://github.com/cccp-education/codebase-gradle", layer = "N1"),
            )
        val catalogue = root.resolve("workspace-bom/gradle/central/libs.versions.toml")

        val settings = WorkspaceComposite.renderSettings(plan, catalogue)

        assertTrue(settings.contains("excludeGroup(\"education.cccp\")"), settings)
        assertTrue(settings.contains("excludeGroupByRegex(\"education\\\\.cccp.*\")"), settings)
        val pluginManagement = settings.substringBefore("dependencyResolutionManagement")
        assertTrue(pluginManagement.contains("gradlePluginPortal {"), pluginManagement)
        assertTrue(pluginManagement.contains("mavenCentral {"), pluginManagement)
        assertTrue(pluginManagement.contains("excludeGroupByRegex(\"education\\\\.cccp.*\")"), pluginManagement)
        assertTrue(settings.contains("create(\"ws\")"), settings)
        assertTrue(settings.contains("from(files(\"${catalogue.absolutePath}\"))"), settings)
        assertTrue(settings.contains("includeBuild(\"${root.resolve("workspace-bom").absolutePath}\")"), settings)
        assertTrue(settings.contains("includeBuild(\"${root.resolve("codex-gradle/codex-plugin").absolutePath}\")"), settings)
        assertTrue(settings.contains("rootProject.name = \"workspace-composite\""), settings)
        assertFalse(settings.contains("mavenLocal()"), "integration mode must not read mavenLocal (S-226 race)")
        assertTrue(
            settings.indexOf("workspace-bom\")") < settings.indexOf("codebase-gradle/codebase-plugin\")"),
            settings,
        )
    }

    @Test
    fun `build renders the resolution guard, the integration lifecycle and plugin edges only`() {
        build("workspace-bom")
        build("workspace-bom/agent-contracts")
        build("codex-gradle/codex-plugin")
        build("codebase-gradle/codebase-plugin")
        val plan =
            planOf(
                entry("agent-contracts", repo = "https://github.com/cccp-education/workspace-bom", subdir = "agent-contracts", layer = "N0"),
                entry("codex-plugin", repo = "https://github.com/cccp-education/codex-gradle"),
                entry("codebase-plugin", repo = "https://github.com/cccp-education/codebase-gradle", layer = "N1"),
            )

        val buildScript = WorkspaceComposite.renderBuild(plan)

        assertTrue(buildScript.contains("workspaceGuards"), buildScript)
        assertTrue(buildScript.contains("verifyNoRemoteInternalResolution"), buildScript)
        assertTrue(buildScript.contains("verifyWorkspaceCheckouts"), buildScript)
        assertTrue(buildScript.contains("verifyInternalPluginExclusion"), buildScript)
        assertTrue(
            buildScript.contains(
                "\"${root.resolve("codex-gradle/codex-plugin").absolutePath}\" to \"codex-plugin\"",
            ),
            buildScript,
        )
        assertTrue(
            buildScript.contains(
                "workspaceGuards.configure { dependsOn(verifyNoRemoteInternalResolution, verifyWorkspaceCheckouts, verifyInternalPluginExclusion) }",
            ),
            buildScript,
        )
        assertTrue(buildScript.contains("pluginManagement.repositories has no excludeGroupByRegex"), buildScript)
        assertTrue(buildScript.contains("internal plugin marker (education.cccp.build.*"), buildScript)
        assertTrue(
            buildScript.contains("Run workspaceMaterializeSources first (workspace.profile=ci is strict)."),
            buildScript,
        )
        assertTrue(buildScript.contains("internalProbe(\"education.cccp:codex-plugin:0.0.1\")"), buildScript)
        assertTrue(buildScript.contains("BUNDLING_ATTRIBUTE"), "the probe must request the external variant: $buildScript")
        assertTrue(buildScript.contains("internalProbe(\"education.cccp:agent-contracts:0.0.1\")"), buildScript)
        assertFalse(buildScript.contains("internalProbe(\"education.cccp:workspace-bom"), "a platform has no artifact: $buildScript")
        assertTrue(buildScript.contains("workspaceIntegration"), buildScript)
        assertTrue(buildScript.contains("\"codebase-plugin\","), buildScript)
        assertTrue(buildScript.contains("\"codex-plugin\","), buildScript)
        val integrationBlock = buildScript.substringAfter("val workspaceIntegration").substringBefore("val workspaceAssemble")
        assertFalse(
            integrationBlock.contains("\"agent-contracts\","),
            "contracts have no components check: $integrationBlock",
        )
        assertTrue(
            buildScript.indexOf("\"codebase-plugin\",") < buildScript.indexOf("\"codex-plugin\","),
            buildScript,
        )
        assertTrue(buildScript.contains("workspaceAssemble"), buildScript)
        assertTrue(
            buildScript.contains(
                "workspaceAssemble.configure { dependsOn(gradle.includedBuild(included).task(\":assemble\")) }",
            ),
            buildScript,
        )
        val assembleBlock = buildScript.substringAfter("val workspaceAssemble")
        assertTrue(assembleBlock.contains("\"workspace-bom\","), assembleBlock)
        assertTrue(assembleBlock.contains("\"agent-contracts\","), assembleBlock)
        assertTrue(assembleBlock.contains("\"codebase-plugin\","), assembleBlock)
        assertTrue(assembleBlock.contains("\"codex-plugin\","), assembleBlock)
        assertFalse(assembleBlock.contains(":check"), assembleBlock)
        assertFalse(assembleBlock.contains(":test"), assembleBlock)
        assertFalse(assembleBlock.contains(":kover"), assembleBlock)
        assertFalse(assembleBlock.contains("task(\"publish"), assembleBlock)
        // The integration lifecycle stays untouched (still `:check`).
        assertTrue(
            buildScript.contains(
                "workspaceIntegration.configure { dependsOn(gradle.includedBuild(included).task(\":check\")) }",
            ),
            buildScript,
        )
    }

    @Test
    fun `init script guards publication in integration mode`() {
        val init = WorkspaceComposite.renderInit()

        assertTrue(init.contains("workspace.mode"), init)
        assertTrue(init.contains("workspace.profile"), init)
        assertTrue(init.contains("WORKSPACE_PROFILE"), init)
        assertTrue(init.contains("setOf(\"local\", \"ci\", \"release\")"), init)
        assertTrue(init.contains("build.conventions"), init)
        assertTrue(init.contains("gradle.taskGraph.whenReady"), init)
        assertTrue(init.contains("gradle.startParameter.taskNames"), init)
        assertTrue(init.contains("startsWith(\"publish\")"), init)
        assertTrue(init.contains("setOf(\"integration\", \"release\", \"artifact\")"), init)
        assertTrue(init.contains("workspaceProfile in setOf(\"local\", \"ci\")"), init)
        assertTrue(init.contains("workspaceProfile != \"release\""), init)
        assertTrue(init.contains("\$workspaceMode"), "the generated script must interpolate at runtime: $init")
        assertTrue(init.contains("\$workspaceProfile"), "the generated script must interpolate at runtime: $init")
    }

    @Test
    fun `gradle properties size the subgraph JVM`() {
        val properties = WorkspaceComposite.renderGradleProperties()

        assertTrue(properties.contains("org.gradle.jvmargs="), properties)
        assertTrue(properties.contains("MaxMetaspaceSize=1g"), properties)
    }

    @Test
    fun `the init script and the properties match their golden files`() {
        val init = javaClass.getResource("/golden/workspace-init.gradle.kts")!!.readText().trimEnd()
        val properties = javaClass.getResource("/golden/gradle.properties")!!.readText().trimEnd()

        assertEquals(init, WorkspaceComposite.renderInit().trimEnd())
        assertEquals(properties, WorkspaceComposite.renderGradleProperties().trimEnd())
    }

    @Test
    fun `rendering is deterministic`() {
        build("workspace-bom")
        build("codex-gradle/codex-plugin")
        val plan = planOf(entry("codex-plugin"))
        val catalogue = root.resolve("libs.versions.toml")

        assertEquals(WorkspaceComposite.renderSettings(plan, catalogue), WorkspaceComposite.renderSettings(plan, catalogue))
        assertEquals(WorkspaceComposite.renderBuild(plan), WorkspaceComposite.renderBuild(plan))
        assertEquals(WorkspaceComposite.renderInit(), WorkspaceComposite.renderInit())
        assertEquals(WorkspaceComposite.renderGradleProperties(), WorkspaceComposite.renderGradleProperties())
    }
}
