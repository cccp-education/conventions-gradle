@published-pom
Feature: Published POM guard
  As a release engineer in the cccp-education workspace
  I want the POM about to be published to be checked before the release
  So that consumers always inherit an aligned workspace BOM and a valid plugin marker

  # CNV-20 US-2 — the guard reads the generated POM, so the real publication
  # wiring is what is asserted (not a string copy of a POM in a test).
  Scenario: accepts a generated POM that imports the expected BOM
    Given a project publishes a POM importing the fixture BOM
    When I run the published POM guard
    Then the published POM guard succeeds

  Scenario: fails on a stale BOM version
    Given a project publishes a POM importing the fixture BOM
    And the published POM guard expects the fixture BOM version "9.9.8"
    When I run the published POM guard expecting failure
    Then the published POM guard fails naming "stale-bom"

  Scenario: fails when a plugin marker is expected but absent
    Given a project publishes a POM importing the fixture BOM
    And the published POM guard expects plugin id "com.example.demo"
    When I run the published POM guard expecting failure
    Then the published POM guard fails naming "missing-marker"
