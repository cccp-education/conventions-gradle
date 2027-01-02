package build.sources

import build.catalogue.GenerateCentralCatalogueTask
import build.catalogue.VerifyBomChannelTask
import build.catalogue.VerifyCatalogueChannelsTask
import build.workspace.GenerateWorkspaceAffectedTask
import build.workspace.GenerateWorkspaceCompositeTask
import build.workspace.GenerateWorkspaceLockTask
import build.workspace.GenerateWorkspaceTrainPlanTask
import build.workspace.MaterializeWorkspaceSourcesTask
import build.workspace.AwaitPropagationTask
import build.workspace.BumpVersionsTask
import build.workspace.NextVersionTask
import build.workspace.ProposeTrainTask
import build.workspace.VerifyVersionPinnedTask
import build.workspace.PrepareWorkspaceVerifyTask
import build.workspace.WriteWorkspaceLoopReportTask
import build.workspace.VerifyBumpMatchesSurfaceTask
import build.workspace.VerifyTagCommitIdentityTask
import build.workspace.VerifyTrainLockTask
import build.workspace.LocalTrainGuard
import build.workspace.WorkspaceProfile
import build.workspace.WorkspaceTrainLocalTask
import build.publishing.GenerateWorkspaceSurfacesTask
import build.publishing.WorkspaceSurfaces
import build.workspace.WorkspaceProfileResolver
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.TaskProvider

/**
 * GBL-017 — the **workspace-authority** convention (applied by `workspace-bom`).
 *
 * It carries every piece of build logic the authority needs, so the component never
 * needs a `buildSrc` (pilot directive, S-428) and the logic is versioned, published
 * and tested once (GBL-018: logic in N0, data at the component):
 *
 *  * `verifySourceManifest` / `verifySourceRefsPinned` — provenance guards (US-1);
 *  * `generateCentralCatalogue` — the Central projection of the catalogue;
 *  * `verifyCatalogueChannels` — catalogue drift + coordinate mixing (both channels);
 *  * `verifyBomChannel` — the generated BOM POM carries only its channel;
 *  * `workspaceComposite` — **generates** the composite umbrella (US-2) from
 *    `sources.yml` + the working-tree catalogue; a producer, never in `check`;
 *  * `workspaceMaterializeSources` — **materializes** the `sources.yml` repositories
 *    into the repository-local cache and writes the run lock (CNV-22.2).
 *
 * The channel is the GBL-014 build property (`-Pchannel`, default `central`).
 */
open class SourcesConventionsPlugin : Plugin<Project> {

    override fun apply(project: Project) {
        // `check` is the wiring point; `base` provides it (idempotent).
        project.pluginManager.apply("base")

        val extension =
            project.extensions.create("sourcesConventions", SourcesConventionsExtension::class.java)

        // GBL-014 — the publication channel is a build property, never a branch.
        val channel = project.providers.gradleProperty("channel").getOrElse("central")
        require(channel == "central" || channel == "jitpack") {
            "Unknown publication channel '$channel'. Expected 'central' or 'jitpack' (-Pchannel)."
        }

        // CNV-22.1 — the workspace profile is a build property; unknown values,
        // source conventions in release and release mode in source profiles fail
        // before any task graph is built.
        val profile = WorkspaceProfileResolver.requireValid(project.providers)

        project.afterEvaluate {
            val manifest = project.layout.projectDirectory.file(extension.manifest)
            val catalogue = project.layout.projectDirectory.file(extension.catalogue)
            val lock = project.layout.projectDirectory.file(extension.lock)

            val verifyManifest =
                project.tasks.register(VERIFY_MANIFEST_TASK, VerifySourceManifestTask::class.java) { task ->
                    task.group = VERIFICATION_GROUP
                    task.description =
                        "GBL-017 — sources.yml is a valid provenance manifest and matches the version catalogue"
                    task.manifest.set(manifest)
                    task.catalogue.set(catalogue)
                }

            val verifyPinned =
                project.tasks.register(VERIFY_PINNED_TASK, VerifySourceRefsPinnedTask::class.java) { task ->
                    task.group = VERIFICATION_GROUP
                    task.description =
                        "GBL-017 — sources.lock.yml refs are pinned (SHA or tag), never a branch"
                    task.lock.set(lock)
                    task.manifest.set(manifest)
                }

            project.tasks.matching { it.name == "check" }.configureEach { checkTask ->
                checkTask.dependsOn(verifyManifest, verifyPinned)
            }

            configureCatalogue(project, extension, channel)
            val materializeSources = configureMaterialization(project, extension)
            configureLockRefresh(project, extension)
            configureComposite(project, extension, profile, materializeSources)
            configureProducts(project, extension)
            configureVerify(project, extension)
            configureAwaitPropagation(project, extension)
            configureChecksums(project, extension)
            configureVersions(project, extension)
            build.publishing.SurfaceTaskRegistrar.register(project)
        }
    }

