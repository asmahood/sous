#!/usr/bin/env bash
# Tests for release-check.sh, changelog-notes.sh and require-ci-success.sh. Run from anywhere:
#   .github/scripts/test-release-scripts.sh
set -uo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
root="$(cd "$here/../.." && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
failures=0

pass() { echo "ok   - $1"; }
fail() { echo "FAIL - $1"; failures=$((failures + 1)); }

# expect_ok <name> <expected stdout> <command...>
expect_ok() {
  local name="$1" expected="$2" actual
  shift 2
  if actual="$("$@" 2> "$tmp/stderr")" && [[ "$actual" == "$expected" ]]; then
    pass "$name"
  else
    fail "$name"
    printf '  expected: %q\n  actual:   %q\n  stderr:   %s\n' "$expected" "$actual" "$(cat "$tmp/stderr")"
  fi
}

# expect_fail <name> <expected stderr substring> <command...>
expect_fail() {
  local name="$1" expected="$2"
  shift 2
  if "$@" > /dev/null 2> "$tmp/stderr"; then
    fail "$name (succeeded)"
  elif grep -qF -- "$expected" "$tmp/stderr"; then
    pass "$name"
  else
    fail "$name"
    printf '  expected stderr to contain: %s\n  stderr: %s\n' "$expected" "$(cat "$tmp/stderr")"
  fi
}

check="$here/release-check.sh"
notes="$here/changelog-notes.sh"
require_ci="$here/require-ci-success.sh"

cat > "$tmp/changelog.md" <<'MD'
# Changelog

## [Unreleased]

- Not released yet.

## [1.2.0] - 2027-01-05

### Added

