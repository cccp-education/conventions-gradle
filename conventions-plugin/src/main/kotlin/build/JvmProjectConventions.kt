package build

import org.gradle.api.Action
import org.gradle.api.JavaVersion
import org.gradle.api.Project
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

/**
 * JVM project configuration shared by the convention plugins.
 *
 * Factorised at the **second** consumer (amendement pilote S-195):
 * [GradlePluginConventionsPlugin] (a published plugin project) and
 * [LibraryConventionsPlugin] (an N0 library) configure Java 25, Kotlin, the
 * repositories, the test tasks and the test dependencies identically. Keeping
 * one implementation is what makes the two conventions provably consistent.
 *
 * The object only configures an already-applied project: it never applies a
 * plugin itself, so each caller keeps control of its plugin set
 * (`java-gradle-plugin` vs `java-library`).
 */
internal object JvmProjectConventions {

    fun configureJava(project: Project) {
        val java = project.extensions.getByType(JavaPluginExtension::class.java)
        java.sourceCompatibility = JavaVersion.VERSION_25
        java.targetCompatibility = JavaVersion.VERSION_25
        java.withSourcesJar()
        java.withJavadocJar()
    }

    fun configureKotlin(project: Project) {
        val kotlinExt = project.extensions.getByType(KotlinJvmProjectExtension::class.java)
        kotlinExt.jvmToolchain(25)
    }

    fun configureRepositories(project: Project) {
        project.repositories.mavenLocal()
        project.repositories.mavenCentral()
        project.repositories.gradlePluginPortal()
        // CNV-17 — JitPack is the single publication channel: project-level
        // repositories override `dependencyResolutionManagement` (Gradle
        // PREFER_PROJECT), so JitPack must be declared here for every consumer.
        project.repositories.maven {
            it.name = "JitPack"
            it.setUrl("https://jitpack.io")
        }
    }

    /**
     * Build cache is opt-in through `gradle.properties` (`org.gradle.caching=true`).
     *
     * The historical approach mutated the Gradle start parameter
     * (`isBuildCacheEnabled = true`), which was verified compatible with the
     * configuration cache but is **forbidden once Isolated Projects is
     * enabled**: "The start parameter cannot be mutated after settings have been
     * evaluated". Since the workspace now enables Isolated Projects, the
     * convention no longer forces the flag; a build that does not opt in gets an
     * informative diagnostic instead.
     */
    fun configureBuildCache(project: Project) {
        if (!project.gradle.startParameter.isBuildCacheEnabled) {
            project.logger.info(
                "Build cache is not enabled; add `org.gradle.caching=true` to gradle.properties " +
                    "(the convention no longer mutates the start parameter, which Isolated Projects forbids).",
            )
        }
    }

    /**
     * @param options a **lazy** snapshot supplier, evaluated when each `Test`
     *   task is realised. The extension DSL block runs after `apply()`, so an
     *   eager read would ignore every override.
     */
    fun configureTestTasks(project: Project, options: () -> TestTaskOptions) {
        project.tasks.withType(Test::class.java).configureEach(
            Action { test ->
                val effective = options()
                test.useJUnitPlatform()
                test.testLogging(
                    Action { logging ->
                        logging.events = setOf(
                            TestLogEvent.PASSED,
                            TestLogEvent.SKIPPED,
                            TestLogEvent.FAILED
                        )
                        logging.showStandardStreams = true
                        // CNV-19.5b — the workspace standard: full stack traces
                        // on failure, so a consumer no longer hand-rolls it.
                        logging.exceptionFormat = TestExceptionFormat.FULL
                    }
                )
                if (effective.enableDynamicAgentLoading) {
                    test.jvmArgs("-XX:+EnableDynamicAgentLoading")
                }
                effective.maxHeapSize?.let { heap ->
                    test.maxHeapSize = heap
                }
                if (effective.parallelExecution) {
                    test.systemProperty("junit.jupiter.execution.parallel.enabled", "true")
                }
            }
        )
    }

    /**
     * CNV-21 — shared Gradle TestKit home, outside `build/` so the nested
     * builds survive per-job cleanup and can be restored from the CI cache.
     *
     * The default (`build/tmp/<task>/work/.gradle-test-kit`) is recreated for
     * every task/shard and re-resolves the full plugin classpath per nested
     * build. One shared `~/.gradle-testkit` per worker JVM replaces the
     * hand-rolled blocks in document/bakery with a frozen convention.
     */
    fun configureTestKitHome(project: Project) {
        val testKitHome = java.io.File(System.getProperty("user.home"), ".gradle-testkit")
        testKitHome.mkdirs()
        val properties = java.io.File(testKitHome, "gradle.properties")
        if (!properties.exists()) {
            properties.writeText("org.gradle.jvmargs=-Xmx1g -XX:MaxMetaspaceSize=512m\n")
        }
        project.tasks.withType(Test::class.java).configureEach(
            Action { test ->
                test.systemProperty("org.gradle.testkit.dir", testKitHome.absolutePath)
            }
        )
    }

    /** CNV-7.2 — centralises the JUnit test deps + platform BOM (kills the 6.0.3 bug). */
    fun configureTestDependencies(project: Project) {
        project.afterEvaluate {
            TestDependencies.addPlatformBom(project, "testImplementation")
            TestDependencies.addPlatformBom(project, "testRuntimeOnly")
            TestDependencies.addJunitDeps(project, "testImplementation", "testRuntimeOnly")
        }
    }

    fun registerGuards(project: Project) {
        GradleWrapperVerification.register(project)
        AdoptionAuditTask.register(project)
    }
}