    /** GBL-014-3 — the channel projection of the catalogue and its guards. */
    private fun configureCatalogue(
        project: Project,
        extension: SourcesConventionsExtension,
        channel: String,
    ) {
        val jitpack = project.layout.projectDirectory.file(extension.jitpackCatalogue)
        val central = project.layout.projectDirectory.file(extension.centralCatalogue)

        project.tasks.register(GENERATE_CATALOGUE_TASK, GenerateCentralCatalogueTask::class.java) { task ->
            task.group = CATALOGUE_GROUP
            task.description = "GBL-014-3 — projects the Central version catalog from the JitPack catalogue"
            task.jitpackCatalogue.set(jitpack)
            task.centralCatalogue.set(central)
        }

        val verifyChannels =
            project.tasks.register(VERIFY_CHANNELS_TASK, VerifyCatalogueChannelsTask::class.java) { task ->
                task.group = VERIFICATION_GROUP
                task.description =
                    "GBL-014-3 — checks catalogue drift and forbids coordinate mixing between channels"
                task.jitpackCatalogue.set(jitpack)
                task.centralCatalogue.set(central)
            }

        project.tasks.matching { it.name == "check" }.configureEach { it.dependsOn(verifyChannels) }

        // GBL-014-3b — only meaningful where a BOM POM is produced (`maven-publish`).
        if (project.tasks.names.contains(POM_TASK)) {
            val verifyBom =
                project.tasks.register(VERIFY_BOM_TASK, VerifyBomChannelTask::class.java) { task ->
                    task.group = VERIFICATION_GROUP
                    task.description =
                        "GBL-014-3b — the generated BOM POM must only contain the selected channel's coordinates"
                    task.dependsOn(POM_TASK)
                    task.pom.set(project.layout.projectDirectory.file(extension.bomPom))
                    task.channel.set(channel)
                }
            project.tasks.matching { it.name == "check" }.configureEach { it.dependsOn(verifyBom) }
        }
    }

    /** GBL-017 US-2/US-2b — affected sources, then the umbrella: products, never sources. */
    private fun configureComposite(
        project: Project,
        extension: SourcesConventionsExtension,
        profile: WorkspaceProfile,
        materializeSources: TaskProvider<MaterializeWorkspaceSourcesTask>,
    ) {
        val catalogue = project.layout.projectDirectory.file(extension.centralCatalogue)
        // CNV-22.3 — in `ci` the source root is the materialized cache checkouts;
        // `local` keeps reading the working tree. `release` never builds a source
        // umbrella (the task fails with an actionable message).
        val effectiveRoot =
            if (profile.requiresMaterializedSources) {
                project.layout.projectDirectory.dir("${extension.sourcesCacheRoot}/checkouts")
            } else {
                project.layout.projectDirectory.dir(extension.workspaceRoot)
            }

        val affectedTask =
            project.tasks.register(AFFECTED_TASK, GenerateWorkspaceAffectedTask::class.java) { task ->
                task.group = WORKSPACE_GROUP
                task.description =
                    "GBL-017 US-2b — computes the affected sources (sources.lock.yml vs .git HEAD)"
                task.manifest.set(project.layout.projectDirectory.file(extension.manifest))
                task.lock.set(project.layout.projectDirectory.file(extension.lock))
                task.workspaceRoot.set(effectiveRoot)
                task.explicitAffected.set(
                    project.providers.gradleProperty("workspace.affected").orElse("").map { value ->
                        value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                    },
                )
                task.affectedFile.set(project.layout.projectDirectory.file(extension.affectedOutput))
                // The .git HEADs are not declared inputs: a moved source must always re-run.
                task.outputs.upToDateWhen { false }
                if (profile.requiresMaterializedSources) task.dependsOn(materializeSources)
            }

        project.tasks.register(COMPOSITE_TASK, GenerateWorkspaceCompositeTask::class.java) { task ->
            task.group = WORKSPACE_GROUP
            task.description =
                "GBL-017 US-2 — generates build/workspace-composite (settings, build, init, properties) from sources.yml"
            task.manifest.set(project.layout.projectDirectory.file(extension.manifest))
            task.catalogue.set(catalogue)
            task.affected.set(affectedTask.flatMap { it.affectedFile })
            task.workspaceRoot.set(project.layout.projectDirectory.dir(extension.workspaceRoot))
            task.workspaceProfile.set(profile.id)
            task.sourcesCacheRoot.set(project.layout.projectDirectory.dir(extension.sourcesCacheRoot))
            task.outputDirectory.set(project.layout.projectDirectory.dir(extension.compositeOutput))
            // §15.1 — always regenerated, never versioned: no staleness possible.
            task.outputs.upToDateWhen { false }
            // CNV-22.3 — `ci` chains materialization before generation; `local`
            // never triggers materialization. No cycle: materialization does not
            // depend on the composite or on the run lock.
            if (profile.requiresMaterializedSources) task.dependsOn(materializeSources)
        }
    }

