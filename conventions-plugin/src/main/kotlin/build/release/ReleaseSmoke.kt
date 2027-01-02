package build.release

/**
 * GBL-031 (US-6) — **release smoke**: what a consumer actually receives.
 *
 * A served artefact that answers 200 (propagation), matches its checksum
 * (US-3) and is signed (US-4) can still be *unusable*: a malformed POM, a
 * missing parent, a coordinate that only `mavenLocal` can resolve. The smoke
 * therefore resolves every locked coordinate in a **throw-away consumer whose
 * only repository is Maven Central** and compares the resolved versions to the
 * lock. It is the usage property (P5) at the resolution level; a component-level
 * smoke on the served version stays a component session.
 *
 * Pure: the scripts are generated here, the build runs in a separate JVM.
 */
object ReleaseSmoke {

    data class Expectation(val alias: String, val coordinate: String) {
        val module: String get() = coordinate.substringBeforeLast(':')
        val version: String get() = coordinate.substringAfterLast(':')
    }

    /** A consumer with Central only: `mavenLocal` would mask a Central failure. */
    fun settingsScript(): String =
        """
        dependencyResolutionManagement {
            repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
            repositories {
                mavenCentral()
                gradlePluginPortal()
            }
        }
        rootProject.name = "release-smoke"
        """.trimIndent() + "\n"

    /**
     * One configuration per layer is unnecessary: a single `served`
     * configuration with every coordinate is enough, resolved non-transitively
     * (the artefact and its POM, not the whole graph).
     */
    fun buildScript(coordinates: List<String>): String =
        buildString {
            appendLine("plugins { base }")
            appendLine()
            appendLine("configurations {")
            appendLine("    create(\"served\") {")
            appendLine("        isCanBeConsumed = false")
            appendLine("        isTransitive = false")
            appendLine("    }")
            appendLine("}")
            appendLine()
            appendLine("dependencies {")
            coordinates.sorted().forEach { coordinate ->
                appendLine("    \"served\"(\"$coordinate\")")
            }
            appendLine("}")
            appendLine()
            appendLine("val resolveServed by tasks.registering {")
            appendLine("    val served = configurations.getByName(\"served\")")
            appendLine("    val report = layout.projectDirectory.file(\"served.txt\")")
            appendLine("    doLast {")
            appendLine("        val ids = served.incoming.resolutionResult.allComponents")
            appendLine("            .mapNotNull { it.moduleVersion }")
            appendLine("            .map { \"\${it.group}:\${it.name}=\${it.version}\" }")
            appendLine("            .sorted()")
            appendLine("        report.asFile.writeText(ids.joinToString(\"\\n\") + \"\\n\")")
            appendLine("        ids.forEach { println(\"RESOLVED \$it\") }")
            appendLine("    }")
            appendLine("}")
        }

    /** `group:name=version` lines → `group:name → version`. */
    fun parseReport(text: String): Map<String, String> =
        text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it.contains('=') }
            .associate { line ->
                val module = line.substringBefore('=')
                val version = line.substringAfter('=')
                module to version
            }

    /**
     * Every locked coordinate must resolve from Central **at the locked
     * version**; a missing module and a drifted version are both findings.
     */
    fun verdict(
        expectations: List<Expectation>,
        resolved: Map<String, String>,
    ): List<String> {
        val findings = mutableListOf<String>()
        expectations.forEach { expectation ->
            val version = resolved[expectation.module]
            when {
                version == null ->
                    findings += "${expectation.alias}: ${expectation.module} did not resolve from Central"
                !version.equals(expectation.version, ignoreCase = true) ->
                    findings +=
                        "${expectation.alias}: ${expectation.module} resolved $version, lock says ${expectation.version}"
            }
        }
        return findings.sorted()
    }
}
