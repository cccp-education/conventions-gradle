package build

import build.publishing.PrintNextVersionTask
import build.publishing.PrintSurfaceTask
import build.publishing.VerifyPublishedPinTask
import build.publishing.VerifyPublishedPomTask
import org.gradle.api.Action
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPom
import org.gradle.api.publish.maven.MavenPomDeveloperSpec
import org.gradle.api.publish.maven.MavenPomLicenseSpec
import org.gradle.api.publish.maven.MavenPomScm
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.api.publish.maven.tasks.PublishToMavenRepository
import org.gradle.plugin.devel.GradlePluginDevelopmentExtension
import org.gradle.plugins.signing.SigningExtension
import org.gradle.api.publish.maven.MavenPomDistributionManagement
import org.gradle.api.publish.maven.MavenPomRelocation
import javax.inject.Inject

open class PublishingConventionsExtension @Inject constructor() {
    var publicationType: String = "PLUGIN"
    var relocationGroupId: String? = null
    var relocationArtifactId: String? = null

    /**
     * POM identity overrides. `null` (default) keeps the cccp defaults
     * (Apache-2.0 + cccp-education), so existing consumers are unchanged.
     * A non-cccp consumer sets these to publish under its own licence and
     * developer (CNV-13 — proprietary payment-scaffold providers).
     */
    var licenseName: String? = null
    var licenseUrl: String? = null
    var developerId: String? = null
    var developerName: String? = null
    var developerEmail: String? = null

    /** Explicit POM url override (highest precedence over gradlePlugin.website). */
    var website: String? = null

    /** Explicit SCM url override (highest precedence over gradlePlugin.vcsUrl). */
    var vcsUrl: String? = null

    /**
     * POM project name. `null` (default) preserves the historic behaviour:
     * the consumer keeps its own `pom.name` (or Gradle's default). Set it to
     * remove the per-module `publishing { pom { name.set(...) } }` block
     * (CNV-14.4).
     */
    var pomName: String? = null

    /** POM project description, same additive policy as [pomName]. */
    var pomDescription: String? = null

    /**
     * When `true`, creates a `maven` publication from the `java` components if
     * the consumer declared none. Default `false` (backward compatible).
     *
     * CNV-15.1 — this removes the last duplicated block of the N0 contract
     * modules (`publishing { publications { create<MavenPublication>("maven") {
     * from(components["java"]) } } }`).
     */
    var createMavenPublication: Boolean = false

    /**
     * CNV-20 US-1 — the published artefact this build pins, and the version the
     * catalogue currently publishes. Both `null` (default) means no guard: the
     * task exists only for consumers that opt in. `publishedPinExpectedVersion`
     * must be injected by the consumer (catalogue or property), never read from a
     * neighbour repository.
     */
    var publishedPinArtifact: String? = null

    var publishedPinExpectedVersion: String? = null

    /** Plugin id whose `version "x"` literal must match, when the build declares it. */
    var publishedPinPluginId: String? = null

    /** Files scanned for stale literals (relative to the project directory). */
    var publishedPinFiles: List<String> =
        listOf("build.gradle.kts", "settings.gradle.kts", "gradle.properties", "gradle/libs.versions.toml")

    /** CNV-20 US-3 — alias of `[versions]` whose next patch is printed by `printNextVersion`. */
    var nextVersionAlias: String? = null

    var versionCatalogue: String = "gradle/libs.versions.toml"

    /**
     * CNV-20 US-2 — the coordinates this build publishes. All three and
     * [publishedPomBomVersion] must be set together to enable `verifyPublishedPom`;
     * everything `null` (default) means no guard.
     */
    var publishedPomGroupId: String? = null

    var publishedPomArtifactId: String? = null

    /** Expected published version — inject it (catalogue/property), never hardcode twice. */
    var publishedPomVersion: String? = null

    /** BOM whose import `dependencyManagement` must declare (defaults to the workspace BOM). */
    var publishedPomBomGroupId: String = "education.cccp"

    var publishedPomBomArtifactId: String = "workspace-bom"