    /** CNV-22.2 — materializes sources into the repository-local cache and writes the run lock. */
    private fun configureMaterialization(
        project: Project,
        extension: SourcesConventionsExtension,
    ): TaskProvider<MaterializeWorkspaceSourcesTask> {
        val refsPath =
            project.providers.gradleProperty("workspace.sources.refs").orNull
                ?: extension.sourcesRefsFile
        val cliOverrides =
            project.providers.gradlePropertiesPrefixedBy("workspace.sources.ref.").orNull
                ?.mapKeys { (key, _) -> key.removePrefix("workspace.sources.ref.") }
                ?: emptyMap()
        val overrides = extension.sourceRefOverrides + cliOverrides

        return project.tasks.register(
            MATERIALIZE_SOURCES_TASK,
            MaterializeWorkspaceSourcesTask::class.java,
        ) { task ->
            task.group = WORKSPACE_GROUP
            task.description =
                "CNV-22.2 — materializes sources.yml repositories (remote HEAD or pinned refs) into " +
                    ".gradle/workspace-cache and writes build/workspace/sources.ci.lock.yml"
            task.manifest.set(project.layout.projectDirectory.file(extension.manifest))
            if (!refsPath.isNullOrBlank()) {
                task.refsFile.set(project.layout.projectDirectory.file(refsPath))
            }
            task.refOverrides.set(overrides)
            task.cacheRoot.set(project.layout.projectDirectory.dir(extension.sourcesCacheRoot))
            task.gitExecutable.set("git")
            task.lockFile.set(project.layout.projectDirectory.file(extension.sourcesCiLockOutput))
        }
    }

    /**
     * EPIC pins BOM (S-110) — `workspaceRefreshLocks`: runs
     * `./gradlew dependencies --write-locks` in every source build declared by
     * `sources.yml`. Workspace group, never in `check`, never a publication.
     */
    private fun configureLockRefresh(
        project: Project,
        extension: SourcesConventionsExtension,
    ) {
        project.tasks.register(
            LOCK_REFRESH_TASK,
            build.workspace.WorkspaceRefreshLocksTask::class.java,
        ) { task ->
            task.group = WORKSPACE_GROUP
            task.description =
                "Refreshes dependency locks (./gradlew dependencies --write-locks) in every source build " +
                    "derived from sources.yml; never in check, never publishes"
            task.manifest.set(project.layout.projectDirectory.file(extension.manifest))
            task.workspaceRoot.set(project.layout.projectDirectory.dir(extension.workspaceRoot))
        }
    }

