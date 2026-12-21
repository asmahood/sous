# Sous

Sous is an Android app for your recipes and your kitchen. It knows what's in your pantry,
fridge and freezer and what's about to go off, suggests what to cook, plans the week around
batch cooking and leftovers, and builds the grocery list for whatever's missing. AI is optional.
Everything stays on your phone: no account, no server, no analytics.

## Highlights

- **[Today](docs/features/today.md):** what you can make tonight from what you have, and what to
  use soon.
- **[Recipes](docs/features/recipes.md):** your library, import from a web page or photos, rubs
  and marinades, substitutions and nutrition.
- **[Kitchen](docs/features/kitchen.md):** pantry, fridge and freezer, and what needs using soon.
- **[Plan](docs/features/plan.md):** plan the week, compose a meal, and use up leftovers.
- **[Grocery](docs/features/grocery.md):** the list builds itself; put things away when you're
  home.
- **[Cooking and history](docs/features/cooking.md):** cook mode with timers, notes and ratings.
- **[Stats](docs/features/stats.md):** what you waste and how varied your cooking is.
- **[AI and Ask Sous](docs/features/ai.md):** substitutes, recipe ideas, and a cooking chat that
  knows your kitchen.

<table>
  <tr>
    <td align="center"><img src="docs/images/today.png" width="200" alt="The Today tab"><br>Today</td>
    <td align="center"><img src="docs/images/recipe.png" width="200" alt="A recipe"><br>Recipe</td>
    <td align="center"><img src="docs/images/kitchen.png" width="200" alt="The Kitchen tab"><br>Kitchen</td>
  </tr>
  <tr>
    <td align="center"><img src="docs/images/plan.png" width="200" alt="The Plan tab"><br>Plan</td>
    <td align="center"><img src="docs/images/grocery.png" width="200" alt="The Grocery tab"><br>Grocery</td>
    <td align="center"><img src="docs/images/ask-sous.png" width="200" alt="An Ask Sous chat"><br>Ask Sous</td>
  </tr>
</table>

## Install

Sous needs Android 14 or later. It isn't on Google Play.

1. **Download** `sous-X.Y.Z.apk` from the
   [latest release](https://github.com/asmahood/sous/releases/latest).
2. **Verify it** (optional, on a computer with the Android SDK build-tools):

   ```sh
   apksigner verify --print-certs sous-X.Y.Z.apk
   ```

   The certificate SHA-256 digest must be:

   ```text
   51e01a983d9b05c94e78d74f8bc3fdd65d79e21646c47b6437c1088bac1cbaa8
   ```

   (51:E0:1A:98:3D:9B:05:C9:4E:78:D7:4F:8B:C3:FD:D6:5D:79:E2:16:46:C4:7B:64:37:C1:08:8B:AC:1C:BA:A8).
   Every release is signed with this key.
3. **Install it.** Open the APK on your phone. The first time, Android asks you to allow
   installing apps from that source (your browser or file manager); allow it, then tap
   **Install**.
4. **Set up.** On first launch, a short setup asks how many people you cook for, whether you
   want the daily digest and weekly plan reminder, and helps you stock your kitchen. You can
   skip it and change everything later in Settings
   ([first launch](docs/features/settings-and-data.md#first-launch)).

**Updating:** install the new APK over the old one and your data stays. Don't uninstall first:
that deletes your data. Back it up first with **Settings > Your data > Export your data**.

## AI

AI is optional and only drafts things you check: substitutes, rubs and marinades, new recipe
ideas, recipes read from photos, and Ask Sous chats. Gemini Nano runs on supported phones and
sends nothing. For the rest, use Gemini through your own free Firebase project, or sign in with
ChatGPT to use your plan. Nothing is sent until you set one up and turn it on. Setup is in
[AI-SETUP.md](docs/AI-SETUP.md).

## Privacy

- No account, server, analytics, ads or cookies, and no background traffic.
- Sous goes online only when you share a web page to it, turn on Gemini, or sign in to ChatGPT.
- Your AI sign-in and Gemini setup are encrypted, never backed up and never exported.

Every network destination and what's sent is in [PRIVACY.md](docs/PRIVACY.md).

## Docs

- [Feature guides](docs/features/README.md): how each part of the app works.
- [AI setup](docs/AI-SETUP.md): Gemini Nano, Gemini and ChatGPT, step by step.
- [Privacy](docs/PRIVACY.md): network use, what's stored, backups and exports.
- [Architecture](docs/ARCHITECTURE.md): modules and data flow. Built with Kotlin, Jetpack
  Compose, Room, Hilt, Coroutines and WorkManager.
- [Development](docs/DEVELOPMENT.md): setup, build variants and checks.
- [Testing](docs/TESTING.md): how tests are written.
- [Releasing](RELEASING.md): publishing a release.
- [Changelog](CHANGELOG.md): what changed in each release.

## Roadmap

Shipped:

| Release | What it added |
| --- | --- |
| 1.0.0 | The core loop: suggest, plan, shop, put away, cook, leftovers |
| 1.1.0 | Pairings: rubs and marinades, substitutions, polish |
| 1.2.0 | Nutrition: per-serving panels, badges and preferences |
| 1.3.0 | Cook mode, compose a meal, import from a web page |
| 1.4.0 | Stats for waste and variety; export and import |
| 2.0.0 | AI assistant: Gemini Nano, Gemini and ChatGPT |
| 2.0.1 | Gemini moves between free models through the day |
| 2.1.0 | Ask Sous, a cooking chat that knows your kitchen |

Nothing else is planned yet. Open work is in the
[milestones](https://github.com/asmahood/sous/milestones).

## License

[MIT](LICENSE)
