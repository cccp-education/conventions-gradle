Feature: Gradle Plugin Portal compatibility declaration
  As a plugin author in the cccp-education workspace
  I want the convention to declare Gradle feature compatibility
  So that every published plugin is compliant with the Plugin Portal rules

  # CNV-18 — https://plugins.gradle.org/docs/publish-plugin#declaring-compatibility
  Scenario: Both documented features are declared on a modern runtime
    Given a modern Gradle compatibility runtime
    Then the compatibility convention declares "configurationCache" and "isolatedProjects"

  Scenario: A legacy runtime only receives the configuration cache feature
    Given a legacy Gradle compatibility runtime
    Then the compatibility convention declares only "configurationCache"

  Scenario: The default declaration is activated
    Then the compatibility convention default declares supported features

  Scenario: An undeclared plugin is flagged
    Given compatibility declarations "alpha" with 0 actions and "beta" with 1 action
    Then the compatibility guard flags "alpha"
    And the compatibility guard accepts "beta"

  Scenario: The failure names the Portal documentation
    Given compatibility declarations "alpha" with 0 actions
    Then the compatibility failure points to the Portal documentation