    /** GBL-017 US-3/US-4/US-5 — lock, train plan and the surface guard. */
    private fun configureProducts(project: Project, extension: SourcesConventionsExtension) {
        val manifestFile = project.layout.projectDirectory.file(extension.manifest)
        val catalogueFile = project.layout.projectDirectory.file(extension.centralCatalogue)
        val root = project.layout.projectDirectory.dir(extension.workspaceRoot)

        project.tasks.register(LOCK_TASK, GenerateWorkspaceLockTask::class.java) { task ->
            task.group = WORKSPACE_GROUP
            task.description =
                "GBL-017 US-3 — writes the resolution lock (sources.lock.yml) from the current .git HEADs"
            task.manifest.set(manifestFile)
            task.workspaceRoot.set(root)
            task.lockFile.set(project.layout.projectDirectory.file(extension.lockOutput))
        }

        project.tasks.register(TRAIN_TASK, GenerateWorkspaceTrainPlanTask::class.java) { task ->
            task.group = WORKSPACE_GROUP
            task.description =
                "GBL-017 US-5 — writes the train plan (release.lock.yml, ordered N0→N4); never publishes"
            task.manifest.set(manifestFile)
            task.catalogue.set(catalogueFile)
            task.workspaceRoot.set(root)
            task.train.set(project.providers.gradleProperty("workspace.train").orElse("local"))
            // GBL-026 US-1 — a pushed tag wins over the working-tree HEAD, so the
            // lock records the commit the tag points at (verifyTagCommitIdentity).
            task.remoteTags.set(project.layout.projectDirectory.file(extension.trainTagsRemote))
            task.lockFile.set(project.layout.projectDirectory.file(extension.trainOutput))
            task.runbookFile.set(project.layout.projectDirectory.file(extension.trainRunbook))
        }

        project.tasks.register(TRAIN_LOCAL_TASK, WorkspaceTrainLocalTask::class.java) { task ->
            task.group = WORKSPACE_GROUP
            task.description =
                "GBL-021 D21.2 — local-only train: publishToMavenLocal in DAG order, resumable " +
                    "(train-state.json), local probe; remote publication refused"
            task.manifest.set(manifestFile)
            task.catalogue.set(catalogueFile)
            task.lock.set(project.layout.projectDirectory.file(extension.trainOutput))
            task.workspaceRoot.set(root)
            task.stateFile.set(project.layout.projectDirectory.file(extension.trainState))
            task.reportFile.set(project.layout.projectDirectory.file(extension.trainReport))
            // Resolved eagerly: a provider closure over `project` breaks the
            // configuration cache (`DefaultProject` not serializable).
            val mavenLocalRepo =
                project.providers.gradleProperty(LocalTrainGuard.MAVEN_LOCAL_PROPERTY).orNull?.let { java.io.File(it) }
                    ?: System.getProperty("maven.repo.local")?.let { java.io.File(it) }
                    ?: java.io.File(System.getProperty("user.home"), ".m2/repository")
            task.mavenLocal.set(mavenLocalRepo)
            task.target.set(
                project.providers
                    .gradleProperty(LocalTrainGuard.TARGET_PROPERTY)
                    .orElse(LocalTrainGuard.LOCAL_TARGET),
            )
            task.train.set(project.providers.gradleProperty("workspace.train").orElse("local"))
            task.aliases.set(
                project.providers
                    .gradleProperty(LocalTrainGuard.ALIASES_PROPERTY)
                    .orElse("")
                    .map { value -> value.split(',').map { it.trim() }.filter { it.isNotEmpty() } },
            )
            task.force.set(
                project.providers
                    .gradleProperty(LocalTrainGuard.FORCE_PROPERTY)
                    .orElse("false")
                    .map { it.toBoolean() },
            )
            task.dryRun.set(
                project.providers
                    .gradleProperty(LocalTrainGuard.DRY_RUN_PROPERTY)
                    .orElse("false")
                    .map { it.toBoolean() },
            )
        }

        project.tasks.register(SURFACES_TASK, GenerateWorkspaceSurfacesTask::class.java) { task ->
            task.group = WORKSPACE_GROUP
            task.description =
                "GBL-021 D21.3 — collects the consumer surface of every source build " +
                    "(printSurface -> build/workspace/surfaces); no version, no publication"
            task.manifest.set(manifestFile)
            task.workspaceRoot.set(root)
            task.outputDirectory.set(project.layout.projectDirectory.dir(extension.surfacesOutput))
            task.selected.set(
                project.providers
                    .gradleProperty("workspace.surfaces.aliases")
                    .orElse("")
                    .map { value -> value.split(',').map { it.trim() }.filter { it.isNotEmpty() } },
            )
            task.dryRun.set(
                project.providers
                    .gradleProperty("workspace.surfaces.dryRun")
                    .orElse("false")
                    .map { it.toBoolean() },
            )
            task.authoritySurface.set(project.layout.buildDirectory.file("surface.txt"))
            task.authorityAlias.set(WorkspaceSurfaces.AUTHORITY_ALIAS)
            task.dependsOn(project.tasks.matching { it.name == "printSurface" })
        }

        project.tasks.register(VERIFY_TRAIN_TASK, VerifyTrainLockTask::class.java) { task ->
            task.group = VERIFICATION_GROUP
            task.description = "GBL-021 D21.2 — release.lock.yml matches the pushed tags"
            task.lock.set(project.layout.projectDirectory.file(extension.trainOutput))
            task.tags.set(project.layout.projectDirectory.file(extension.trainTags))
        }

        project.tasks.register(VERIFY_TAG_COMMIT_TASK, VerifyTagCommitIdentityTask::class.java) { task ->
            task.group = VERIFICATION_GROUP
            task.description = "GBL-026 US-1 — every tagged commit equals the ref in release.lock.yml"
            task.lock.set(project.layout.projectDirectory.file(extension.trainOutput))
            task.manifest.set(project.layout.projectDirectory.file(extension.manifest))
            task.remoteTags.set(project.layout.projectDirectory.file(extension.trainTagsRemote))
        }

        val current = extension.surfaceCurrent
        val published = extension.surfacePublished
        val publishedVersion = extension.surfacePublishedVersion
        val currentVersion = extension.surfaceCurrentVersion
        if (current != null && published != null && publishedVersion != null && currentVersion != null) {
            val verifySurface =
                project.tasks.register(SURFACE_TASK, VerifyBumpMatchesSurfaceTask::class.java) { task ->
                    task.group = VERIFICATION_GROUP
                    task.description =
                        "GBL-017 US-4 — the consumer surface changed without a version bump"
                    task.currentSurface.set(project.layout.projectDirectory.file(current))
                    task.publishedSurface.set(project.layout.projectDirectory.file(published))
                    task.currentVersion.set(currentVersion)
                    task.publishedVersion.set(publishedVersion)
                }
            project.tasks.matching { it.name == "check" }.configureEach { it.dependsOn(verifySurface) }
        }
    }

