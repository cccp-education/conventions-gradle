Feature: Publishing Conventions
  As a plugin developer in the cccp-education workspace
  I want to apply the publishing conventions plugin to my project
  So that my Maven Central POM is standardised with developers, scm, and licenses

  Scenario: Publishing plugin applies POM metadata
    Given a project applies the publishing plugin
    Then the generated POM has developer id "cccp-education"
    And the generated POM has developer name "CCCP Education"
    And the generated POM has license "Apache-2.0"
    And the generated POM has SCM connection starting with "scm:git"

  Scenario: Publishing plugin signs publications conditionally
    Given a project applies the publishing plugin
    When CI is not set and version is not SNAPSHOT
    Then the signing plugin is applied
    And publications are signed

  # BKY/DOC CI release — a publish job imports a GPG key and must sign on CI
  # (Maven Central rejects unsigned artefacts); CCCP_PUBLISH signals that job.
  Scenario: Publishing plugin signs on CI when the job is publishing
    Given a project applies the publishing plugin
    When CI is set and CCCP_PUBLISH is true
    Then the signing plugin is applied
    And publications are signed

  Scenario: Publishing plugin supports relocation
    Given a project applies the publishing plugin
    When relocation group "com.old" and artifact "old-artifact" are configured
    Then the generated POM has relocation group "com.old"
    And the generated POM has relocation artifact "old-artifact"

  Scenario: SCM connection strips trailing .git from vcsUrl to avoid duplication
    Given a project applies the publishing plugin with vcsUrl "https://github.com/cccp-education/sample-gradle.git"
    Then the generated POM has SCM connection "scm:git:git://github.com/cccp-education/sample-gradle.git"
    And the generated POM has SCM developer connection "scm:git:ssh://github.com/cccp-education/sample-gradle.git"

  # CNV-10.2 — publicationType LIBRARY fallback
  Scenario: Publishing plugin uses default website and vcsUrl for LIBRARY type
    Given a project applies the publishing plugin with publicationType LIBRARY
    Then the generated POM has url "https://github.com/cccp-education"
    And the generated POM has SCM url "https://github.com/cccp-education"

  # CNV-12.3 — publicationType default is PLUGIN
  Scenario: Publishing plugin default publicationType is PLUGIN
    Given a project applies the publishing plugin with default publicationType
    Then the generated POM has url "https://github.com/cccp-education/sample-gradle"
    And the generated POM has SCM url "https://github.com/cccp-education/sample-gradle.git"

  # CNV-13 — a non-cccp consumer (proprietary payment-scaffold) overrides the
  # POM identity instead of duplicating the whole publishing block.
  Scenario: Publishing plugin supports a proprietary POM identity
    Given a project applies the publishing plugin with a proprietary identity
    Then the generated POM has developer id "cheroliv"
    And the generated POM has developer name "cheroliv"
    And the generated POM has license "Proprietary"
    And the generated POM has url "https://cccp.education"

  # CNV-14.4 — POM name/description overrides (N0 contract modules)
  Scenario: Publishing plugin applies POM name and description overrides
    Given a project applies the publishing plugin with POM name "Sample Contracts" and description "N0 shared library — sample contracts"
    Then the generated POM has project name "Sample Contracts"
    And the generated POM has project description "N0 shared library — sample contracts"

  # CNV-15.1 — opt-in auto-publication for the N0 contract modules
  Scenario: Publishing plugin creates the maven publication when opted in
    Given a project applies the publishing plugin with auto publication
    Then the generated POM has project name "Auto Published Contracts"