    /** Expected BOM version — injected by the consumer (catalogue/property). */
    var publishedPomBomVersion: String? = null

    /**
     * When set, a plugin marker (`<id>` / `<id>.gradle.plugin`) must exist and
     * point back at the artefact at the expected version. `null` (default) skips
     * the marker rule (N0 contract libraries).
     */
    var publishedPomPluginId: String? = null

    /**
     * Issue #5 — a Gradle plugin that deliberately keeps the workspace BOM out of
     * its published POM (build-time only, to avoid forcing a Kotlin line on the
     * consumer buildscript classpath) sets this to `false`. Coordinates and
     * marker are still verified; only the BOM-import rule is skipped.
     */
    var publishedPomRequireBomImport: Boolean = true
}

class PublishingConventionsPlugin : Plugin<Project> {

    override fun apply(project: Project) {
        project.pluginManager.apply("maven-publish")

        val extension = project.extensions.create(
            "publishingConventions",
            PublishingConventionsExtension::class.java
        )

        ChannelVerificationTask.register(project)
        WorkspaceBomUpgradeCheckTask.register(project)
        WorkspaceBomPropagateTask.register(project)
        build.workspace.CentralPortalCentralizationVerification.register(project)
        guardCentralOnlyTasks(project)

        project.afterEvaluate {
            configurePublishing(project, extension)
            configureSigning(project)
            build.publishing.SurfaceTaskRegistrar.register(project)
            configurePublishedPin(project, extension)
            configurePublishedPom(project, extension)
        }
    }

    /**
     * CNV-20 US-2 — opt-in: `verifyPublishedPom` reads the POMs Gradle is about to
     * publish (wired to every `GenerateMavenPom`), asserts the coordinates, the
     * workspace BOM import and (when a plugin id is declared) the marker. No data,
     * no task: a consumer that does not opt in is unchanged.
     */
    private fun configurePublishedPom(
        project: Project,
        extension: PublishingConventionsExtension,
    ) {
        val groupId = extension.publishedPomGroupId
        val artifactId = extension.publishedPomArtifactId
        val version = extension.publishedPomVersion
        val bomVersion = extension.publishedPomBomVersion
        if (groupId == null && artifactId == null && version == null && bomVersion == null) return
        if (groupId == null || artifactId == null || version == null) {
            error(
                "publishingConventions: publishedPomGroupId, publishedPomArtifactId and " +
                    "publishedPomVersion must be set together (CNV-20)",
            )
        }
        if (bomVersion == null) {
            error(
                "publishingConventions: publishedPomBomVersion must be injected to verify the " +
                    "workspace BOM import (CNV-20)",
            )
        }

        val verify =
            project.tasks.register("verifyPublishedPom", VerifyPublishedPomTask::class.java) { task ->
                task.group = "verification"
                task.description =
                    "CNV-20 — published POM carries $groupId:$artifactId:$version, imports " +
                        "${extension.publishedPomBomGroupId}:${extension.publishedPomBomArtifactId}:$bomVersion" +
                        (extension.publishedPomPluginId?.let { ", marker $it" } ?: "")
                task.groupId.set(groupId)
                task.artifactId.set(artifactId)
                task.version.set(version)
                task.bomGroupId.set(extension.publishedPomBomGroupId)
                task.bomArtifactId.set(extension.publishedPomBomArtifactId)
                task.bomVersion.set(bomVersion)
                task.requireBomImport.set(extension.publishedPomRequireBomImport)
                val generatedPoms = project.tasks.withType(org.gradle.api.publish.maven.tasks.GenerateMavenPom::class.java)
                task.dependsOn(generatedPoms)
                task.poms.from(generatedPoms)
                extension.publishedPomPluginId?.let { id -> task.pluginId.set(id) }
            }
        project.tasks.matching { it.name == "check" }.configureEach { checkTask ->
            checkTask.dependsOn(verify)
        }
    }

