# Setting up AI

Sous works without AI. AI only drafts things for you to check (substitutes, rubs, marinades and
sauces, Ask AI in the seasoning picker, recipe ideas, a recipe read from photos, cooking plans, and Ask Sous chats), and nothing is saved until you
save it. What each feature does is in [features/ai.md](features/ai.md); what is sent where is in
[PRIVACY.md](PRIVACY.md).

There are three AI providers, and you can use any mix of them:

| Provider | Runs | Costs | Does |
| --- | --- | --- | --- |
| **Gemini Nano** | On this phone | Free, nothing leaves the phone | Substitutes, Suggest a rub, marinade or sauce |
| **Gemini** | Online, through your own Firebase project | Free tier, no billing account | Everything |
| **ChatGPT** | Online, through your ChatGPT plan | Counts toward your plan's usage | Everything |

Sous always tries Gemini Nano first, then your **Preferred cloud AI**, then the other one.

Everything starts in **Settings > AI**. Turn on **Use AI** first. Each provider then has its own
row showing its status, for example "On this phone · Ready" or "Online · Not set up".

## Gemini Nano

Gemini Nano is Google's on-device model, run by Android's AICore. It only works on phones that
support it, such as recent Pixels. On other phones its row says "Not available on this phone".

1. In **Settings > AI**, turn on **Use AI**.
2. On the **Gemini Nano** row, tap **Download**. The row shows "Downloading" and then "Ready".
   The model is downloaded by Android, not by Sous, and can take a while.

Good to know:

- Gemini Nano only works while Sous is open on screen.
- Android limits how much it can run to save battery. When it says "Limit reached, try again
  later", Sous moves on to your cloud AI if you've set one up.
- It has a small memory, so long requests go straight to the cloud AI.

## Gemini

Gemini runs in your own Firebase project, on the no-cost tier of Google's Gemini Developer API.
No key ships with Sous: you create the project once and load its settings on the phone. It takes
about 20 minutes.

You need a Google account and a computer with a web browser.

### 1. Create a Firebase project (no billing)

