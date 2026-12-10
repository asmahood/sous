#!/usr/bin/env bash
# Release guard: checks that a tag is vX.Y.Z, that X.Y.Z is the app's version (sousVersion in
# app/build.gradle.kts, which sets versionName and versionCode) and that CHANGELOG.md has a
# non-empty "## [X.Y.Z]" section. Prints X.Y.Z on success.
#
# Usage: release-check.sh <tag> [app/build.gradle.kts] [CHANGELOG.md]
set -euo pipefail

tag="${1:?usage: release-check.sh <tag> [build.gradle.kts] [CHANGELOG.md]}"
gradle_file="${2:-app/build.gradle.kts}"
changelog="${3:-CHANGELOG.md}"
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

fail() {
  echo "::error::$*" >&2
  exit 1
}

[[ "$tag" =~ ^v([0-9]+\.[0-9]+\.[0-9]+)$ ]] || fail "Tag '$tag' isn't a release tag (vX.Y.Z)."
version="${BASH_REMATCH[1]}"

[[ -f "$gradle_file" ]] || fail "$gradle_file not found."
mapfile -t versions < <(sed -nE 's/^[[:space:]]*val sousVersion = "([^"]*)".*$/\1/p' "$gradle_file")
[[ ${#versions[@]} -eq 1 ]] ||
  fail "Expected one 'val sousVersion = \"X.Y.Z\"' line in $gradle_file, found ${#versions[@]}."
[[ "${versions[0]}" == "$version" ]] ||
  fail "Tag $tag doesn't match the app version ${versions[0]} (sousVersion in $gradle_file)."

"$here/changelog-notes.sh" "$version" "$changelog" > /dev/null

echo "$version"
