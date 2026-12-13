package build

import org.gradle.api.GradleException
import org.gradle.api.Project

/**
 * GBL-014 — registers `verifyChannel`, the static consistency gate between the
 * selected [PublicationChannel] and the build's `settings.gradle(.kts)`.
 *
 * The task is registered unconditionally (it is useful on demand) but wired to
 * `check` **only when `-Pchannel` is explicitly provided**. That is the
 * transition rule: the ~20 public consumers that have not migrated yet keep
 * their current CI unchanged; the rollout (GBL-014-5) makes `-Pchannel`
 * explicit in `ci/run.sh`, which activates the gate.
 *
 * GBL-014-4 / S-052 — registration is shared by **every** convention plugin in
 * this module ([GradlePluginConventionsPlugin], [LibraryConventionsPlugin],
 * [CucumberConventionsPlugin], [FunctionalTestConventionsPlugin],
 * [KoverConventionsPlugin], [LintConventionsPlugin],
 * [LogbackExclusionConventionsPlugin], [PublishingConventionsPlugin]): a build
 * that only adopts `.cucumber` or `.library` used to have no gate at all. The
 * task is registered unconditionally (it is useful on demand) and wired to
 * `check` only when `-Pchannel` is explicit. Registration is idempotent, so a
 * build applying several conventions still gets exactly one `verifyChannel`.
 */
internal object ChannelVerificationTask {

    const val TASK_NAME = "verifyChannel"

    fun register(project: Project) {
        if (project.tasks.names.contains(TASK_NAME)) return

        // Configuration-time snapshots: capturing the Project inside `doLast`
        // breaks the Configuration Cache ("cannot serialize DefaultProject").
        // Only serializable values (File?, String) cross into the task action.
        val settingsDir = project.layout.settingsDirectory.asFile
        val settingsFile =
            settingsDir.resolve("settings.gradle.kts").takeIf { it.isFile }
                ?: settingsDir.resolve("settings.gradle").takeIf { it.isFile }
        val channelId =
            PublicationChannel.parse(project.findProperty(PublicationChannel.PROPERTY)?.toString()).id

        project.tasks.register(TASK_NAME) { task ->
            task.group = "verification"
            task.description =
                "Audits settings.gradle(.kts) consistency with -P${PublicationChannel.PROPERTY} (GBL-014)."
            task.outputs.upToDateWhen { false }

            task.doLast {
                if (settingsFile == null) {
                    println("CHANNEL OK: no settings file to audit (channel=$channelId)")
                    return@doLast
                }

                val findings = ChannelConsistency.auditSettings(
                    settingsFile.readText(),
                    PublicationChannel.parse(channelId),
                )
                if (findings.isEmpty()) {
                    println("CHANNEL OK: ${settingsFile.name} is consistent with channel=$channelId")
                    return@doLast
                }

                findings.forEach { println("  - ${ChannelConsistency.describe(it)}") }
                throw GradleException(
                    "${findings.size} channel consistency finding(s) in ${settingsFile.name} " +
                        "for channel=$channelId",
                )
            }
        }

        val explicitChannel = project.findProperty(PublicationChannel.PROPERTY) != null
        if (explicitChannel) {
            project.tasks.matching { it.name == "check" }.configureEach { task ->
                task.dependsOn(TASK_NAME)
            }
        }
    }
}
