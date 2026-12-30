#!/usr/bin/env bash
#
# Local development loop for the conventions build-logic (source development
# at a constant version, no release, no bump).
#
# Iterates on `build.*` sources while keeping version 0.0.61:
#   1. refuse version drift and any remote publication request;
#   2. purge ONLY the downloaded Gradle cache entries for
#      `education.cccp.build*` / `conventions-plugin` + plugin markers at the
#      current version, so the locally published artefact wins (never touches
#      the rest of the Gradle cache nor ~/.m2);
#   3. compile the build logic (compilation gates only, no tests);
#   4. publish to mavenLocal (offline, same constant version).
#
# Local = Build, Tests = CI. No tag, no Sonatype, no Plugin Portal, no train.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PLUGIN_DIR="$ROOT/conventions-plugin"
cd "$PLUGIN_DIR"

EXPECTED_VERSION="0.0.61"
GRADLE_USER_HOME_DIR="${GRADLE_USER_HOME:-$HOME/.gradle}"
CACHE_ROOT="$GRADLE_USER_HOME_DIR/caches/modules-2/files-2.1"
M2_REPO="${M2_REPO:-$HOME/.m2/repository}"

usage() {
  cat <<'EOF'
Usage: ci/dev-local.sh [--help]

Runs the local conventions build-logic loop at the frozen version 0.0.61:
purge targeted downloaded cache -> compile gates -> publishToMavenLocal.

Refused (exit 2): version mismatch, remote publication, tag/release/train.
EOF
}

if [[ "${1:-}" == "--help" || "${1:-}" == "-h" ]]; then
  usage
  exit 0
fi

# Reject any remote-publication / release / bump request explicitly.
for arg in "$@"; do
  case "$arg" in
    publishPlugins|publishAggregationToCentralPortal|publishToMavenCentral|publishAndReleaseToMavenCentral|publishAllPublicationsToMavenCentralRepository|publishAllPublicationsToCentralPortal|release|tag|train|workspaceTrain|workspaceBump|-Pchannel=jitpack)
      printf 'refused: remote publication/release requested (%s). Use ci/dev-local.sh only for local build-logic development.\n' "$arg" >&2
      exit 2
      ;;
    -Pversion=*|--project-prop=version=*)
      printf 'refused: version override requested (%s). The local loop keeps version %s (no bump).\n' "$arg" "$EXPECTED_VERSION" >&2
      exit 2
      ;;
    *)
      printf 'unsupported argument: %s\n' "$arg" >&2
      usage >&2
      exit 2
      ;;
  esac
done

if [[ "${CCCP_PUBLISH:-}" == "true" ]]; then
  printf 'refused: CCCP_PUBLISH=true requests a release publication; unset it for the local loop.\n' >&2
  exit 2
fi

# The version is the default literal in conventions-plugin/build.gradle.kts.
detected_version="$(sed -n 's/.*versionProperty\.getOrElse("\([^"]*\)").*/\1/p' "$PLUGIN_DIR/build.gradle.kts" | head -n 1)"
if [[ -z "$detected_version" ]]; then
  printf 'error: could not read the default version from conventions-plugin/build.gradle.kts\n' >&2
  exit 1
fi
if [[ "$detected_version" != "$EXPECTED_VERSION" ]]; then
  printf 'refused: version drift detected (found %s, expected %s). The local loop never bumps.\n' "$detected_version" "$EXPECTED_VERSION" >&2
  exit 2
fi

VERSION="$detected_version"

# ── 1. Targeted purge of downloaded convention artefacts at $VERSION ──────────
purged=0
purged_paths=()
if [[ -d "$CACHE_ROOT" ]]; then
  while IFS= read -r group_dir; do
    [[ -n "$group_dir" ]] || continue
    while IFS= read -r artifact_dir; do
      [[ -n "$artifact_dir" ]] || continue
      version_dir="$artifact_dir/$VERSION"
      if [[ -d "$version_dir" ]]; then
        rm -rf -- "$version_dir"
        purged=$((purged + 1))
        purged_paths+=("$version_dir")
      fi
      # Remove the now-empty artifact directory, never the cache root.
      rmdir -- "$artifact_dir" 2>/dev/null || true
    done < <(find "$group_dir" -mindepth 1 -maxdepth 1 -type d 2>/dev/null | sort)
    rmdir -- "$group_dir" 2>/dev/null || true
  done < <(find "$CACHE_ROOT" -mindepth 1 -maxdepth 1 -type d -name 'education.cccp.build*' 2>/dev/null | sort)
fi

printf 'purge: %d targeted cache entr%s removed for version %s\n' \
  "$purged" "$([[ $purged -eq 1 ]] && printf 'y' || printf 'ies')" "$VERSION"
for p in "${purged_paths[@]:-}"; do
  [[ -n "$p" ]] && printf '  - %s\n' "$p"
done

# ── 2. Compilation gates only (no tests) ─────────────────────────────────────
printf 'compile: gates (compileKotlin compileTestKotlin compileFunctionalTestKotlin validatePlugins --offline -q)\n'
./gradlew compileKotlin compileTestKotlin compileFunctionalTestKotlin validatePlugins --offline -q

# ── 3. Publish to mavenLocal only (never remote) ─────────────────────────────
printf 'publish: publishToMavenLocal --offline -q\n'
./gradlew publishToMavenLocal --offline -q

# ── 4. Post-checks and summary ───────────────────────────────────────────────
local_jar="$M2_REPO/education/cccp/build/conventions-plugin/$VERSION/conventions-plugin-$VERSION.jar"
local_pom="$M2_REPO/education/cccp/build/conventions-plugin/$VERSION/conventions-plugin-$VERSION.pom"
if [[ ! -f "$local_jar" || ! -f "$local_pom" ]]; then
  printf 'error: local maven publication missing for %s (%s)\n' "$VERSION" "$local_jar" >&2
  exit 1
fi

remaining=0
if [[ -d "$CACHE_ROOT" ]]; then
  remaining="$(find "$CACHE_ROOT" -mindepth 1 -maxdepth 1 -type d -name 'education.cccp.build*' \
    -exec find {} -mindepth 2 -maxdepth 2 -type d -name "$VERSION" \; 2>/dev/null | wc -l | tr -d ' ')"
fi

cat <<EOF
── dev-local summary ───────────────────────────────────────────────────────
version          : $VERSION (unchanged, no bump)
cache root       : $CACHE_ROOT
cache purged     : $purged entr$( [[ $purged -eq 1 ]] && printf 'y' || printf 'ies' )
cache remaining  : $remaining downloaded education.cccp.build* entr$( [[ $remaining -eq 1 ]] && printf 'y' || printf 'ies' ) at $VERSION
local artefact   : $local_jar
remote publish   : none (no Sonatype, no Plugin Portal, no tag, no train)
tests            : not run locally (Local = Build, Tests = CI)
────────────────────────────────────────────────────────────────────────────
EOF
