# Privacy and network use

Sous keeps your recipes, kitchen, plans and history on your phone. It has no account, no server,
no analytics, no ads and no cookies, and it makes no network requests in the background. It goes
online only when you do one of three things: share a web page to it, turn on Gemini, or sign in
to ChatGPT.

## When Sous goes online

All traffic is HTTPS only, trusting only the phone's built-in certificate authorities.

| When | Host | What is sent |
| --- | --- | --- |
| You share a web page to Sous to import a recipe | The page's own site (and the site of its recipe photo) | A normal request for the page and, if it has one, its recipe photo. The request has a generic User-Agent (`Mozilla/5.0 (Linux; Android) Sous`) and no cookies, device or app identifiers. |
| Gemini is set up and turned on, and an AI feature runs | `firebasevertexai.googleapis.com` (Firebase AI Logic) | The request (see [What AI requests contain](#what-ai-requests-contain)), your project's API key and an App Check token. |
| The same | `firebaseappcheck.googleapis.com` (Firebase App Check) | This install's App Check token, exchanged for a short-lived one before each request. |
| You sign in to ChatGPT | `auth.openai.com` | The sign-in exchange after you sign in on ChatGPT's own page in your browser; later, token refreshes and, when you sign out, the revoke. |
| You're signed in to ChatGPT and an AI feature runs | `api.openai.com` | The request, with your ChatGPT sign-in. |

Gemini's requests carry no Firebase installation id and no analytics, only the Firebase
libraries' version numbers; App Check's also carry Firebase's "heartbeat" (the days the library
was used). They count toward your own Firebase project's free limits.

ChatGPT's requests are made with `store: false` and count toward your ChatGPT plan's usage
limits.

Some things happen outside Sous, in other apps:

- **Gemini Nano**'s model is downloaded by Android (AICore), not by Sous. Running it sends
  nothing anywhere.
- **Sign in with ChatGPT** and **Manage usage** open ChatGPT's pages in your browser.
- Android's own backup (below) is done by Android, to your Google account.

## What AI requests contain

AI is off until you turn on **Use AI** in Settings, and a cloud AI sends nothing until you set it
up (Gemini) or sign in (ChatGPT). Gemini also asks once before its first use, with a notice
saying what it sends. Sous always tries the on-device model first, where it can.

Each request sends only what that feature needs:

| Feature | What is sent |
| --- | --- |
| Substitutes | The missing ingredient and its amount, the recipe's name and whether it's a main or a side, and the names of what you have in stock. |
| Rubs and marinades | The protein, the cuisine, the names of what you have, the portions, and the names of your own rubs or marinades so it doesn't repeat them. |
| Recipe ideas | The kind of dish, cuisine, time limit, portions and anything you asked it to use, what you have in stock with amounts (marking what to use soon), and your recipes' names so it doesn't repeat them. |
| Recipe from photos | The page photos you chose. |
| Cooking plan (Plan it with AI in cook mode) | Each dish of the meal by name, whether it's the main or a side, its ingredient lines, steps, prep and cook minutes (or the minutes you set), its rub, glaze or sauce's name and steps, and how many minutes until you eat. Dishes go as D1, D2, never ids. |
| Ask Sous | Your chat messages and a short summary of your kitchen: item names and amounts, your recipes' names, types and cuisines, and the cuisine list. No ids, dates, ratings, history or anything about you. |

Nothing personal is sent: no name, no account, no location and no history. Sous keeps an Ask Sous
chat only while it's open and forgets it when you close it.

**Gemini's free tier.** Google may use requests on the free tier to improve its products, and
people may review them, so don't put anything private in a recipe or chat you send to AI.
Google's terms also allow only paid use for people in the EEA, Switzerland and the UK.

## What Sous stores, and where

Everything is in Sous's private storage on your phone, which other apps can't read.

| What | Where | Android backup | Export |
| --- | --- | --- | --- |
| Recipes, kitchen, plan, grocery list, history, notes, ratings, the ingredient catalog | The database (`sous.db`) | Yes | Yes |
| Settings | Sous's settings file | Yes | Yes |
| Recipe photos | Sous's photos folder | No (too big for Android's backup limit) | Yes |
| App state: when the digest and weekly reminder last ran, running cook timers | Small files of their own | No | No |
| Gemini's setup (project ID, app ID, API key) and your answer to its notice | Encrypted with an Android Keystore key, in storage Android never backs up | No | No |
| ChatGPT's sign-in tokens | The same: encrypted, never backed up | No | No |
| App Check token for this install | Firebase's own store in Sous's storage | No | No |
| Ask Sous chats | Memory only, never saved | No | No |

The Keystore keys never leave the phone, so the encrypted files are useless anywhere else. Sous
never writes Gemini's values, ChatGPT's tokens or the App Check token to the log.

**Removing them.** **Remove Gemini setup** deletes Gemini's values and your notice answer.
**Sign out** of ChatGPT deletes its tokens and revokes Sous's access (Sous stays in ChatGPT's
connected apps until you remove it there). Uninstalling Sous or clearing its data deletes
everything, including the App Check token.

## Backups and exports

- **Android backup** copies the database and settings to your Google account, as Android
  decides. Recipe photos, app state and anything to do with AI are left out. A restore brings your
  recipes back without their photos.
- **Export your data** (Settings > Your data) saves one zip file wherever you choose: all your
  data and settings, a readable Markdown file per recipe, and the recipe photos. It never contains
  Gemini's setup, ChatGPT's sign-in or the App Check token. The file isn't encrypted, so keep it
  somewhere private.
- **Import from a file** replaces everything in Sous with an export. Nothing is sent anywhere.

See [features/settings-and-data.md](features/settings-and-data.md) for how export and import work.

## Telemetry switched off

- **No analytics.** Sous has no analytics or crash reporting library and sends no usage data.
- **ML Kit.** The Google library that runs Gemini Nano would queue usage statistics for Google
  (`firebaselogging.googleapis.com`). Sous removes the part that uploads them, so nothing is
  queued or sent.
- **Firebase.** Firebase is started only when you set up Gemini, with data collection off: no
  installation id, no app id or version headers, no Analytics.
- **Web pages.** The page fetch has no cookies, no cache and a generic User-Agent, and Sous
  never logs the address you shared.

## Permissions

| Permission | Why |
| --- | --- |
| Notifications | The daily digest, the weekly plan reminder and cook timers. You can say no; the digest then shows on Today instead. |
| Alarms and reminders (exact alarms) | So the digest and cook timers arrive on time. |
| Run at startup | To put the digest, reminder and timers back after the phone restarts. |
| Internet and network state | The three uses above, and to show "Offline". |
| Foreground service | Keeps Sous running for up to 3 minutes while you sign in to ChatGPT in the browser. |

Sous asks for no camera, location, contacts or storage permission. To take a recipe photo it hands
over to your camera app, and files are picked with Android's file picker.

For how this is built, see [ARCHITECTURE.md](ARCHITECTURE.md#ai).