    /** GBL-020 D20.2/D20.5 — the local loop gate and its measurement. */
    private fun configureVerify(project: Project, extension: SourcesConventionsExtension) {
        val fixture = project.layout.projectDirectory.dir(extension.verifyFixture)
        val startFile = project.layout.buildDirectory.file("workspace/verify-start.txt")
        val endFile = project.layout.buildDirectory.file("workspace/verify-end.txt")
        val prepare =
            project.tasks.register(PREPARE_VERIFY_TASK, PrepareWorkspaceVerifyTask::class.java) { task ->
                task.group = WORKSPACE_GROUP
                task.description = "GBL-020 — writes the throw-away loop fixture (authority + two sources)"
                task.fixtureDirectory.set(fixture)
                task.outputs.upToDateWhen { false }
            }

        val report =
            project.tasks.register(LOOP_REPORT_TASK, WriteWorkspaceLoopReportTask::class.java) { task ->
                task.group = WORKSPACE_GROUP
                task.description = "GBL-020 D20.5 — writes the loop sample (verify duration, closure, lock)"
                task.affected.set(project.layout.projectDirectory.file(extension.affectedOutput))
                task.lock.set(project.layout.projectDirectory.file(extension.lock))
                task.startFile.set(startFile)
                task.endFile.set(endFile)
                task.report.set(project.layout.projectDirectory.file(extension.loopReport))
                task.outputs.upToDateWhen { false }
            }

        project.tasks.register(VERIFY_TASK, org.gradle.api.tasks.Exec::class.java) { task ->
            task.group = WORKSPACE_GROUP
            task.description =
                "GBL-020 — local gate: generate/guard/compile the fixture umbrella (seconds, no publication)"
            task.dependsOn(prepare)
            task.finalizedBy(report)
            task.workingDir = project.layout.projectDirectory.asFile
            val start = startFile.get().asFile
            val end = endFile.get().asFile
            task.doFirst {
                start.parentFile.mkdirs()
                start.writeText(System.currentTimeMillis().toString())
            }
            task.doLast { end.writeText(System.currentTimeMillis().toString()) }
            task.commandLine(
                project.layout.projectDirectory.file("gradlew").asFile.absolutePath,
                "-p",
                fixture.asFile.absolutePath,
                "-I",
                java.io.File(fixture.asFile, "workspace-init.gradle.kts").absolutePath,
                "workspaceGuards",
                ":consumer-plugin:classes",
                "-q",
            )
        }
    }

