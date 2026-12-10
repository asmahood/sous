#!/usr/bin/env bash
# Release guard: checks that a commit has a successful CI run (the CI workflow, ci.yml), so the
# Release workflow doesn't have to run the tests again. Needs gh with a token that can read
# Actions (GH_TOKEN) and the repository in GH_REPO (owner/name).
#
# Usage: require-ci-success.sh <commit sha>
set -euo pipefail

sha="${1:?usage: require-ci-success.sh <commit sha>}"
repo="${GH_REPO:?set GH_REPO to owner/name}"

fail() {
  echo "::error::$*" >&2
  exit 1
}

sha_re="^[0-9a-f]{40}$"
[[ "$sha" =~ $sha_re ]] || fail "'$sha' isn't a full commit SHA."

query="repos/$repo/actions/workflows/ci.yml/runs?head_sha=$sha&status=success&per_page=1"
count="$(gh api "$query" --jq .total_count 2> /dev/null)" ||
  fail "Couldn't look up CI runs for commit $sha (GitHub API request failed)."
count_re="^[0-9]+$"
[[ "$count" =~ $count_re ]] || fail "Unexpected CI run count '$count' for commit $sha."

if [[ "$count" -eq 0 ]]; then
  fail "Commit $sha has no successful CI run. Wait for CI (ci.yml) to pass for this commit on main, or re-run it, then run the Release workflow again (see RELEASING.md)."
fi

echo "CI passed for $sha."