    /**
     * CNV-20 US-1/US-3 — opt-in: `verifyPublishedPin` (no stale literal for the
     * declared artefact) and `printNextVersion` (read-only next patch + literals
     * to touch). No data, no task: a consumer that does not opt in is unchanged.
     */
    private fun configurePublishedPin(
        project: Project,
        extension: PublishingConventionsExtension,
    ) {
        val artifact = extension.publishedPinArtifact
        val expected = extension.publishedPinExpectedVersion
        if (artifact != null && expected != null) {
            val verify =
                project.tasks.register("verifyPublishedPin", VerifyPublishedPinTask::class.java) { task ->
                    task.group = "verification"
                    task.description =
                        "CNV-20 — no stale literal version for '$artifact' (expected $expected)"
                    task.sources.from(extension.publishedPinFiles.map { project.file(it) })
                    task.artifact.set(artifact)
                    task.expectedVersion.set(expected)
                    extension.publishedPinPluginId?.let { id -> task.pluginId.set(id) }
                }
            project.tasks.matching { it.name == "check" }.configureEach { checkTask ->
                checkTask.dependsOn(verify)
            }
        } else if (artifact != null || expected != null) {
            error(
                "publishingConventions: publishedPinArtifact and publishedPinExpectedVersion " +
                    "must be set together (CNV-20)",
            )
        }

        val alias = extension.nextVersionAlias
        if (alias != null) {
            project.tasks.register("printNextVersion", PrintNextVersionTask::class.java) { task ->
                task.group = "help"
                task.description = "CNV-20 — next patch of '$alias' and the build literals to update"
                task.catalogue.set(project.layout.projectDirectory.file(extension.versionCatalogue))
                task.alias.set(alias)
                task.sources.from(extension.publishedPinFiles.map { project.file(it) })
                extension.publishedPinArtifact?.let { name -> task.artifact.set(name) }
                extension.publishedPinPluginId?.let { id -> task.pluginId.set(id) }
            }
        }
    }

    private fun configurePublishing(project: Project, extension: PublishingConventionsExtension) {
        val publishing = project.extensions.getByType(PublishingExtension::class.java)

        if (extension.createMavenPublication) {
            val existing = publishing.publications.withType(MavenPublication::class.java)
            if (existing.isEmpty()) {
                val javaComponent = project.components.findByName("java")
                if (javaComponent != null) {
                    publishing.publications.create("maven", MavenPublication::class.java) { publication ->
                        publication.from(javaComponent)
                    }
                }
            }
        }

        publishing.publications.withType(MavenPublication::class.java).configureEach(
            Action { publication ->
                configurePom(project, extension, publication)
            }
        )

        // Sonatype 130791 — refuse to publish a POM whose url/scm is the bare
        // organization root or a non-existent personal path. Runs at publish
        // time only (no impact on `check`/build).
        val website = resolveWebsite(project, extension)
        val vcsUrl = resolveVcsUrl(project, extension)
        if (PomMetadataHygiene.isInvalid(website) || PomMetadataHygiene.isInvalid(vcsUrl)) {
            project.tasks.withType(PublishToMavenRepository::class.java).configureEach(
                Action { task ->
                    task.doFirst {
                        throw GradleException(
                            "POM url/scm ($website / $vcsUrl) is not a repository. Set " +
                                "publishingConventions { website = ...; vcsUrl = ... } to the exact " +
                                "GitHub repository (Sonatype 130791)."
                        )
                    }
                }
            )
        }
    }

    /**
     * GBL-014 — a Central-only task must never run on the `jitpack` channel.
     * The guard is attached lazily to every task; it only triggers for the
     * Central-only names (`publishPlugins`, nmcp aggregation).
     */
    private fun guardCentralOnlyTasks(project: Project) {
        val channel = PublicationChannel.parse(
            project.findProperty(PublicationChannel.PROPERTY)?.toString(),
        )
        project.tasks.configureEach { task ->
            PublishChannelGuard.violation(channel, task.name)?.let { message ->
                task.doFirst { throw GradleException(message) }
            }
        }
    }