    /**
     * GBL-028 US-3 — checksum proof: `recordLocalChecksums` writes the
     * publisher's local map, `verifyPublishedChecksum` compares it to the served
     * `.sha256`. Both live in the train, never in `check` (the second one is a
     * network act).
     */
    private fun configureChecksums(project: Project, extension: SourcesConventionsExtension) {
        project.tasks.register(RECORD_CHECKSUMS_TASK, build.release.RecordLocalChecksumsTask::class.java) { task ->
            task.group = PUBLISHING_GROUP
            task.description =
                "GBL-028 — hashes the artefacts the publisher built (local ↔ served checksum proof)"
            task.coordinates.set(
                project.providers.gradleProperty("workspace.checksum.coordinates").orElse("").map { value ->
                    value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                },
            )
            task.lock.set(project.layout.projectDirectory.file(extension.trainOutput))
            // A staging repo can be anywhere (Maven local, a release folder).
            // Resolved eagerly: a provider closure over `project` breaks the
            // configuration cache (`DefaultProject` not serializable).
            val stagingRepo =
                project.providers.gradleProperty("workspace.checksum.repo").orNull
                    ?.let { java.io.File(it) }
                    ?: project.file(extension.localChecksumsRepo)
            task.localRepo.set(stagingRepo)
            task.manifest.set(project.layout.projectDirectory.file(extension.localChecksums))
        }
        project.tasks.register(VERIFY_CHECKSUM_TASK, build.release.VerifyPublishedChecksumTask::class.java) { task ->
            task.group = VERIFICATION_GROUP
            task.description =
                "GBL-028 — the served .sha256 equals the SHA-256 of the artefact we built"
            task.manifest.set(project.layout.projectDirectory.file(extension.localChecksums))
            task.baseUrl.set(
                project.providers
                    .gradleProperty("workspace.propagation.baseUrl")
                    .orElse(extension.propagationBaseUrl),
            )
        }
        project.tasks.register(RECORD_SBOM_TASK, build.release.RecordReleaseSbomTask::class.java) { task ->
            task.group = PUBLISHING_GROUP
            task.description =
                "GBL-028 — writes one CycloneDX SBOM per train artefact from its served POM + sources.lock.yml"
            task.coordinates.set(
                project.providers.gradleProperty("workspace.sbom.coordinates").orElse("").map { value ->
                    value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                },
            )
            task.lock.set(project.layout.projectDirectory.file(extension.trainOutput))
            task.baseUrl.set(
                project.providers
                    .gradleProperty("workspace.propagation.baseUrl")
                    .orElse(extension.propagationBaseUrl),
            )
            task.sourcesLock.set(project.layout.projectDirectory.file(extension.lock))
            task.localRepo.set(project.layout.projectDirectory.dir(extension.sbomRepo))
            task.outputDirectory.set(project.layout.projectDirectory.dir(extension.sbomOutput))
        }
        project.tasks.register(VERIFY_SBOM_TASK, build.release.VerifyReleaseSbomTask::class.java) { task ->
            task.group = VERIFICATION_GROUP
            task.description = "GBL-028 — every SBOM equals its POM components and names the train provenance"
            task.coordinates.set(
                project.providers.gradleProperty("workspace.sbom.coordinates").orElse("").map { value ->
                    value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                },
            )
            task.lock.set(project.layout.projectDirectory.file(extension.trainOutput))
            task.sourcesLock.set(project.layout.projectDirectory.file(extension.lock))
            task.localRepo.set(project.layout.projectDirectory.dir(extension.sbomRepo))
            task.sbomDirectory.set(project.layout.projectDirectory.dir(extension.sbomOutput))
        }
        project.tasks.register(
            SCAN_CVE_TASK,
            build.release.ScanReleaseCveTask::class.java,
        ) { task ->
            task.group = VERIFICATION_GROUP
            task.description =
                "GBL-030 — scans the SBOM components (published POM deps) against OSV.dev; report by default"
            task.sbomDirectory.set(project.layout.projectDirectory.dir(extension.sbomOutput))
            task.allowlist.set(project.layout.projectDirectory.file(extension.cveAllowlist))
            task.failOn.set(project.providers.gradleProperty("workspace.cve.failOn").orElse("NONE"))
            task.baseUrl.set(project.providers.gradleProperty("workspace.cve.baseUrl").orElse(extension.cveBaseUrl))
            task.intervalMillis.set(
                project.providers
                    .gradleProperty("workspace.cve.intervalMillis")
                    .map { it.toLong() }
                    .orElse(extension.cveIntervalMillis),
            )
            task.report.set(project.layout.projectDirectory.file(extension.cveReport))
        }
        project.tasks.register(PREPARE_SMOKE_TASK, build.release.PrepareReleaseSmokeTask::class.java) { task ->
            task.group = PUBLISHING_GROUP
            task.description =
                "GBL-031 — writes the throw-away consumer (Maven Central only) that resolves the locked coordinates"
            task.coordinates.set(
                project.providers.gradleProperty("workspace.smoke.coordinates").orElse("").map { value ->
                    value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                },
            )
            task.lock.set(project.layout.projectDirectory.file(extension.trainOutput))
            task.fixtureDirectory.set(project.layout.projectDirectory.dir(extension.smokeFixture))
        }
        val prepareSmoke = project.tasks.named(PREPARE_SMOKE_TASK)
        val smokeFixture = project.layout.projectDirectory.dir(extension.smokeFixture)
        val wrapper = project.rootProject.file("gradlew").absolutePath
        val releaseSmoke =
            project.tasks.register(RELEASE_SMOKE_TASK, org.gradle.api.tasks.Exec::class.java) { task ->
                task.group = PUBLISHING_GROUP
                task.description = "GBL-031 — resolves the locked coordinates in the throw-away Central-only consumer"
                task.dependsOn(prepareSmoke)
                task.workingDir = smokeFixture.asFile
                task.commandLine(
                    "bash",
                    wrapper,
                    "-p",
                    smokeFixture.asFile.absolutePath,
                    "resolveServed",
                    "--no-daemon",
                    "--console=plain",
                )
            }
        project.tasks.register(VERIFY_SMOKE_TASK, build.release.VerifyReleaseSmokeTask::class.java) { task ->
            task.group = VERIFICATION_GROUP
            task.description =
                "GBL-031 — every locked coordinate resolves from Maven Central at the locked version"
            task.coordinates.set(
                project.providers.gradleProperty("workspace.smoke.coordinates").orElse("").map { value ->
                    value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                },
            )
            task.lock.set(project.layout.projectDirectory.file(extension.trainOutput))
            task.report.set(smokeFixture.file("served.txt"))
            task.dependsOn(releaseSmoke)
        }
        project.tasks.register(VERIFY_SIGNATURE_TASK, build.release.VerifyPublishedSignatureTask::class.java) { task ->
            task.group = VERIFICATION_GROUP
            task.description =
                "GBL-028 — the served .pom.asc verifies against the served POM with the pinned key"
            task.lock.set(project.layout.projectDirectory.file(extension.trainOutput))
            task.coordinates.set(
                project.providers.gradleProperty("workspace.signature.coordinates").orElse("").map { value ->
                    value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                },
            )
            task.baseUrl.set(
                project.providers
                    .gradleProperty("workspace.propagation.baseUrl")
                    .orElse(extension.propagationBaseUrl),
            )
            task.pinnedKey.set(project.providers.gradleProperty("workspace.signingKey").orElse(""))
            task.gpgCommand.set(project.providers.gradleProperty("workspace.gpg").orElse(extension.gpgCommand))
            task.timeoutSeconds.set(
                project.providers
                    .gradleProperty("workspace.signature.timeoutSeconds")
                    .map { it.toLong() }
                    .orElse(extension.signatureTimeoutSeconds),
            )
        }
    }

