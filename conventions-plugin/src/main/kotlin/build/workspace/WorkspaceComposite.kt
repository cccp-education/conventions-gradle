package build.workspace

import build.sources.SourceManifest
import java.io.File

/**
 * GBL-017 US-2/US-2b — pure model and renderers of the composite umbrella.
 *
 * The umbrella is a **product**, never a source (§15.1): written to
 * `build/workspace-composite/` on demand and always regenerated, so it cannot
 * drift. Four files are emitted:
 *
 *  * `settings.gradle.kts` — the substituted subgraph (`includeBuild` per source),
 *    `mavenCentral { excludeGroup("education.cccp") }` (D6, structural) and the
 *    `ws` catalogue re-pointed on the working tree (D9);
 *  * `build.gradle.kts` — the integration lifecycle (`workspaceGuards`,
 *    `workspaceIntegration`) and the structural guard
 *    `verifyNoRemoteInternalResolution` (D6), no business logic;
 *  * `workspace-init.gradle.kts` — the `taskGraph` guard (D8: no publication in
 *    integration mode), applied with `-I`;
 *  * `gradle.properties` — the JVM sizing measured in S-428: configuring the
 *    subgraph exceeds the default daemon metaspace.
 *
 * The provenance is read with [SourceManifest] — the strict model that owns the
 * catalogue↔manifest audit (`verifySourceManifest`) — so the generator and the
 * guard can never disagree about what the manifest says.
 */
object WorkspaceComposite {

    /** The authority build is always part of the composite (GBL-017 D5). */
    const val AUTHORITY_BUILD: String = "workspace-bom"

    private val RULE = "// " + "─".repeat(73)

    data class Include(
        val alias: String,
        val group: String,
        val name: String,
        val version: String,
        val buildName: String,
        val directory: File,
        val layer: String,
        val isPlugin: Boolean,
    ) {
        val coordinate: String get() = "$group:$name:$version"
    }

    data class Plan(
        val includes: List<Include>,
        val edges: List<WorkspaceGraph.Edge>,
        val warnings: List<String>,
        val errors: List<String>,
    ) {
        val plugins: List<Include> get() = includes.filter { it.isPlugin }
        val substitutes: List<Include> get() = includes.filter { it.buildName != AUTHORITY_BUILD }
    }