    private fun configurePom(project: Project, extension: PublishingConventionsExtension, publication: MavenPublication) {
        val website = resolveWebsite(project, extension)
        val vcsUrl = resolveVcsUrl(project, extension)
        val identity = PublishingIdentity.resolve(
            licenseName = extension.licenseName,
            licenseUrl = extension.licenseUrl,
            developerId = extension.developerId,
            developerName = extension.developerName,
            developerEmail = extension.developerEmail,
        )

        publication.pom(
            Action { pom: MavenPom ->
                pom.url.set(website)
                extension.pomName?.takeIf { it.isNotBlank() }?.let { name ->
                    pom.name.set(name.trim())
                }
                extension.pomDescription?.takeIf { it.isNotBlank() }?.let { description ->
                    pom.description.set(description.trim())
                }

                pom.developers(
                    Action { devs: MavenPomDeveloperSpec ->
                        devs.developer(
                            Action { dev ->
                                dev.id.set(identity.developerId)
                                dev.name.set(identity.developerName)
                                dev.email.set(identity.developerEmail)
                            }
                        )
                    }
                )

                pom.scm(
                    Action { scm: MavenPomScm ->
                        val cleanUrl = vcsUrl.removePrefix("https://").removeSuffix(".git")
                        scm.connection.set("scm:git:git://$cleanUrl.git")
                        scm.developerConnection.set("scm:git:ssh://$cleanUrl.git")
                        scm.url.set(vcsUrl)
                    }
                )

                pom.licenses(
                    Action { lic: MavenPomLicenseSpec ->
                        lic.license(
                            Action { license ->
                                license.name.set(identity.licenseName)
                                license.url.set(identity.licenseUrl)
                            }
                        )
                    }
                )

                val relGroupId = extension.relocationGroupId
                val relArtifactId = extension.relocationArtifactId
                if (relGroupId != null || relArtifactId != null) {
                    pom.distributionManagement(
                        Action { dm: MavenPomDistributionManagement ->
                            dm.relocation(
                                Action { r: MavenPomRelocation ->
                                    relGroupId?.let { r.groupId.set(it) }
                                    relArtifactId?.let { r.artifactId.set(it) }
                                }
                            )
                        }
                    )
                }
            }
        )
    }

    private fun configureSigning(project: Project) {
        if (shouldSign(project)) {
            project.pluginManager.apply("signing")
            val publishing = project.extensions.getByType(PublishingExtension::class.java)
            val signing = project.extensions.getByType(SigningExtension::class.java)
            signing.useGpgCmd()

            signing.setRequired { shouldSign(project) }

            if (publishing.publications.isNotEmpty()) {
                signing.sign(publishing.publications)
            }
        }
    }

    private fun shouldSign(project: Project): Boolean =
        SigningPolicy.shouldSign(
            isCi = System.getenv(SigningPolicy.CI_ENV_VAR) == "true",
            isPublishing = System.getenv(SigningPolicy.PUBLISH_ENV_VAR) == "true",
            version = project.version.toString()
        )

    private fun resolveWebsite(project: Project, extension: PublishingConventionsExtension): String {
        extension.website?.takeIf { it.isNotBlank() }?.let { return it }
        if (extension.publicationType == "PLUGIN") {
            try {
                val gradlePlugin = project.extensions.getByType(GradlePluginDevelopmentExtension::class.java)
                if (gradlePlugin.website.isPresent) {
                    return gradlePlugin.website.get()
                }
            } catch (_: Exception) {
            }
        }
        return "https://github.com/cccp-education"
    }

    private fun resolveVcsUrl(project: Project, extension: PublishingConventionsExtension): String {
        extension.vcsUrl?.takeIf { it.isNotBlank() }?.let { return it }
        if (extension.publicationType == "PLUGIN") {
            try {
                val gradlePlugin = project.extensions.getByType(GradlePluginDevelopmentExtension::class.java)
                if (gradlePlugin.vcsUrl.isPresent) {
                    return gradlePlugin.vcsUrl.get()
                }
            } catch (_: Exception) {
            }
        }
        return "https://github.com/cccp-education"
    }
}

private const val SURFACE_PRINT_TASK = "printSurface"
private const val SURFACE_GROUP = "surface"