    /** GBL-021 D21.2 — the single propagation probe (`awaitPropagation`). */
    private fun configureAwaitPropagation(project: Project, extension: SourcesConventionsExtension) {
        project.tasks.register(AWAIT_TASK, AwaitPropagationTask::class.java) { task ->
            task.group = PUBLISHING_GROUP
            task.description =
                "GBL-021 — polls repo1 until every train artefact answers 200 (one probe, read-only)"
            task.lock.set(project.layout.projectDirectory.file(extension.trainOutput))
            task.coordinates.set(
                project.providers.gradleProperty("workspace.propagation.coordinates").orElse("").map { value ->
                    value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                },
            )
            task.baseUrl.set(
                project.providers
                    .gradleProperty("workspace.propagation.baseUrl")
                    .orElse(extension.propagationBaseUrl),
            )
            task.timeoutSeconds.set(
                project.providers
                    .gradleProperty("workspace.propagation.timeoutSeconds")
                    .map { it.toLong() }
                    .orElse(extension.propagationTimeoutSeconds),
            )
            task.intervalSeconds.set(
                project.providers
                    .gradleProperty("workspace.propagation.intervalSeconds")
                    .map { it.toLong() }
                    .orElse(extension.propagationIntervalSeconds),
            )
            task.report.set(project.layout.projectDirectory.file(extension.propagationReport))
            task.outputs.upToDateWhen { false }
        }
    }