    /**
     * Derives the include set from the provenance manifest.
     *
     *  * `mode: artifact` — excluded (bisect escape hatch, D7; never the default).
     *  * `mode: source` — must exist under [root], else a **finding** (fail loud).
     *  * `mode: auto` — included when checked out, skipped with a warning otherwise
     *    in `local`; in strict mode (`workspace.profile=ci`, D3) a missing
     *    checkout is a **finding** too (fail loud, no warning/skip).
     *
     * [root] is the source root: the workspace root in the `local` profile, the
     * materialized cache checkouts (`<sourcesCacheRoot>/checkouts`) in `ci`.
     * [strict] implements the CI seal (D3): `auto` and `source` both require a
     * present checkout.
     *
     * When [affected] is not null (US-2b), the composite is narrowed to the
     * affected sources **plus every N0 entry** (contracts and conventions are the
     * shared floor; the transitive closure proper is US-3, and
     * `verifyNoRemoteInternalResolution` fails loudly if a needed source is
     * missing). The path is derived (`<root>/<repo>/<subdir>`), never stored.
     */
    fun plan(
        manifest: SourceManifest,
        root: File,
        versions: Map<String, String>,
        affected: Set<String>? = null,
        edges: List<WorkspaceGraph.Edge> = emptyList(),
        strict: Boolean = false,
    ): Plan {
        val errors = manifest.errors.toMutableList()
        val warnings = mutableListOf<String>()
        val byDirectory = linkedMapOf<String, Include>()

        if (!root.isDirectory) errors += "workspace root is not a directory: ${root.path}"

        manifest.entries.values.sortedBy { it.alias }.forEach { entry ->
            if (entry.mode == "artifact") return@forEach
            if (affected != null && entry.alias !in affected && entry.layer != "N0") return@forEach

            val repoDir = File(root, entry.repo.substringAfterLast('/'))
            val directory =
                if (entry.subdir.isBlank() || entry.subdir == repoDir.name) {
                    repoDir
                } else {
                    File(repoDir, entry.subdir)
                }
            val hasBuild = File(directory, "settings.gradle.kts").isFile
            when (entry.mode) {
                "source" -> {
                    if (!hasBuild) {
                        errors +=
                            if (strict) {
                                "source '${entry.alias}' has no checkout at ${slash(directory)} " +
                                    "(workspace.profile=ci is strict: run workspaceMaterializeSources first)"
                            } else {
                                "source '${entry.alias}' has no build at ${slash(directory)} " +
                                    "(clone the component, or point it with a sources.local.yml override)"
                            }
                    }
                }
                "auto" -> {
                    if (!hasBuild) {
                        if (strict) {
                            errors +=
                                "auto source '${entry.alias}' has no checkout at ${slash(directory)} " +
                                    "(workspace.profile=ci is strict: run workspaceMaterializeSources first)"
                        } else {
                            warnings +=
                                "auto source '${entry.alias}' is not checked out at ${slash(directory)} — skipped " +
                                    "(integration mode forbids a remote fallback, D6)"
                        }
                        return@forEach
                    }
                }
                else -> errors += "'${entry.alias}': unsupported mode '${entry.mode}'"
            }

            val version = versions[entry.alias]
            if (version == null) {
                errors += "'${entry.alias}' has no version in the catalogue [versions] block"
            }

            val key = directory.canonicalPath
            val buildName = directory.name
            if (byDirectory.containsKey(key)) return@forEach
            val clash = byDirectory.values.firstOrNull { it.buildName == buildName }
            if (clash != null) {
                errors +=
                    "duplicate build name '$buildName' for '${entry.alias}' (${slash(directory)}) " +
                        "and '${clash.alias}' (${slash(clash.directory)})"
                return@forEach
            }
            byDirectory[key] =
                Include(
                    alias = entry.alias,
                    group = entry.group,
                    name = entry.name,
                    version = version ?: "0",
                    buildName = buildName,
                    directory = directory,
                    layer = entry.layer,
                    // The alias carries the role: an artefact name may not (api-key-pool is a plugin).
                    isPlugin = entry.alias.endsWith("-plugin"),
                )
        }

        val authority = File(root, AUTHORITY_BUILD)
        if (!File(authority, "settings.gradle.kts").isFile) {
            errors += "the authority build is missing: ${slash(authority)} (GBL-017 D5)"
        } else {
            byDirectory.putIfAbsent(
                authority.canonicalPath,
                Include(
                    alias = AUTHORITY_BUILD,
                    group = "education.cccp",
                    name = AUTHORITY_BUILD,
                    version = versions[AUTHORITY_BUILD] ?: "0",
                    buildName = AUTHORITY_BUILD,
                    directory = authority,
                    layer = "N0",
                    isPlugin = false,
                ),
            )
        }

        // Deterministic order: the authority first, then by build name.
        val includes =
            byDirectory.values
                .sortedWith(compareBy({ it.buildName != AUTHORITY_BUILD }, { it.buildName }))
        val included = includes.map { it.alias }.toSet()
        val keptEdges = edges.filter { it.from in included && it.to in included }
        return Plan(includes = includes, edges = keptEdges, warnings = warnings, errors = errors)
    }

