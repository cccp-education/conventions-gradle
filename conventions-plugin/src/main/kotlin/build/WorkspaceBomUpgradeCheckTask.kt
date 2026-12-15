package build

import org.gradle.api.GradleException
import org.gradle.api.Project
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/**
 * EPIC BOM-PROPAGATION — registers `reportOutdatedWorkspaceBom`, the consumer
 * side "sensor" of the BOM propagation loop.
 *
 * It compares the single catalogue pin (`workspaceCatalogVersion`) against the
 * newest published `workspace-catalog` on Maven Central. It is **opt-in** and
 * **never wired to `check`**: a normal build stays offline and deterministic.
 *
 * ```
 * ./gradlew reportOutdatedWorkspaceBom -PworkspaceBom.checkRemote=true
 * ./gradlew reportOutdatedWorkspaceBom -PworkspaceBom.checkRemote=true -PworkspaceBom.strict=true
 * ```
 *
 * Default mode only warns (a stale pin must never break a normal build); the
 * strict mode fails, for a dedicated upgrade gate. Network failures are
 * reported and skipped, never fatal — the sensor degrades to "unknown".
 *
 * Registration is shared by **every** convention plugin (same surface as
 * [ChannelVerificationTask]): a build that applies any of the
 * `education.cccp.build.*` conventions exposes the sensor, idempotently.
 */
internal object WorkspaceBomUpgradeCheckTask {

    const val TASK_NAME = "reportOutdatedWorkspaceBom"

    private const val METADATA_URL =
        "https://repo1.maven.org/maven2/education/cccp/workspace-catalog/maven-metadata.xml"

    private const val CHECK_PROPERTY = "workspaceBom.checkRemote"
    private const val STRICT_PROPERTY = "workspaceBom.strict"

    fun register(project: Project) {
        if (project.tasks.names.contains(TASK_NAME)) return

        // Configuration-time snapshots: only serializable values (String?,
        // Boolean) cross into the task action, so the Configuration Cache is
        // preserved. The network call happens at execution time.
        val pinned = project.providers.gradleProperty(WorkspaceBomPin.PROPERTY).orNull
        val enabled = project.findProperty(CHECK_PROPERTY)?.toString()?.toBoolean() == true
        val strict = project.findProperty(STRICT_PROPERTY)?.toString()?.toBoolean() == true

        project.tasks.register(TASK_NAME) { task ->
            task.group = "verification"
            task.description =
                "Checks whether a newer workspace-catalog is published than this build's pin " +
                    "(opt-in: -P$CHECK_PROPERTY=true; strict: -P$STRICT_PROPERTY=true). " +
                    "Never wired to check; a normal build stays offline."
            task.outputs.upToDateWhen { false }
            task.onlyIf { enabled }

            task.doLast { executedTask ->
                val pin = pinned
                if (pin.isNullOrBlank()) {
                    println(
                        "BOM-PROPAGATION: no `${WorkspaceBomPin.PROPERTY}` pin in this build — " +
                            "nothing to check.",
                    )
                    return@doLast
                }

                val latest =
                    try {
                        WorkspaceBomPin.latestFromMetadata(fetch(METADATA_URL))
                    } catch (error: Exception) {
                        println(
                            "BOM-PROPAGATION: remote check skipped " +
                                "(${error.javaClass.simpleName}: ${error.message}).",
                        )
                        return@doLast
                    }

                if (latest == null) {
                    println(
                        "BOM-PROPAGATION: could not read the newest version from " +
                            "maven-metadata.xml — skipped.",
                    )
                    return@doLast
                }

                if (WorkspaceBomPin.isOutdated(pin, latest)) {
                    val message =
                        "workspace-catalog pin '$pin' is behind the published '$latest'. " +
                            "Bump `${WorkspaceBomPin.PROPERTY}=$latest` in gradle.properties " +
                            "(the BOM platform and the artefact version are derived from it)."
                    if (strict) {
                        throw GradleException("BOM-PROPAGATION: $message")
                    }
                    executedTask.logger.warn("BOM-PROPAGATION: $message")
                } else {
                    println(
                        "BOM-PROPAGATION OK: workspace-catalog pin '$pin' is up to date " +
                            "(latest '$latest').",
                    )
                }
            }
        }
    }

    private fun fetch(url: String): String {
        val client =
            HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build()
        val request =
            HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .GET()
                .build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() != 200) {
            error("HTTP ${response.statusCode()} from $url")
        }
        return response.body()
    }
}