    /** GBL-022 D22 — explicit bump: next version (read-only), bump (only writer), pinned guard. */
    private fun configureVersions(project: Project, extension: SourcesConventionsExtension) {
        val aliases = project.providers.gradleProperty("workspace.bump").orElse("").map { value ->
            value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        }
        // GBL-022 D22 — explicit target per alias (`-Pworkspace.bump.<alias>=x.y.z`):
        // the loop is not constrained by a fixed increment.
        val explicitTargets =
            project.providers.gradlePropertiesPrefixedBy("workspace.bump.").map { properties ->
                properties.mapKeys { (key, _) -> key.removePrefix("workspace.bump.") }
            }
        project.tasks.register(NEXT_VERSION_TASK, NextVersionTask::class.java) { task ->
            task.group = WORKSPACE_GROUP
            task.description = "GBL-022 — prints the next patch per artefact (read-only, never writes)"
            task.catalogue.set(project.layout.projectDirectory.file(extension.centralCatalogue))
            task.aliases.set(aliases)
        }
        project.tasks.register(PROPOSE_TASK, ProposeTrainTask::class.java) { task ->
            task.group = WORKSPACE_GROUP
            task.description = "GBL-022 — read-only train proposal (never writes a version)"
            task.catalogue.set(project.layout.projectDirectory.file(extension.centralCatalogue))
            task.reason.set(project.providers.gradleProperty("workspace.releaseReason").orElse(""))
            task.proposalFile.set(project.layout.projectDirectory.file(extension.proposalFile))
        }
        project.tasks.register(BUMP_TASK, BumpVersionsTask::class.java) { task ->
            task.group = WORKSPACE_GROUP
            task.description =
                "GBL-022 — the only version writer: bump -Pworkspace.bump=a,b (or all) + release/pending.yml"
            task.catalogue.set(project.layout.projectDirectory.file(extension.jitpackCatalogue))
            task.centralCatalogue.set(project.layout.projectDirectory.file(extension.centralCatalogue))
            task.aliases.set(aliases)
            task.explicitTargets.set(explicitTargets)
            task.reason.set(project.providers.gradleProperty("workspace.releaseReason").orElse("surface change"))
            task.confirm.set(project.providers.gradleProperty("workspace.confirmBump").orElse("false").map { it.toBoolean() })
            task.pendingFile.set(project.layout.projectDirectory.file(extension.pendingFile))
        }
        val pinned =
            project.tasks.register(VERIFY_PINNED_VERSION_TASK, VerifyVersionPinnedTask::class.java) { task ->
                task.group = VERIFICATION_GROUP
                task.description =
                    "GBL-022 — a catalogue version change must be declared by workspaceBump (release/pending.yml)"
                task.catalogue.set(project.layout.projectDirectory.file(extension.jitpackCatalogue))
                task.locked.set(project.layout.projectDirectory.file(extension.releaseLock))
                task.pending.set(project.layout.projectDirectory.file(extension.pendingFile))
            }
        project.tasks.matching { it.name == "check" }.configureEach { it.dependsOn(pinned) }
    }

    private companion object {
        const val VERIFY_MANIFEST_TASK = "verifySourceManifest"
        const val VERIFY_PINNED_TASK = "verifySourceRefsPinned"
        const val GENERATE_CATALOGUE_TASK = "generateCentralCatalogue"
        const val VERIFY_CHANNELS_TASK = "verifyCatalogueChannels"
        const val VERIFY_BOM_TASK = "verifyBomChannel"
        const val COMPOSITE_TASK = "workspaceComposite"
        const val MATERIALIZE_SOURCES_TASK = "workspaceMaterializeSources"
        const val LOCK_REFRESH_TASK = "workspaceRefreshLocks"
        const val AFFECTED_TASK = "workspaceAffected"
        const val LOCK_TASK = "workspaceLock"
        const val TRAIN_TASK = "workspaceTrainPlan"
        const val TRAIN_LOCAL_TASK = "workspaceTrain"
        const val SURFACES_TASK = "workspaceSurfaces"
        const val SURFACE_TASK = "verifyBumpMatchesSurface"
        const val PREPARE_VERIFY_TASK = "prepareWorkspaceVerify"
        const val VERIFY_TASK = "workspaceVerify"
        const val LOOP_REPORT_TASK = "workspaceLoopReport"
        const val AWAIT_TASK = "awaitPropagation"
        const val RECORD_CHECKSUMS_TASK = "recordLocalChecksums"
        const val VERIFY_CHECKSUM_TASK = "verifyPublishedChecksum"
        const val VERIFY_SIGNATURE_TASK = "verifyPublishedSignature"
        const val RECORD_SBOM_TASK = "recordReleaseSbom"
        const val VERIFY_SBOM_TASK = "verifyReleaseSbom"
        const val SCAN_CVE_TASK = "scanReleaseCve"
        const val PREPARE_SMOKE_TASK = "prepareReleaseSmoke"
        const val RELEASE_SMOKE_TASK = "releaseSmoke"
        const val VERIFY_SMOKE_TASK = "verifyReleaseSmoke"
        const val NEXT_VERSION_TASK = "workspaceNextVersion"
        const val PROPOSE_TASK = "workspaceProposeTrain"
        const val BUMP_TASK = "workspaceBump"
        const val VERIFY_PINNED_VERSION_TASK = "verifyVersionPinned"
        const val VERIFY_TRAIN_TASK = "verifyTrainLockMatchesTags"
        const val VERIFY_TAG_COMMIT_TASK = "verifyTagCommitIdentity"
        const val POM_TASK = "generatePomFileForMavenPublication"
        const val VERIFICATION_GROUP = "verification"
        const val CATALOGUE_GROUP = "catalogue"
        const val WORKSPACE_GROUP = "workspace"
        const val PUBLISHING_GROUP = "publishing"
    }
}
