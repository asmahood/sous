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

Sous goes online only when you share a web page to it, or once you sign in to ChatGPT. For a shared page it fetches that page, and the recipe's photo, over HTTPS. There's no background traffic, no analytics and no cookies, and the request carries a generic User-Agent with no device or app identifiers.

ChatGPT is optional. Nothing is sent to OpenAI until you sign in with ChatGPT in Settings > AI, and AI drafts try the on-device model first. Once you're signed in, Sous talks to `auth.openai.com` (sign-in, token refresh, sign-out) and `api.openai.com` (AI drafts), over HTTPS. It sends only what the draft needs: ingredient names and amounts, recipe text and your constraints, or the page photos you're importing. Requests are made with `store: false` and count toward your ChatGPT plan's usage limits; Plus shares a 5-hour limit with your other apps. Sign out revokes Sous's access. Sous stays in your ChatGPT connected apps until you remove it there.

## Privacy

If you sign in with ChatGPT, you sign in on ChatGPT's own page in your browser, and Sous never sees your password. Its tokens are encrypted with an Android Keystore key, stored where Android backups don't reach, and never included in an export or written to the log. Signing out deletes them.

## Changelog

What changed in each release is in [CHANGELOG.md](CHANGELOG.md). Each change adds a line under Unreleased. How to publish a release is in [RELEASING.md](RELEASING.md).

## License

[MIT](LICENSE)