1. Open the [Firebase console](https://console.firebase.google.com/) and create a project.
2. You can turn off Google Analytics for it: Sous doesn't use it.
3. Keep the project on the free **Spark** plan. **Don't add a billing account** and don't
   upgrade to Blaze. Without billing, Google can't charge you anything: once a free limit is
   reached, requests stop until it resets.

### 2. Turn on Firebase AI Logic

1. In the project, open **AI Logic** (under Build, or AI) and click **Get started**.
2. Choose the **Gemini Developer API** (the no-cost one), not Vertex AI.
3. Firebase makes a Gemini API key for the project and keeps it on its servers. You don't need it
   and shouldn't copy it anywhere.

### 3. Add the Android apps

Add an Android app for each Sous you'll use (**Project settings > Your apps > Add app > Android**):

| App | Package name | SHA-1 |
| --- | --- | --- |
| Sous (the release APK) | `com.asmahood.sous` | `DF:D4:BC:39:4F:57:06:55:6C:E8:77:89:BB:53:0B:00:04:45:DD:8D` |
| Sous Dev (only if you build Sous yourself) | `com.asmahood.sous.debug` | Your own, see below |

The release SHA-1 is the fingerprint of the key that signs every Sous release, so it's the same
for everyone. A debug build is signed with your own computer's debug key, so compute its SHA-1:

```sh
keytool -list -v -alias androiddebugkey -storepass android \
  -keystore ~/.android/debug.keystore | grep SHA1
```

(If you also use **Sous Check** from [DEVELOPMENT.md](DEVELOPMENT.md), add
`com.asmahood.sous.check` with the same debug SHA-1.)

Then download **google-services.json** from Project settings. One file holds every app you added,
and you can put it on your phone (for example in Downloads).

### 4. Load the settings on the phone

1. In **Settings > AI**, on the **Gemini** row, tap **Set up**.
2. Tap **Choose google-services.json** and pick the file, or tap **Enter the values** and type
   the **Project ID**, **App ID** and **API key** from it.
3. The values stay on this phone. If the file says "That file has no app for
   com.asmahood.sous", add that package in step 3 and download the file again.
4. Tap **Turn on**. Sous shows a one-time notice, **Use Gemini?**, saying what is sent and that
   Google's free tier may use it. Tap **Turn on** to accept, or **Not now**.

### 5. Register this phone's App Check token

App Check makes sure only your phones can use your project, even though anyone can download
the Sous APK. Each Sous install makes its own token.

1. In **Settings > AI**, under Gemini, find **App Check token** and tap **Copy**.
2. In the Firebase console, open **App Check > Apps**, open the menu of the app for this install
   (Sous or Sous Dev), choose **Manage debug tokens** and add a token: give it a name such as
   "My phone, Sous" and paste the value.
3. Open **App Check > APIs**, select **Firebase AI Logic** and click **Enforce**. From then on,
   phones whose token isn't registered are refused. It can take up to about 15 minutes to apply.

Repeat 1 and 2 for every phone and every Sous install. Reinstalling Sous or clearing its data
makes a new token, which you register again (and you can delete the old one).

The token works like a password for your project: don't share it or post it anywhere.

### 6. Restrict the API key

The API key in google-services.json is not a secret in the usual sense (it's in the file on your
phone), so lock down what it can do.

1. Open the [Google Cloud console's Credentials page](https://console.cloud.google.com/apis/credentials)
   for the same project and open the Android key that Firebase made ("Android key (auto created
   by Firebase)").
2. Under **Application restrictions**, choose **Android apps** and add each app from step 3 with
   its package name and SHA-1 (the release one above, and your own debug SHA-1 for Sous Dev).
3. Under **API restrictions**, choose **Restrict key** and select only:
   - **Firebase AI Logic API**
   - **Firebase App Check API**
4. Save. Changes can take a few minutes.

### 7. Lower the per-user rate limit

Firebase AI Logic limits how many requests each user can make per minute (100 by default). Sous
needs far fewer, so a lower limit stops a stuck or misused install from using up the day's free
requests.

In the Google Cloud console, open **APIs & Services > Firebase AI Logic API > Quotas & System
Limits**, find the per-user requests-per-minute limit and lower it, for example to 10.

### 8. Free-tier limits and which model answers

Each Gemini model has its own free daily allowance, so Sous tries several in turn. At the time of
writing the free tier allows:

| Model | Free requests a day |
| --- | --- |
| Gemini 3.5 Flash Lite | 500 |
| Gemini 3.1 Flash Lite | 500 |
| Gemini 3.8 Flash | 20 |

Google changes these limits from time to time; its
[rate limits page](https://ai.google.dev/gemini-api/docs/rate-limits) has the current ones.

The order Sous tries them in depends on the task:

| Task | Models, in order |
| --- | --- |
| Recipe ideas, substitutes, rubs, marinades and sauces, Ask AI in the seasoning picker, Ask Sous, cooking plans | Gemini 3.5 Flash Lite → Gemini 3.1 Flash Lite → Gemini 3.8 Flash |
| Recipe from photos | Gemini 3.8 Flash → Gemini 3.5 Flash Lite → Gemini 3.1 Flash Lite |

Photo import starts with Gemini 3.8 Flash because it reads printed pages best. When a model
reaches its limit, Sous sends the same request to the next one at once, and skips that model
until its limit resets: a minute later for a per-minute limit, or midnight Pacific time for a
daily one. The Gemini row shows "Last answered by Gemini 3.5 Flash Lite", or "Daily limit
reached on …" when a model is out. Gemini is only out ("Limit reached, try again later") when
every model for the task is.

Google's free tier may use your requests to improve its products, and people may review them.
Google's terms also allow only paid use for people in the EEA, Switzerland and the UK. See
[PRIVACY.md](PRIVACY.md).

### When something's wrong

The Gemini row in **Settings > AI** says what's wrong:

| Status | What to do |
| --- | --- |
| Online · Free tier, uses your Firebase project | Nothing: Gemini is ready. |
| Online · Not set up | Do step 4. |
| Online · Asks before its first use | Tap **Turn on** and accept the notice. |
| Online · Register this phone's App Check token in the Firebase console | Do step 5 for this install. |
| Online · The API key was refused. Check its restrictions, or set up again. | Check step 6: the package name, the SHA-1 for this install and both APIs. |
| Online · Turn on Firebase AI Logic for the project | Do step 2. |
| Limit reached, try again later | Every model is out of free requests. Wait for the limit to reset. |
| Offline | Connect to the internet. |

To start over, tap **Remove Gemini setup**. It deletes Gemini's values and your answer to the
notice from this phone; you can then set it up again. **Turn off** stops using Gemini but keeps
the setup; **Turn on** shows the notice again.

## ChatGPT

ChatGPT is optional. It uses your own ChatGPT plan, so you need a ChatGPT account whose plan lets
apps use it.

1. In **Settings > AI**, on the **ChatGPT** row, tap **Sign in**.
2. Read the notice, **Sign in with ChatGPT**, and tap **Continue with ChatGPT**.
3. Your browser opens ChatGPT's own sign-in page. Sign in there and allow Sous. Sous never sees
   your password. Sign-in has to finish within 3 minutes; if it times out, tap **Try again**.
4. The row then says "Online · Ready · Using your ChatGPT plan".

**Model.** While you're signed in, **Model** lets you pick one of your plan's models, or
**Automatic**: a quick model for substitutes and rubs, your plan's top model for recipe ideas,
Ask AI in the seasoning picker and cooking plans, and one that reads images for photo import.

**Limits.** Requests count toward your plan's usage limits. On Plus they share a 5-hour limit
with your other ChatGPT apps. When the limit is reached the row says "Usage limit reached. Your
plan's limit resets later." **Manage usage** opens your plan's usage page on chatgpt.com.

**Sign out.** **Sign out** stops Sous using your plan, deletes its sign-in from the phone and
revokes its access. Sous still shows in ChatGPT's connected apps until you remove it there.

## Choosing your cloud AI

**Preferred cloud AI** in **Settings > AI** is the cloud AI Sous tries first when Gemini Nano
can't do a task: **Gemini** (the default) or **ChatGPT**. If it can't answer (not set up, out of
quota, offline, busy), Sous tries the other.

To stop using AI altogether, turn off **Use AI**. AI buttons are then hidden and nothing is sent.
