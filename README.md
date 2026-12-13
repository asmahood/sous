# Sous

A personal Android app (Pixel 9 Pro) that combines a recipe library with a pantry, fridge, and freezer inventory. It knows what's in the kitchen and what's about to expire, suggests what to cook, plans the week around batch cooking and leftovers, and builds the grocery list for whatever's missing.

## Stack

Kotlin · Jetpack Compose (Material 3) · Room · Hilt · Coroutines + Flow · DataStore · WorkManager

## Roadmap

| Milestone | Theme |
|---|---|
| MVP 1.0 | Core loop: suggest → plan → shop → put away → cook → leftovers |
| 1.1 | Pairings (rubs & marinades), substitutions, polish |
| 1.2 | Nutrition: per-serving panels, High in / caution badges, nutrition preferences |
| 1.3 | URL import, meal composition, cook mode |
| 1.4 | Waste & variety stats, export/import |
| 2.0 | AI assistant (Gemini) |

## Development

The debug build installs as **Sous Dev** (`com.asmahood.sous.debug`) next to the real app, with its own data.

For device checks of branch builds on a phone that already has Sous Dev, build with `-PsousCheck`:

```sh
./gradlew installDebug -PsousCheck
```

This installs **Sous Check** (`com.asmahood.sous.check`): the same debug build with its own database and settings, so checking a branch never changes Sous Dev's data. Builds without the property (CI, normal debug and release) are unchanged.

Debug-only deep links (`sous://…`, listed in `SousNavHost`) exist in both debug installs, so with both present name the package to skip the app chooser:

```sh
adb shell am start -a android.intent.action.VIEW -d sous://cuisines-tags -p com.asmahood.sous.check
```

How tests are written (and why they never block the main thread) is in [docs/TESTING.md](docs/TESTING.md).

## Network use

Sous goes online only when you share a web page to it: it fetches that page, and the recipe's photo, over HTTPS. There's no background traffic, no analytics and no cookies, and the request carries a generic User-Agent with no device or app identifiers.

## Changelog

What changed in each release is in [CHANGELOG.md](CHANGELOG.md). Each change adds a line under Unreleased. How to publish a release is in [RELEASING.md](RELEASING.md).

## License

[MIT](LICENSE)
