package build

import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.plugins.ExtensionAware
import org.gradle.plugin.compatibility.CompatibilityExtension
import org.gradle.plugin.devel.GradlePluginDevelopmentExtension
import org.gradle.plugin.devel.PluginDeclaration

/**
 * Registers `verifyPluginCompatibility`, the guard that keeps every published
 * plugin declaration compliant with
 * https://plugins.gradle.org/docs/publish-plugin#declaring-compatibility.
 *
 * The `education.cccp.build.gradle-plugin` convention declares a default for
 * every declaration. This guard makes the rule enforce-able: a declaration
 * that carries no compatibility declaration fails `check` before publication
 * instead of only emitting the Portal deprecation warning. It is registered
 * only when the build actually publishes to the Portal
 * (`com.gradle.plugin-publish` or `org.gradle.plugin-compatibility`), so a
 * pure `java-gradle-plugin` consumer stays untouched.
 */
internal object PluginCompatibilityVerification {

    fun register(project: Project) {
        val verify =
            if (project.tasks.names.contains(PluginCompatibility.TASK_NAME)) {
                project.tasks.named(PluginCompatibility.TASK_NAME)
            } else {
                // Configuration-time snapshot (Configuration Cache safe): the
                // task action must not touch the Project or the extension.
                // The snapshot is taken at `afterEvaluate` so it observes the
                // final compatibility state (the convention's own
                // `compatibility {}` block may run after this registration).
                val declared = project.objects.mapProperty(String::class.java, Boolean::class.java)
                project.afterEvaluate {
                    val ext = project.extensions.getByType(GradlePluginDevelopmentExtension::class.java)
                    ext.plugins.forEach { declaration ->
                        declared.put(declaration.name, isDeclared(declaration))
                    }
                }
                project.tasks.register(PluginCompatibility.TASK_NAME) { task ->
                    task.group = "verification"
                    task.description =
                        "Fails when a plugin declaration lacks a Gradle Plugin Portal compatibility declaration"
                    task.outputs.upToDateWhen { false }
                    task.inputs.property("declaredCompatibility", declared)

                    task.doLast {
                        val map = declared.get()
                        val missing = map.filterValues { declaredValue -> !declaredValue }.keys.sorted()
                        if (missing.isNotEmpty()) {
                            throw GradleException(PluginCompatibility.missingDeclarationMessage(missing))
                        }
                        println(
                            "PLUGIN COMPATIBILITY OK: ${map.size} plugin declaration(s) " +
                                "declare their Gradle feature compatibility",
                        )
                    }
                }
            }

        project.tasks.matching { it.name == "check" }.configureEach { task ->
            task.dependsOn(verify)
        }

        // The guard must also run on the publication path: `publishPlugins`
        // does not depend on `check`, so a direct publish would bypass it.
        // `register` can be called once before `publishPlugins` exists and once
        // after; wiring it outside the creation guard keeps both calls useful.
        project.tasks.matching { it.name == "publishPlugins" }.configureEach { task ->
            task.dependsOn(verify)
        }
    }

    /**
     * Gradle 8.14+ stores the compatibility declaration in an extension on the
     * declaration itself ([org.gradle.plugin.compatibility.internal.ExtensionAwareStrategy]);
     * older runtimes store the configuration actions in a registry. Both paths
     * are probed so the guard works on every supported Gradle without pinning
     * an internal API.
     *
     * `configurationCache` is the universal feature: an empty declaration has
     * its property unset. `isolatedProjects` is optional (it does not exist on
     * compatibility-plugin 1.0.0 / Plugin Publish 2.1.0).
     */
    private fun isDeclared(declaration: PluginDeclaration): Boolean {
        val extensionAware = declaration as? ExtensionAware
        if (extensionAware != null) {
            val compatibility = extensionAware.extensions
                .findByType(CompatibilityExtension::class.java)
            if (compatibility != null) {
                return compatibility.features.configurationCache.isPresent
            }
        }
        return registryActionCount(declaration) > 0
    }

    /** Fallback for Gradle < 8.14 (compatibility stored in a registry). */
    private fun registryActionCount(declaration: PluginDeclaration): Int = runCatching {
        val registry =
            Class.forName("org.gradle.plugin.compatibility.internal.CompatibilityRegistry")
        val method = registry.getMethod("getForDeclaration", PluginDeclaration::class.java)
        (method.invoke(null, declaration) as? Collection<*>)?.size ?: 0
    }.getOrDefault(0)
}
