# Developing Sous

How to set up, build, check and merge a change. How the code is organised is in
[ARCHITECTURE.md](ARCHITECTURE.md), how tests are written in [TESTING.md](TESTING.md), and how a
release is published in [RELEASING.md](../RELEASING.md).

## Setup

- **JDK 21.** The code targets Java 17 and the unit tests run on Java 21 (Robolectric needs it).
  Both are Gradle toolchains: Gradle uses installed JDKs and downloads missing ones (foojay
  resolver). Run Gradle itself with JDK 21.
- **Android SDK** with platform 37 (compile and target SDK 37, min SDK 34) and recent build-tools.
  Android Studio is optional; everything below works from the command line.
- **`local.properties`** in the repository root with `sdk.dir=<path to your Android SDK>`. It's
  gitignored. Android Studio writes it for you.
- **Python 3.10+** and pytest, only for the seed catalog tools (see [tools/README.md](../tools/README.md)).

Nothing else is needed to build. No API key, Firebase file or signing key is in the repository:
AI is set up on the phone, and release signing is optional (see [RELEASING.md](../RELEASING.md)).

## Build variants

| Name on the phone | Package | Built with | Use |
| --- | --- | --- | --- |
| **Sous** | `com.asmahood.sous` | `./gradlew :app:assembleRelease` | The real app. R8 (minify and resource shrinking). Signed only when the release keystore is set up; otherwise the APK is unsigned. Published by the Release workflow. |
| **Sous Dev** | `com.asmahood.sous.debug` | `./gradlew installDebug` | Everyday development. Debug build with deep links and debug tools. |
| **Sous Check** | `com.asmahood.sous.check` | `./gradlew installDebug -PsousCheck` | Checking a branch on a phone that already has Sous Dev. The same debug build under another package. |

Each package has its own database, settings and backup, so a debug build never touches the real
app's data, and checking a branch on Sous Check never changes Sous Dev's. Their launcher icons
differ too: indigo for Sous, plum for Sous Dev, green for Sous Check. `-PsousCheck=false`, or no
property (CI, normal builds), leaves it off.

Room refuses to open a database without a migration path, so installing an older debug build over
a newer one fails to open rather than wiping data. Uninstall that app (losing its data) or install
a build at least as new.

## Debug tools

These exist in debug builds (Sous Dev and Sous Check) only. With both installed, name the package
with `-p` (for `am start`) so Android doesn't ask which app to use.

### Deep links

Screens can be opened directly with `adb shell am start -a android.intent.action.VIEW -d <link>`,
for example:

```sh
adb shell am start -a android.intent.action.VIEW -d sous://cuisines-tags -p com.asmahood.sous.debug
```

| Link | Opens |
| --- | --- |
| `sous://settings` | Settings |
| `sous://stats` | Stats |
| `sous://ask-sous` | Ask Sous |
| `sous://cuisines-tags` | Cuisines & tags |
| `sous://digest` | The daily digest |
| `sous://recipe/<recipeId>` | A recipe (`?mealId=<id>` as opened from a planned meal) |
| `sous://recipes-using/<ingredientId>` | Recipes using an ingredient |
| `sous://mark-cooked?recipeId=<id>&portions=<n>` | Mark cooked (or `?mealId=<id>` for a planned meal) |
| `sous://cook?recipeId=<id>&portions=<n>` | Cook mode (or `?mealId=<id>`) |
| `sous://compose-meal` | Compose a meal; optional `cuisineId`, `mainId`, `date=<yyyy-mm-dd>&mealType=<LUNCH\|DINNER>` |

The links are declared in `app/src/debug/AndroidManifest.xml` and their routes in `SousNavHost`.
Put the link in quotes when it has a `&`.

### Debug broadcasts

`<package>` is `com.asmahood.sous.debug` or `com.asmahood.sous.check`.

| Command | Does |
| --- | --- |
| `adb shell am broadcast -n <package>/com.asmahood.sous.notifications.digest.DigestDebugReceiver` | Runs the daily digest now, even if it already ran today or is off. |
| `adb shell am broadcast -n <package>/com.asmahood.sous.notifications.nudge.NudgeDebugReceiver` | Posts the weekly plan-your-week nudge now, even if it's off, already ran or the week is planned. |
| `adb shell am broadcast -n <package>/com.asmahood.sous.ai.AiDebugReceiver …` | Sends one AI request through the router and shows the drafts in logcat (tag `AiDebug`) and a toast. Run it with Sous in the foreground. |

`AiDebugReceiver` extras:

- Substitutes (default): `--es missing buttermilk --es recipe Pancakes --es stock "milk,lemon,plain yogurt,white vinegar"`
- Rubs: `--ez rubs true --es protein chicken --es stock "<spices>"`
- Chat: `--ez chat true --es ask "What can I make tonight?"` sends one chat turn about a made-up
  kitchen (no real data) and logs the reply and each card.
- `--ei gemini_delay 75` sends nothing: it holds Gemini's next request for 75 seconds, once, so an
  AI sheet shows its slow-wait text and, past the attempt timeout, the retry.

