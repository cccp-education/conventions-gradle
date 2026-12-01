package build

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * CNV-18 / S-057 — the Portal compatibility policy is pure and unit-tested.
 *
 * Reference:
 * https://plugins.gradle.org/docs/publish-plugin#declaring-compatibility
 */
class PluginCompatibilityTest {

    @Test
    fun `both documented features are declared when the runtime supports isolated projects`() {
        assertEquals(
            listOf("configurationCache", "isolatedProjects"),
            PluginCompatibility.featuresToDeclare(isolatedProjectsSupported = true),
        )
    }

    @Test
    fun `isolated projects is omitted on an older compatibility plugin`() {
        assertEquals(
            listOf("configurationCache"),
            PluginCompatibility.featuresToDeclare(isolatedProjectsSupported = false),
        )
    }

    @Test
    fun `the default declaration is honest and unsupported`() {
        assertFalse(PluginCompatibility.DEFAULT_SUPPORTED)
        assertEquals(
            listOf("configurationCache", "isolatedProjects"),
            PluginCompatibility.FEATURES,
        )
    }

    @Test
    fun `a class exposing isolated projects is detected`() {
        assertTrue(PluginCompatibility.supportsIsolatedProjects(ModernFeatures::class.java))
    }

    @Test
    fun `a legacy class without isolated projects is not detected`() {
        assertFalse(PluginCompatibility.supportsIsolatedProjects(LegacyFeatures::class.java))
    }

    @Test
    fun `declarations without a compatibility action are flagged`() {
        assertEquals(
            listOf("alpha", "zeta"),
            PluginCompatibility.undeclared(
                mapOf(
                    "alpha" to 0,
                    "beta" to 1,
                    "gamma" to 2,
                    "zeta" to 0,
                ),
            ),
        )
    }

    @Test
    fun `declared plugins pass the guard`() {
        assertTrue(
            PluginCompatibility.undeclared(mapOf("alpha" to 1, "beta" to 3)).isEmpty(),
        )
    }

    @Test
    fun `the failure message names the plugins and the documentation`() {
        val message = PluginCompatibility.missingDeclarationMessage(listOf("alpha", "beta"))
        assertTrue(message.contains("alpha, beta"))
        assertTrue(message.contains(PluginCompatibility.DOCUMENTATION_URL))
        assertTrue(message.contains("education.cccp.build.gradle-plugin"))
    }

    @Suppress("unused")
    private abstract class ModernFeatures {
        abstract fun getConfigurationCache(): String
        abstract fun getIsolatedProjects(): String
    }

    @Suppress("unused")
    private abstract class LegacyFeatures {
        abstract fun getConfigurationCache(): String
    }
}
