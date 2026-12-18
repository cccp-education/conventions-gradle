package build

import io.cucumber.java8.En
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import java.io.File

/**
 * CNV-20 US-2 — the published-POM guard seen from the outside: a generated POM
 * (real publication, fixture BOM) is validated by the convention task.
 */
class PublishedPomGuardSteps : En {
    private lateinit var testProjectDir: File
    private lateinit var buildResult: BuildResult
    private var expectedBomVersion: String = "9.9.9"
    private var expectedPluginId: String? = null

    init {
        Given("a project publishes a POM importing the fixture BOM") {
            testProjectDir = createTempDir("published-pom-guard-")
            testProjectDir.resolve("settings.gradle.kts").writeText("rootProject.name = \"demo-plugin\"")
            testProjectDir.resolve("build.gradle.kts").writeText(
                """
                plugins {
                    id("java-library")
                    id("education.cccp.build.publishing")
                }

                group = "com.example"
                version = "1.2.3"

                dependencies {
                    implementation(platform("com.example:fake-bom:9.9.9"))
                }

                publishing {
                    publications {
                        register("maven", org.gradle.api.publish.maven.MavenPublication::class.java) {
                            from(components["java"])
                        }
                    }
                }

                publishingConventions {
                    publishedPomGroupId = "com.example"
                    publishedPomArtifactId = "demo-plugin"
                    publishedPomVersion = "1.2.3"
                    publishedPomBomGroupId = "com.example"
                    publishedPomBomArtifactId = "fake-bom"
                }
                """.trimIndent(),
            )
        }

        And("the published POM guard expects the fixture BOM version {string}") { version: String ->
            expectedBomVersion = version
        }

        And("the published POM guard expects plugin id {string}") { pluginId: String ->
            expectedPluginId = pluginId
        }

        When("I run the published POM guard") {
            configureGuard()
            buildResult = runner().build()
        }

        When("I run the published POM guard expecting failure") {
            configureGuard()
            buildResult = runner().buildAndFail()
        }

        Then("the published POM guard succeeds") {
            assert(buildResult.output.contains("PUBLISHED POM OK")) {
                "Expected the published POM guard to succeed\n${buildResult.output}"
            }
        }

        Then("the published POM guard fails naming {string}") { rule: String ->
            assert(buildResult.output.contains(rule)) {
                "Expected the failure to name $rule\n${buildResult.output}"
            }
        }
    }

    private fun configureGuard() {
        val pluginIdLine =
            expectedPluginId?.let { "publishedPomPluginId = \"$it\"\n" } ?: ""
        testProjectDir.resolve("build.gradle.kts").appendText(
            """

            publishingConventions {
                publishedPomBomVersion = "$expectedBomVersion"
                $pluginIdLine
            }
            """.trimIndent(),
        )
    }

    private fun runner(): GradleRunner =
        GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withArguments("verifyPublishedPom")
            .withPluginClasspath()

    private fun createTempDir(prefix: String): File {
        val dir = File.createTempFile(prefix, "")
        dir.delete()
        dir.mkdir()
        dir.deleteOnExit()
        return dir
    }
}