- Something new.
- [A link](https://example.com) inside a line.

## [1.1.0] - 2026-12-20

## [1.0.01] - 2026-12-15

- Wrong version, looks similar.

## [1.0.0] - 2026-12-10

The first release.

### Added

- Everything.

[Unreleased]: https://github.com/asmahood/sous/compare/v1.2.0...HEAD
[1.2.0]: https://github.com/asmahood/sous/releases/tag/v1.2.0
MD

gradle() { printf '%s\n' "$@" > "$tmp/build.gradle.kts"; }

# changelog-notes.sh
expect_ok "notes end at the next heading" "$(printf '### Added\n\n- Something new.\n- [A link](https://example.com) inside a line.')" \
  "$notes" 1.2.0 "$tmp/changelog.md"
expect_ok "notes of the last section end at the link references" "$(printf 'The first release.\n\n### Added\n\n- Everything.')" \
  "$notes" 1.0.0 "$tmp/changelog.md"
expect_ok "a similar version doesn't match" "- Wrong version, looks similar." "$notes" 1.0.01 "$tmp/changelog.md"
expect_fail "missing section" "has no '## [9.9.9]' section" "$notes" 9.9.9 "$tmp/changelog.md"
expect_fail "empty section" "section of $tmp/changelog.md is empty" "$notes" 1.1.0 "$tmp/changelog.md"
expect_fail "missing changelog" "not found" "$notes" 1.0.0 "$tmp/nope.md"
expect_fail "version is only a prefix" "has no '## [1.0]' section" "$notes" 1.0 "$tmp/changelog.md"

# release-check.sh
gradle 'val sousCheck = false' 'val sousVersion = "1.2.0"' 'versionName = sousVersion'
expect_ok "tag matches version and changelog" "1.2.0" "$check" v1.2.0 "$tmp/build.gradle.kts" "$tmp/changelog.md"
expect_fail "tag doesn't match version" "Tag v1.0.0 doesn't match the app version 1.2.0" \
  "$check" v1.0.0 "$tmp/build.gradle.kts" "$tmp/changelog.md"
for tag in 1.2.0 v1.2 v1.2.0-rc1 v1.2.0.1 vx.y.z "v1.2.0 " refs/tags/v1.2.0; do
  expect_fail "malformed tag '$tag'" "isn't a release tag" "$check" "$tag" "$tmp/build.gradle.kts" "$tmp/changelog.md"
done
gradle 'val sousVersion = "9.9.9"'
expect_fail "version without a changelog section" "has no '## [9.9.9]' section" \
  "$check" v9.9.9 "$tmp/build.gradle.kts" "$tmp/changelog.md"
gradle 'val sousVersion = "1.1.0"'
expect_fail "version with an empty changelog section" "is empty" \
  "$check" v1.1.0 "$tmp/build.gradle.kts" "$tmp/changelog.md"
gradle 'versionName = "1.2.0"'
expect_fail "no sousVersion line" "found 0" "$check" v1.2.0 "$tmp/build.gradle.kts" "$tmp/changelog.md"
gradle 'val sousVersion = "1.2.0"' '// val sousVersion = "1.0.0"' 'val sousVersion = "1.0.0"'
expect_fail "two sousVersion lines" "found 2" "$check" v1.2.0 "$tmp/build.gradle.kts" "$tmp/changelog.md"
expect_fail "missing gradle file" "not found" "$check" v1.2.0 "$tmp/nope.kts" "$tmp/changelog.md"

# The real files: the current version has a changelog section.
version="$(sed -nE 's/^val sousVersion = "([^"]*)"$/\1/p' "$root/app/build.gradle.kts")"
expect_ok "repo version v$version passes the guard" "$version" \
  "$check" "v$version" "$root/app/build.gradle.kts" "$root/CHANGELOG.md"
if "$notes" "$version" "$root/CHANGELOG.md" > "$tmp/notes.md" && [[ -s "$tmp/notes.md" ]] && ! grep -q '^## \|^\[' "$tmp/notes.md"; then
  pass "repo notes for $version have no headings or link references"
else
  fail "repo notes for $version have no headings or link references"
fi

# require-ci-success.sh, with a stub gh first on PATH. It records its arguments and prints
# $STUB_GH_OUT, or fails when STUB_GH_FAIL is set.
mkdir -p "$tmp/bin"
cat > "$tmp/bin/gh" <<'SH'
#!/usr/bin/env bash
printf '%s\n' "$@" > "$STUB_GH_ARGS"
if [[ -n "${STUB_GH_FAIL:-}" ]]; then
  echo "HTTP 404: Not Found" >&2
  exit 1
fi
printf '%s\n' "$STUB_GH_OUT"
SH
chmod +x "$tmp/bin/gh"
sha=0123456789abcdef0123456789abcdef01234567
stub() { env PATH="$tmp/bin:$PATH" GH_REPO=owner/repo STUB_GH_ARGS="$tmp/gh-args" "$@"; }
expect_ok "commit with a successful CI run" "CI passed for $sha." stub STUB_GH_OUT=1 "$require_ci" "$sha"
if grep -qxF "repos/owner/repo/actions/workflows/ci.yml/runs?head_sha=$sha&status=success&per_page=1" "$tmp/gh-args" &&
  grep -qxF -- "--jq" "$tmp/gh-args"; then
  pass "queries ci.yml runs for the commit with status=success"
else
  fail "queries ci.yml runs for the commit with status=success"
  printf '  gh args: %s\n' "$(cat "$tmp/gh-args")"
fi
expect_ok "several successful CI runs" "CI passed for $sha." stub STUB_GH_OUT=3 "$require_ci" "$sha"
expect_fail "commit without a successful CI run" "Commit $sha has no successful CI run" \
  stub STUB_GH_OUT=0 "$require_ci" "$sha"
expect_fail "GitHub API failure" "Couldn't look up CI runs for commit $sha" \
  stub STUB_GH_FAIL=1 "$require_ci" "$sha"
expect_fail "unexpected API output" "Unexpected CI run count" stub STUB_GH_OUT=null "$require_ci" "$sha"
expect_fail "missing sha" "usage: require-ci-success.sh" stub STUB_GH_OUT=1 "$require_ci"
expect_fail "short sha" "isn't a full commit SHA" stub STUB_GH_OUT=1 "$require_ci" 0123456
expect_fail "missing GH_REPO" "GH_REPO" env -u GH_REPO PATH="$tmp/bin:$PATH" STUB_GH_ARGS="$tmp/gh-args" \
  STUB_GH_OUT=1 "$require_ci" "$sha"

if [[ $failures -gt 0 ]]; then
  echo "$failures failed"
  exit 1
fi
echo "all passed"
