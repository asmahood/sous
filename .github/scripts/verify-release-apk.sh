#!/usr/bin/env bash
# Checks a release APK before it's published: the signature verifies (apksigner), there is
# exactly one signer, and the APK's versionName and versionCode match X.Y.Z (versionCode is
# major * 10000 + minor * 100 + patch). Prints only the signing certificate's SHA-256 digest.
#
# Usage: verify-release-apk.sh <apk> <X.Y.Z>   (needs ANDROID_HOME or ANDROID_SDK_ROOT)
set -euo pipefail

apk="${1:?usage: verify-release-apk.sh <apk> <X.Y.Z>}"
version="${2:?usage: verify-release-apk.sh <apk> <X.Y.Z>}"

fail() {
  echo "::error::$*" >&2
  exit 1
}

[[ -f "$apk" ]] || fail "$apk not found."
[[ "$version" =~ ^([0-9]+)\.([0-9]+)\.([0-9]+)$ ]] || fail "'$version' isn't X.Y.Z."
version_code=$((10#${BASH_REMATCH[1]} * 10000 + 10#${BASH_REMATCH[2]} * 100 + 10#${BASH_REMATCH[3]}))

sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
[[ -n "$sdk" ]] || fail "ANDROID_HOME isn't set."
build_tools="$(find "$sdk/build-tools" -mindepth 1 -maxdepth 1 -type d -printf '%f\n' 2>/dev/null | sort -V | tail -n 1)"
[[ -n "$build_tools" ]] || fail "No Android build-tools found under $sdk."
apksigner="$sdk/build-tools/$build_tools/apksigner"
aapt2="$sdk/build-tools/$build_tools/aapt2"

if ! certs="$("$apksigner" verify --print-certs "$apk" 2>&1)"; then
  echo "$certs" >&2
  fail "$apk isn't signed or its signature doesn't verify."
fi
# One line per signer and scheme: "Signer #1 certificate SHA-256 digest: …" or, depending on the
# apksigner version and signature schemes, "V2 Signer: certificate SHA-256 digest: …".
digests="$(sed -nE 's/^(V[0-9.]+ )?Signer( #[0-9]+)?:? certificate SHA-256 digest: ([0-9a-f]+)$/\3/p' <<< "$certs" | sort -u)"
[[ -n "$digests" && "$(wc -l <<< "$digests")" -eq 1 ]] || fail "Expected exactly one signing certificate in $apk."

badging="$("$aapt2" dump badging "$apk")"
grep -q "versionName='$version'" <<< "$badging" || fail "$apk's versionName isn't $version."
grep -q "versionCode='$version_code'" <<< "$badging" || fail "$apk's versionCode isn't $version_code."

echo "Signing certificate SHA-256 digest: $digests"
