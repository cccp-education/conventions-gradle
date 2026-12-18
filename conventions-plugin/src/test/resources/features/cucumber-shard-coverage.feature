@shard-coverage
Feature: Cucumber shard coverage
  As a CI maintainer in the cccp-education workspace
  I want the focused Cucumber runners to cover every feature exactly once
  So that a feature never silently stops running when the suite is sharded

  # CNV-20 US-5 — the partition is computed from the runner sources, like the
  # hand-copied *ShardCoverageTest it replaces.
  Scenario: accepts an exhaustive disjoint partition
    Given a project with Cucumber shards
    When I run the shard coverage guard
    Then the shard coverage guard succeeds

  Scenario: fails when a feature belongs to no shard
    Given a project with Cucumber shards
    And the feature "b.feature" belongs to no shard
    When I run the shard coverage guard expecting failure
    Then the shard coverage guard fails naming "unassigned-feature"

  Scenario: fails when a feature belongs to two shards
    Given a project with Cucumber shards
    And the feature "a.feature" belongs to two shards
    When I run the shard coverage guard expecting failure
    Then the shard coverage guard fails naming "duplicate-feature"

  Scenario: fails when a shard drops the integration exclusion
    Given a project with Cucumber shards
    And the shard "CucumberShardARunner.kt" drops the integration exclusion
    When I run the shard coverage guard expecting failure
    Then the shard coverage guard fails naming "missing-exclusion"