    /** `settings.gradle.kts` — the substituted subgraph, the exclusion and the re-pointed catalogue. */
    fun renderSettings(plan: Plan, catalogue: File): String =
        buildString {
            header(
                "settings.gradle.kts",
                "Mode: integration — every internal artefact is built from source (GBL-017 D1).",
            )
            appendLine("@file:Suppress(\"UnstableApiUsage\")")
            appendLine()
            appendLine("pluginManagement {")
            appendLine("    repositories {")
            appendLine("        // CNV-22.3 D3 — the internal group (and its build markers under")
            appendLine("        // education.cccp.build.*) is excluded from plugin resolution too:")
            appendLine("        // only the included sources may provide it.")
            appendLine("        gradlePluginPortal {")
            appendLine("            content {")
            appendLine("                excludeGroupByRegex(\"education\\\\.cccp.*\")")
            appendLine("            }")
            appendLine("        }")
            appendLine("        mavenCentral {")
            appendLine("            content {")
            appendLine("                excludeGroupByRegex(\"education\\\\.cccp.*\")")
            appendLine("            }")
            appendLine("        }")
            appendLine("    }")
            appendLine("}")
            appendLine()
            appendLine("dependencyResolutionManagement {")
            appendLine("    // GBL-017 D6 — structural lock: Central is declared WITHOUT the internal")
            appendLine("    // group, so resolving an `education.cccp` artefact from a remote repository")
            appendLine("    // is impossible here, not merely discouraged.")
            appendLine("    repositories {")
            appendLine("        mavenCentral {")
            appendLine("            content {")
            appendLine("                excludeGroup(\"education.cccp\")")
            appendLine("            }")
            appendLine("        }")
            // Third-party artefacts pulled in by the included builds (plugin libraries,
            // e.g. the Gradle plugin compatibility API) live on the Plugin Portal. The
            // internal group is excluded there too: only the sources may provide it.
            appendLine("        gradlePluginPortal {")
            appendLine("            content {")
            appendLine("                excludeGroup(\"education.cccp\")")
            appendLine("            }")
            appendLine("        }")
            appendLine("    }")
            appendLine("    versionCatalogs {")
            appendLine("        // GBL-017 D9 — the `ws` catalogue is re-pointed on the *working tree*:")
            appendLine("        // the published pins become inert, third-party versions come from source.")
            appendLine("        create(\"ws\") {")
            appendLine("            from(files(\"${escape(slash(catalogue))}\"))")
            appendLine("        }")
            appendLine("    }")
            appendLine("}")
            appendLine()
            appendLine("rootProject.name = \"workspace-composite\"")
            appendLine()
            appendLine("// GBL-017 D5 — the authority is always part of the composite.")
            plan.includes
                .filter { it.buildName == AUTHORITY_BUILD }
                .forEach { appendLine("includeBuild(\"${escape(slash(it.directory))}\")") }
            appendLine()
            appendLine("// ── Source substitution (D1): version-agnostic, it kills the stale artefact ──")
            plan.includes
                .filter { it.buildName != AUTHORITY_BUILD }
                .forEach { appendLine("includeBuild(\"${escape(slash(it.directory))}\")") }
        }

