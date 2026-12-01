package build

import io.cucumber.java8.En

/**
 * CNV-18 / S-057 — steps for the Portal compatibility policy. Pure domain
 * assertions (no TestKit build): the feature documents the policy, while the
 * functional tests prove the convention actually applies it.
 */
class PluginCompatibilitySteps : En {

    private var modernRuntime: Boolean = false
    private var declaredActions: Map<String, Int> = emptyMap()

    init {
        Given("a modern Gradle compatibility runtime") {
            modernRuntime = true
        }

        Given("a legacy Gradle compatibility runtime") {
            modernRuntime = false
        }

        Given("compatibility declarations {string} with {int} actions and {string} with {int} action") {
                firstName: String,
                firstActions: Int,
                secondName: String,
                secondActions: Int,
            ->
            declaredActions = mapOf(firstName to firstActions, secondName to secondActions)
        }

        Given("compatibility declarations {string} with {int} actions") {
                name: String,
                actions: Int,
            ->
            declaredActions = mapOf(name to actions)
        }

        Then("the compatibility convention declares {string} and {string}") {
                first: String,
                second: String,
            ->
            val actual = PluginCompatibility.featuresToDeclare(modernRuntime)
            assert(actual == listOf(first, second)) {
                "Expected features [$first, $second] but got $actual"
            }
        }

        Then("the compatibility convention declares only {string}") { feature: String ->
            val actual = PluginCompatibility.featuresToDeclare(modernRuntime)
            assert(actual == listOf(feature)) {
                "Expected only [$feature] but got $actual"
            }
        }

        Then("the compatibility convention default declares unsupported features") {
            assert(!PluginCompatibility.DEFAULT_SUPPORTED) {
                "Expected the honest default to be false"
            }
        }

        Then("the compatibility guard flags {string}") { plugin: String ->
            val flagged = PluginCompatibility.undeclared(declaredActions)
            assert(flagged.contains(plugin)) {
                "Expected $plugin to be flagged, got $flagged"
            }
        }

        Then("the compatibility guard accepts {string}") { plugin: String ->
            val flagged = PluginCompatibility.undeclared(declaredActions)
            assert(!flagged.contains(plugin)) {
                "Expected $plugin to be accepted, got $flagged"
            }
        }

        Then("the compatibility failure points to the Portal documentation") {
            val message =
                PluginCompatibility.missingDeclarationMessage(declaredActions.keys.toList())
            assert(message.contains(PluginCompatibility.DOCUMENTATION_URL)) {
                "Expected the failure to reference ${PluginCompatibility.DOCUMENTATION_URL}: $message"
            }
        }
    }
}