### Debug rows in Settings

Settings > AI has **Test Gemini (debug)** (once Gemini is set up and turned on) and **Test ChatGPT
(debug)** (once signed in). The router tries the on-device model first, so these are the way to
reach a cloud provider directly. Gemini's test sends one fixed recipe-ideas request and one photo
of a drawn recipe card; ChatGPT's sends one fixed substitutes request.

### AI on a debug build

Gemini is set up on each install in Settings > AI, with the values of a Firebase Android app
registered for **that package**. Sous Dev and Sous Check each need their own app entry in the
Firebase project (the same `google-services.json` can hold all of them), and each install's App
Check debug secret, shown in Settings, must be registered in the Firebase console. Never commit a
`google-services.json`, an API key or an App Check secret, and never paste them into an issue or
log. ChatGPT needs only a sign-in. Gemini Nano needs a supported phone with AICore.

## Tests and checks

How tests are written, and the rules they follow, is in [TESTING.md](TESTING.md). Run the tests
for what you changed; CI runs everything.

```sh
./gradlew assembleDebug lintDebug                                   # build and lint
./gradlew :app:testDebugUnitTest --tests '*RecipeDetail*'           # app tests (JVM, Robolectric)
./gradlew :engine:test --tests '*Matcher*'                          # engine tests (JUnit 5)
./gradlew :engine:koverVerify                                       # engine coverage gate (90% lines)
.venv/bin/pytest tools/                                             # seed tools (see tools/README.md)
python3 -I tools/build_seed.py --check                              # committed seed db is up to date
.github/scripts/test-release-scripts.sh                             # release script tests
```

- **Lint** runs on the debug variant (`lintDebug`). Fix new warnings rather than baselining them.
- **No compiler warnings.** Both modules set `allWarningsAsErrors`, so a new warning fails the build.
- **Timeouts.** Every test has a 60 s limit, `runTest` gives up after 30 s, and the app's Gradle
  `Test` task stops after 20 minutes (TESTING.md rule 7).
- The app's unit tests spread across forks (half the CPU cores), so a full local run is heavy:
  prefer `--tests`.

## CI

[`.github/workflows/ci.yml`](../.github/workflows/ci.yml) runs on every push to any branch (and on
pull requests). Its jobs run in parallel, each on its own runner:

| Job | Runs | Timeout |
| --- | --- | --- |
| Debug build and unit tests | `./gradlew assembleDebug testDebugUnitTest` | 15 min |
| Lint (debug) | `./gradlew lintDebug` | 15 min |
| Release build (R8, unsigned) | `./gradlew :app:assembleRelease`, so missing R8 keep rules show up | 15 min |
| Engine tests and coverage gate | `./gradlew :engine:test :engine:koverVerify :engine:koverHtmlReport` | 10 min |
| Seed tools | `pytest tools/`, the release script tests, `build_seed.py --check` | 10 min |

- The Gradle jobs install JDK 17 and 21 (21 is the default). Gradle caches are saved by runs on
  main and only read by branch runs.
- A newer push to a branch cancels that branch's running CI. Runs on main always finish: the
  Release workflow needs a successful run for the exact commit it releases.
- Test, lint and coverage reports are uploaded as artifacts for 7 days.
- Tags don't run CI; [`release.yml`](../.github/workflows/release.yml) runs on a `vX.Y.Z` tag (see
  [RELEASING.md](../RELEASING.md)).

## Branches and merging

- **One branch per issue**, from `main`, named `<issue>-<short-slug>` (`358-ask-sous-a11y`).
- **Conventional commits** with the issue as the scope: `feat(#358): …`, `fix(#358): …`, `test(#358): …`, `refactor(#358): …`, `docs(#358): …`. A release commit is `Release X.Y.Z`.
- **History is never rewritten:** no rebase, amend, squash or force-push on a pushed branch. Review
  comments are addressed with new commits.
- **Bring `main` in only when needed:** when the branch conflicts with it, or the merged result
  wouldn't build or pass. Check with a trial merge
  (`git merge --no-commit --no-ff origin/main`, then `git merge --abort`), and merge with
  `git merge origin/main` (a merge commit).
- **Merging to main** is a merge commit: `git merge --no-ff <branch>`, message
  `Merge branch '<branch>'` with `Closes #<issue>` in the body. Wait for CI on the branch first.
- **Changelog:** every change a user would notice adds one line under `## [Unreleased]` in
  [CHANGELOG.md](../CHANGELOG.md), under Added, Changed or Fixed. Internal changes (tests, CI,
  docs, refactoring) add none.
- **Schema changes** follow the migration rule in [ARCHITECTURE.md](ARCHITECTURE.md#the-database).
- **Seed changes** rebuild and commit `sous-seed.db`, and bump `seed/VERSION` when existing
  installs should get them (see [tools/README.md](../tools/README.md)).
- **Never commit secrets:** keystores, passwords, API keys, tokens, `google-services.json` or App
  Check secrets.