    /** `build.gradle.kts` — integration lifecycle + the structural resolution guard (§15.1, D13). */
    fun renderBuild(plan: Plan): String =
        buildString {
            header(
                "build.gradle.kts",
                "Minimal aggregator — no business logic (GBL-017 §15.1).",
            )
            appendLine("plugins { base }")
            appendLine()
            appendLine("// ── GBL-017 §15.2/D13 — guards that depend on the generated settings ──────")
            appendLine("val workspaceGuards = tasks.register(\"workspaceGuards\") {")
            appendLine("    group = \"verification\"")
            appendLine(
                "    description = \"GBL-017 — umbrella guards (settings-dependent); the publication guard runs in workspace-init.gradle.kts.\"",
            )
            appendLine("}")
            appendLine()
            appendLine("// ── GBL-017 US-3 — graph guards (they depend on the generated subgraph, D13) ──")
            appendLine("val workspaceLayers = mapOf<String, Int>(")
            plan.includes.forEach { appendLine("    \"${it.alias}\" to ${WorkspaceGraph.layerRank(it.layer)},") }
            appendLine(")")
            appendLine("val workspaceEdges = listOf<Pair<String, String>>(")
            plan.edges.forEach { appendLine("    \"${it.from}\" to \"${it.to}\",") }
            appendLine(")")
            appendLine()
            appendLine("val verifyLayerMonotonicity = tasks.register(\"verifyLayerMonotonicity\") {")
            appendLine("    group = \"verification\"")
            appendLine("    description = \"GBL-017 D13 — a dependency never points to a deeper layer.\"")
            appendLine("    doLast {")
            appendLine("        val inversions = workspaceEdges.filter { (from, to) ->")
            appendLine("            (workspaceLayers[to] ?: return@filter false) > (workspaceLayers[from] ?: return@filter false)")
            appendLine("        }")
            appendLine("        check(inversions.isEmpty()) { \"GBL-017 — layer inversion(s): \$inversions\" }")
            appendLine("    }")
            appendLine("}")
            appendLine()
            appendLine("val verifyDagAcyclic = tasks.register(\"verifyDagAcyclic\") {")
            appendLine("    group = \"verification\"")
            appendLine("    description = \"GBL-017 D13 — the subgraph dependency closure is acyclic.\"")
            appendLine("    doLast {")
            appendLine("        val visiting = mutableSetOf<String>()")
            appendLine("        val visited = mutableSetOf<String>()")
            appendLine("        val cycles = mutableListOf<String>()")
            appendLine("        fun visit(node: String, path: List<String>) {")
            appendLine("            if (node in visited) return")
            appendLine("            if (!visiting.add(node)) { cycles += (path + node).joinToString(\" -> \"); return }")
            appendLine("            workspaceEdges.filter { it.first == node }.map { it.second }.sorted().forEach { visit(it, path + node) }")
            appendLine("            visiting.remove(node)")
            appendLine("            visited += node")
            appendLine("        }")
            appendLine("        workspaceEdges.map { it.first }.toSortedSet().forEach { visit(it, emptyList()) }")
            appendLine("        check(cycles.isEmpty()) { \"GBL-017 — dependency cycle(s): \$cycles\" }")
            appendLine("    }")
            appendLine("}")
            appendLine()
            appendLine("workspaceGuards.configure { dependsOn(verifyLayerMonotonicity, verifyDagAcyclic) }")
            appendLine()
            appendLine("// D6 — every internal coordinate must be substituted by its source. The probe")
            appendLine("// resolves them through the composite; a remote module here means a source is")
            appendLine("// missing from the subgraph (or exclusion is broken).")
            appendLine("val internalProbe by configurations.creating {")
            appendLine("    isCanBeConsumed = false")
            appendLine("    isCanBeResolved = true")
            // Some third-party plugins publish a shadowed variant: request the external one.
            appendLine("    attributes {")
            appendLine("        attribute(")
            appendLine("            org.gradle.api.attributes.Usage.USAGE_ATTRIBUTE,")
            appendLine("            objects.named(org.gradle.api.attributes.Usage::class.java, org.gradle.api.attributes.Usage.JAVA_RUNTIME),")
            appendLine("        )")
            appendLine("        attribute(")
            appendLine("            org.gradle.api.attributes.Category.CATEGORY_ATTRIBUTE,")
            appendLine("            objects.named(org.gradle.api.attributes.Category::class.java, org.gradle.api.attributes.Category.LIBRARY),")
            appendLine("        )")
            appendLine("        attribute(")
            appendLine("            org.gradle.api.attributes.LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE,")
            appendLine("            objects.named(org.gradle.api.attributes.LibraryElements::class.java, org.gradle.api.attributes.LibraryElements.JAR),")
            appendLine("        )")
            appendLine("        // Some third-party plugins publish a shadowed variant: request the external one.")
            appendLine("        attribute(")
            appendLine("            org.gradle.api.attributes.Bundling.BUNDLING_ATTRIBUTE,")
            appendLine("            objects.named(org.gradle.api.attributes.Bundling::class.java, org.gradle.api.attributes.Bundling.EXTERNAL),")
            appendLine("        )")
            appendLine("        attribute(")
            appendLine("            org.gradle.api.attributes.java.TargetJvmEnvironment.TARGET_JVM_ENVIRONMENT_ATTRIBUTE,")
            appendLine("            objects.named(org.gradle.api.attributes.java.TargetJvmEnvironment::class.java, org.gradle.api.attributes.java.TargetJvmEnvironment.STANDARD_JVM),")
            appendLine("        )")
            appendLine("    }")
            appendLine("}")
            appendLine()
            appendLine("dependencies {")
            plan.substitutes.forEach { appendLine("    internalProbe(\"${it.coordinate}\")") }
            appendLine("}")
            appendLine()
            appendLine("val verifyNoRemoteInternalResolution = tasks.register(\"verifyNoRemoteInternalResolution\") {")
            appendLine("    group = \"verification\"")
            appendLine("    description = \"GBL-017 D6 — no internal artefact resolved from a remote repository.\"")
            appendLine("    val probe = internalProbe")
            appendLine("    val expected = listOf(")
            plan.substitutes.forEach { appendLine("        \"${it.group}:${it.name}\",") }
            appendLine("    )")
            appendLine("    doLast {")
            appendLine("        val artifacts = probe.resolvedConfiguration.resolvedArtifacts")
            appendLine("        // Only the internal group is asserted: third-party transitives are expected.")
            appendLine("        val remote = artifacts")
            appendLine("            .filter { it.moduleVersion.id.group.startsWith(\"education.cccp\") }")
            appendLine("            .filter { it.id.componentIdentifier !is org.gradle.api.artifacts.component.ProjectComponentIdentifier }")
            appendLine("            .map { it.id.displayName }")
            appendLine("        check(remote.isEmpty()) {")
            appendLine("            \"GBL-017 D6 — internal coordinate(s) resolved from a remote repository: \$remote. \" +")
            appendLine("                \"The affected subgraph is incomplete (US-3 closure).\"")
            appendLine("        }")
            appendLine("        val resolved = artifacts.map { \"\${it.moduleVersion.id.group}:\${it.moduleVersion.id.name}\" }.toSet()")
            appendLine("        val missing = expected.filterNot { it in resolved }")
            appendLine("        check(missing.isEmpty()) {")
            appendLine("            \"GBL-017 D6 — coordinate(s) not substituted by any source: \$missing\"")
            appendLine("        }")
            appendLine("    }")
            appendLine("}")
            appendLine()
            appendLine("// ── CNV-23.2 D3 — every included source checkout must exist ──────────────")
            appendLine("// The ci profile materializes sources first and fails loud before generation; this")
            appendLine("// task is the structural guard on the generated umbrella itself (a deleted or")
            appendLine("// desynchronized checkout cannot be resolved silently).")
            appendLine("val workspaceCheckouts = listOf<Pair<String, String>>(")
            plan.includes.forEach {
                appendLine("    \"${escape(slash(it.directory))}\" to \"${it.alias}\",")
            }
            appendLine(")")
            appendLine()
            appendLine("val verifyWorkspaceCheckouts = tasks.register(\"verifyWorkspaceCheckouts\") {")
            appendLine("    group = \"verification\"")
            appendLine(
                "    description = \"CNV-23.2 D3 — every included source checkout exists (workspace.profile=ci seal).\"",
            )
            appendLine("    doLast {")
            appendLine(
                "        val missing = workspaceCheckouts.filter { (directory, _) -> !java.io.File(directory, \"settings.gradle.kts\").isFile }",
            )
            appendLine("        check(missing.isEmpty()) {")
            appendLine(
                "            \"CNV-23.2 D3 — included source checkout(s) missing: \" +",
            )
            appendLine(
                "                missing.joinToString { \"\${it.second} (\${it.first})\" } +",
            )
            appendLine(
                "                \". Run workspaceMaterializeSources first (workspace.profile=ci is strict).\"",
            )
            appendLine("        }")
            appendLine("    }")
            appendLine("}")
            appendLine()
            appendLine("// ── CNV-23.2 D3 — internal plugin/marker exclusion proof ──────────────────")
            appendLine("// Static proof on the generated settings.gradle.kts (same file the build uses):")
            appendLine("// plugin resolution (markers `education.cccp.build.*` and")
            appendLine("// `education.cccp.<id>.gradle.plugin`) must be excluded from every remote")
            appendLine("// pluginManagement repository. Deriving marker ids to probe each of them at")
            appendLine("// resolution time was rejected: it needs a network round-trip and would be")
            appendLine("// blind to marker naming; asserting the exclusion of the whole internal group")
            appendLine("// is the structural proof. `verifyNoRemoteInternalResolution` covers the")
            appendLine("// dependency side (no `education.cccp*` artefact from a remote repository).")
            appendLine("val verifyInternalPluginExclusion = tasks.register(\"verifyInternalPluginExclusion\") {")
            appendLine("    group = \"verification\"")
            appendLine(
                "    description = \"CNV-23.2 D3 — pluginManagement excludes education.cccp.* (no internal plugin/marker resolved remotely).\"",
            )
            appendLine("    val settingsFile = rootProject.layout.projectDirectory.file(\"settings.gradle.kts\")")
            appendLine("    doLast {")
            appendLine("        val text = settingsFile.asFile.readText()")
            appendLine("        val start = text.indexOf(\"pluginManagement {\")")
            appendLine("        check(start >= 0) {")
            appendLine(
                "            \"CNV-23.2 D3 — the generated settings.gradle.kts has no pluginManagement block.\"",
            )
            appendLine("        }")
            appendLine("        val tail = text.substring(start)")
            appendLine("        val stop = tail.indexOf(\"dependencyResolutionManagement\")")
            appendLine("        val block = if (stop < 0) tail else tail.substring(0, stop)")
            appendLine("        val lines = block.lines().map { it.trim() }")
            appendLine("        val repositories = lines.count { line ->")
            appendLine("            line.startsWith(\"gradlePluginPortal\") ||")
            appendLine("                line.startsWith(\"mavenCentral\") ||")
            appendLine("                line.startsWith(\"maven(\") ||")
            appendLine("                line.startsWith(\"mavenLocal\")")
            appendLine("        }")
            appendLine("        val exclusions = lines.filter { it.startsWith(\"excludeGroupByRegex(\") }")
            appendLine("        check(exclusions.isNotEmpty()) {")
            appendLine(
                "            \"CNV-23.2 D3 — pluginManagement.repositories has no excludeGroupByRegex: \" +",
            )
            appendLine(
                "                \"an internal plugin marker (education.cccp.build.* / education.cccp.*.gradle.plugin) \" +",
            )
            appendLine("                \"could resolve from a remote repository.\"")
            appendLine("        }")
            appendLine("        check(exclusions.size >= repositories) {")
            appendLine(
                "            \"CNV-23.2 D3 — pluginManagement declares \$repositories repository(ies) but \" +",
            )
            appendLine(
                "                \"only \${exclusions.size} internal-group exclusion(s); every repository must exclude education.cccp.*.\"",
            )
            appendLine("        }")
            appendLine("        check(exclusions.any { it.contains(\"education\") && it.contains(\"cccp\") }) {")
            appendLine(
                "            \"CNV-23.2 D3 — pluginManagement exclusions do not cover the internal group education.cccp.*.\"",
            )
            appendLine("        }")
            appendLine("    }")
            appendLine("}")
            appendLine()
            appendLine(
                "workspaceGuards.configure { dependsOn(verifyNoRemoteInternalResolution, verifyWorkspaceCheckouts, verifyInternalPluginExclusion) }",
            )
            appendLine()
            appendLine("// ── GBL-017 §15.2 — integration: guards, then `:check` in each component build ──")
            appendLine("val workspaceIntegration = tasks.register(\"workspaceIntegration\") {")
            appendLine("    group = \"workspace\"")
            appendLine("    description = \"GBL-017 — checks the affected subgraph from source; never publishes (D8).\"")
            appendLine("    dependsOn(workspaceGuards)")
            appendLine("}")
            appendLine()
            appendLine("listOf(")
            plan.plugins.forEach { appendLine("    \"${it.buildName}\",") }
            appendLine(").forEach { included ->")
            appendLine(
                "    workspaceIntegration.configure { dependsOn(gradle.includedBuild(included).task(\":check\")) }",
            )
            appendLine("}")
            appendLine()
            appendLine("// ── CNV-23.1 D4 — CI build-only assembly: `:assemble` in each included build ──")
            appendLine("// No test/check/kover dependency and no publication: a source compatibility")
            appendLine("// gate, not a re-run of each component's own suites.")
            appendLine("// Every included workspace build is a JVM build (base/java/java-library/")
            appendLine("// java-platform/gradle-plugin) and exposes `:assemble`; a missing task fails")
            appendLine("// loudly rather than silently falling back to `:compileKotlin`/`:classes`.")
            appendLine("val workspaceAssemble = tasks.register(\"workspaceAssemble\") {")
            appendLine("    group = \"workspace\"")
            appendLine(
                "    description = \"CNV-23.1 — build-only source assembly (`:assemble` per included build); never runs tests, checks, kover or publishes.\"",
            )
            appendLine("    dependsOn(workspaceGuards)")
            appendLine("}")
            appendLine()
            appendLine("listOf(")
            plan.includes.forEach { appendLine("    \"${it.buildName}\",") }
            appendLine(").forEach { included ->")
            appendLine(
                "    workspaceAssemble.configure { dependsOn(gradle.includedBuild(included).task(\":assemble\")) }",
            )
            appendLine("}")
        }

