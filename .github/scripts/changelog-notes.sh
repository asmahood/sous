#!/usr/bin/env bash
# Prints the release notes for one version from CHANGELOG.md (Keep a Changelog format): the
# lines after the "## [X.Y.Z]" heading, up to the next "## " heading or the first line starting
# with "[" (the link references at the end of the file), with leading and trailing blank lines
# removed. Exits 1 if the section is missing or empty.
#
# Usage: changelog-notes.sh <X.Y.Z> [CHANGELOG.md]
set -euo pipefail

version="${1:?usage: changelog-notes.sh <X.Y.Z> [CHANGELOG.md]}"
changelog="${2:-CHANGELOG.md}"

if [[ ! -f "$changelog" ]]; then
  echo "::error::$changelog not found." >&2
  exit 1
fi

notes="$(awk -v heading="## [$version]" '
  function is_heading(line) {
    # "## [X.Y.Z]" alone or followed by " - date"; not "## [X.Y.Z1]".
    return substr(line, 1, length(heading)) == heading &&
      (length(line) == length(heading) || substr(line, length(heading) + 1, 1) == " ")
  }
  found && (/^## / || /^\[/) { exit }
  found { lines[++n] = $0; next }
  is_heading($0) { found = 1 }
  END {
    if (!found) exit 2
    first = 1; while (first <= n && lines[first] ~ /^[[:space:]]*$/) first++
    last = n;  while (last >= first && lines[last] ~ /^[[:space:]]*$/) last--
    for (i = first; i <= last; i++) print lines[i]
  }
' "$changelog")" || status=$?

if [[ "${status:-0}" -eq 2 ]]; then
  echo "::error::$changelog has no '## [$version]' section." >&2
  exit 1
elif [[ "${status:-0}" -ne 0 ]]; then
  exit "$status"
fi
if [[ -z "$notes" ]]; then
  echo "::error::The '## [$version]' section of $changelog is empty." >&2
  exit 1
fi
printf '%s\n' "$notes"
