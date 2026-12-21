# Releasing Sous

Releases are published by the [Release workflow](.github/workflows/release.yml) when a version
tag `vX.Y.Z` is pushed. It checks the version and that CI passed for the tagged commit (it
doesn't run the tests again), builds the release APK with R8, signs it, verifies the signature and
publishes a GitHub release named "Sous X.Y.Z" with:

- `sous-X.Y.Z.apk`: the signed APK.
- `sous-X.Y.Z-mapping.txt`: the R8 mapping file, for reading obfuscated crash stack traces
  (Android Studio's Analyze Stack Trace or `retrace`).
- The version's CHANGELOG.md section as the release notes.

Versions follow [Semantic Versioning](https://semver.org/spec/v2.0.0.html). This is the flow used
for every release since 1.3.0.

## Steps

1. **Open a release issue** ("Release X.Y.Z") and branch from an up-to-date main:

   ```sh
   git fetch origin
   git switch -c release-X.Y.Z origin/main
   ```

2. **Bump the version.** Set `val sousVersion = "X.Y.Z"` in `app/build.gradle.kts`. versionName
   comes from it and versionCode is derived from it (major * 10000 + minor * 100 + patch), so
   there's nothing else to change. Minor and patch must stay below 100.
3. **Update the changelog.** In `CHANGELOG.md`, rename the items under `## [Unreleased]` to a
   new section `## [X.Y.Z] - YYYY-MM-DD` (today's date), leaving an empty `## [Unreleased]`
   above it. At the end of the file, point `[Unreleased]` at `vX.Y.Z...HEAD` and add
   `[X.Y.Z]: https://github.com/asmahood/sous/compare/vPREVIOUS...vX.Y.Z`.
4. **Check locally.** `.github/scripts/release-check.sh vX.Y.Z` prints `X.Y.Z` when the version
   and changelog are ready; `.github/scripts/changelog-notes.sh X.Y.Z` prints the release notes.
5. **Commit and push the branch.** One commit, `Release X.Y.Z`, with the version and the changelog
   section in its body and `Closes #<release issue>`. Push it (`git push -u origin release-X.Y.Z`)
   and wait for CI to pass on the branch.
6. **Merge to main** with a merge commit, push, and wait for CI to pass on that merge commit. The
   Release workflow refuses a commit without a successful CI run of its own, and a run on the
   release branch doesn't count: it was for a different commit.

   ```sh
   git switch main && git pull --ff-only
   git merge --no-ff release-X.Y.Z -m "Merge branch 'release-X.Y.Z'" -m "Closes #<release issue>"
   git push origin main
   gh run list --branch main --limit 1   # wait for success
   ```

7. **Tag and push** the merge commit on main:

   ```sh
   git fetch origin
   git tag vX.Y.Z origin/main
   git push origin vX.Y.Z
   ```

8. **Watch the run** in the Actions tab (Release), or with `gh run watch`. When it's done, the
   release is on the [Releases page](https://github.com/asmahood/sous/releases). The run log
   prints the signing certificate's SHA-256 digest; it must be the same for every release, since
   Android only installs an update signed with the same key.
9. **Verify the published APK.** Download it and check its signature and version:

   ```sh
   gh release download vX.Y.Z --pattern 'sous-X.Y.Z.apk' --dir /tmp/sous-release
   .github/scripts/verify-release-apk.sh /tmp/sous-release/sous-X.Y.Z.apk X.Y.Z
   ```

   The script needs `ANDROID_HOME`; it runs `apksigner verify --print-certs`, checks there is one
   signer and that versionName and versionCode match, and prints the certificate digest. Compare
   the digest with the previous release's.
10. **Install it over the previous release** on the phone and check the data is still there:
    `adb install -r /tmp/sous-release/sous-X.Y.Z.apk`. An update that fails to install with a
    signature error means the APK was signed with another key: don't uninstall the old app, which
    would delete its data.

## When the workflow fails

Nothing is published unless every step passes.

- **Tag isn't a release tag / doesn't match the app version / no CHANGELOG section:** fix the
  version or changelog on main, then delete the tag (`git push origin :refs/tags/vX.Y.Z` and
  `git tag -d vX.Y.Z`) and tag the fixed commit.
- **No successful CI run for the commit:** the tag points at a commit whose CI run on main
  failed, was cancelled or hasn't finished. If CI is still running, wait for it. If it failed for
  a real reason, fix it on main and re-tag as above. If it was cancelled or flaked, re-run it
  (Actions → CI → the run → Re-run jobs). Once it's green, run the Release workflow by hand with
  the tag (Actions → Release → Run workflow); there's no need to re-tag. The workflow only counts
  CI runs for the exact commit the tag points at.
- **Build or signature check failed:** fix it on main and re-tag as above. If the failure
  was a flake (nothing to fix), re-run the failed job, or run the workflow by hand: Actions →
  Release → Run workflow, with the tag `vX.Y.Z`.
- **A release for the tag already exists:** the workflow won't replace a published release.
  Delete the release on GitHub first if it really needs to be published again.

## Signing secrets

The workflow signs with the release key from these repository secrets (Settings → Secrets and
variables → Actions). Their values are never in the repository, in an issue or in a log.

| Secret | Contents |
| --- | --- |
| `SOUS_KEYSTORE_BASE64` | The release keystore (.jks), base64-encoded (`base64 -w0 <keystore>.jks`) |
| `SOUS_KEYSTORE_PASSWORD` | The keystore password |
| `SOUS_KEY_ALIAS` | The key's alias |
| `SOUS_KEY_PASSWORD` | The key's password |

The workflow writes the keystore and a properties file for `SOUS_RELEASE_KEYSTORE_PROPERTIES` to
the runner's temp directory and deletes them right after the build.

The keystore itself lives outside the repository, with a backup: losing it means no future update
can install over the existing app. To build a signed release locally, set the user-level Gradle
property `SOUS_RELEASE_KEYSTORE_PROPERTIES` (in `~/.gradle/gradle.properties`) to a properties file
outside the repository holding `storeFile`, `storePassword`, `keyAlias` and `keyPassword`; see the
comment above `releaseSigning` in `app/build.gradle.kts`. Without it the release build is unsigned.