    /** `gradle.properties` — the JVM sizing measured in S-428 (default daemon metaspace is too small). */
    fun renderGradleProperties(): String =
        buildString {
            appendLine("# GENERATED by `workspaceComposite` (GBL-017) — DO NOT EDIT.")
            appendLine("# Regenerate: ./gradlew workspaceComposite (always rewritten, never versioned)")
            appendLine("#")
            appendLine("# S-428 measured: configuring the whole workspace (~28 included builds, each")
            appendLine("# compiling its Kotlin build scripts) exceeds the default daemon metaspace")
            appendLine("# (384 MiB) and dies after ~40 min. The umbrella is a throwaway build, so sizing")
            appendLine("# it explicitly is cheaper than fighting the default.")
            appendLine("org.gradle.jvmargs=-Xmx2g -XX:MaxMetaspaceSize=1g -Dfile.encoding=UTF-8")
            appendLine("org.gradle.parallel=true")
        }

    /** `workspace-init.gradle.kts` — the task-graph guard (D8 + CNV-22 D1/D5), applied with `-I`. */
    fun renderInit(): String =
        buildString {
            header(
                "workspace-init.gradle.kts",
                "GBL-017 D8 — no publication in integration mode (a task-graph guard, not a log filter).",
            )
            appendLine("val workspaceMode = providers.gradleProperty(\"workspace.mode\").getOrElse(\"integration\")")
            appendLine()
            appendLine("require(workspaceMode in setOf(\"integration\", \"release\", \"artifact\")) {")
            appendLine(
                "    \"Unknown workspace mode '\$workspaceMode'. Expected integration, release or artifact \" +",
            )
            appendLine("        \"(-Pworkspace.mode, GBL-017 D7).\"")
            appendLine("}")
            appendLine()
            appendLine("val workspaceProfile = providers.gradleProperty(\"workspace.profile\")")
            appendLine("    .orElse(providers.environmentVariable(\"WORKSPACE_PROFILE\"))")
            appendLine("    .getOrElse(if (workspaceMode == \"release\") \"release\" else \"local\")")
            appendLine("require(workspaceProfile in setOf(\"local\", \"ci\", \"release\")) {")
            appendLine(
                "    \"Unknown workspace profile '\$workspaceProfile'. Expected local, ci or release \" +",
            )
            appendLine("        \"(-Pworkspace.profile=local|ci|release, CNV-22 D1).\"")
            appendLine("}")
            appendLine()
            appendLine("val buildConventions = providers.gradleProperty(\"build.conventions\").getOrElse(\"release\")")
            appendLine("require(buildConventions == \"release\" || buildConventions == \"source\") {")
            appendLine(
                "    \"Unknown build.conventions '\$buildConventions'. Expected 'release' or 'source'.\"",
            )
            appendLine("}")
            appendLine("if (buildConventions == \"source\") {")
            appendLine("    require(workspaceProfile in setOf(\"local\", \"ci\")) {")
            appendLine(
                "        \"build.conventions=source is forbidden in workspace.profile=\$workspaceProfile \" +",
            )
            appendLine("            \"(CNV-22 D5): release consumes published artefacts only.\"")
            appendLine("    }")
            appendLine("    val isCi = providers.environmentVariable(\"CI\").getOrElse(\"false\") == \"true\"")
            appendLine("    require(!isCi || workspaceProfile == \"ci\") {")
            appendLine(
                "        \"build.conventions=source is forbidden in CI unless workspace.profile=ci \" +",
            )
            appendLine("            \"(CNV-22 D5): the source CI workflow must select the ci profile explicitly.\"")
            appendLine("    }")
            appendLine("}")
            appendLine()
            appendLine("if (workspaceMode == \"integration\" || workspaceProfile != \"release\") {")
            // Included-build tasks are not all in the root graph: the command line is the
            // second, deterministic door (a task name cannot hide from startParameter).
            appendLine("    val requested = gradle.startParameter.taskNames")
            appendLine("    val requestedPublishing = requested.filter { it.substringAfterLast(':').startsWith(\"publish\") }")
            appendLine("    require(requestedPublishing.isEmpty()) {")
            appendLine(
                "        \"GBL-017 D8 / CNV-22 D5 — publication is forbidden in workspace.profile=\$workspaceProfile \" +",
            )
            appendLine("            \"workspace.mode=\$workspaceMode: \$requestedPublishing. \" +")
            appendLine(
                "            \"Pass -Pworkspace.profile=release -Pworkspace.mode=release to publish from a train.\"",
            )
            appendLine("    }")
            appendLine("    gradle.taskGraph.whenReady {")
            appendLine("        val forbidden = allTasks.filter { it.name.startsWith(\"publish\") }")
            appendLine("        if (forbidden.isNotEmpty()) {")
            appendLine("            throw org.gradle.api.GradleException(")
            appendLine(
                "                \"GBL-017 D8 / CNV-22 D5 — publication is forbidden in \" +",
            )
            appendLine("                    \"workspace.profile=\$workspaceProfile workspace.mode=\$workspaceMode: \" +")
            appendLine("                    forbidden.joinToString { it.path } +")
            appendLine("                    \". A session never publishes; only a train does (D12). \" +")
            appendLine(
                "                    \"Drop -I workspace-init.gradle.kts (or pass -Pworkspace.profile=release \" +",
            )
            appendLine("                    \"-Pworkspace.mode=release) to publish.\",")
            appendLine("            )")
            appendLine("        }")
            appendLine("    }")
            appendLine("}")
        }

    private fun StringBuilder.header(fileName: String, detail: String) {
        appendLine(RULE)
        appendLine("// GENERATED by `workspaceComposite` (GBL-017 D4) — DO NOT EDIT.")
        appendLine("// Regenerate: ./gradlew workspaceComposite  (always rewritten, never versioned)")
        appendLine("// $detail")
        appendLine("// $fileName")
        appendLine(RULE)
    }

    private fun slash(file: File): String = file.absolutePath.replace('\\', '/')

    private fun escape(text: String): String = text.replace("\\", "\\\\").replace("\"", "\\\"")
}
