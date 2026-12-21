# Settings and your data

Open **Settings** from the gear on Today. Every change is saved at once.

## First launch

The first time you open Sous, a short setup asks how many people you cook dinner for, whether
you want the daily digest and the weekly plan reminder, and helps you stock your kitchen. Tap
**Skip setup** to skip it: you can change all of it later in Settings.

## Settings

**Meals**

- **Dinner portions**: your household, used for dinners and suggestions.
- **Lunch portions**.
- **Dinner time**: when you eat, so Sous can tell you when to start a marinade and warn you when
  there isn't time to thaw or marinate before dinner.

**Kitchen & shopping**

- **Use-soon window**: items due within this many days show in Use soon.
- **Max leftover days**: how long after cooking leftovers can still be planned.
- **Ingredient catalog**: every ingredient Sous knows, with its shelf life, units and nutrition.
  You can edit an ingredient or add your own.
- **Cuisines & tags**: rename or delete your own cuisines and tags.
- **Store section order**: the order of the sections on the grocery list, to match your shop.

**Planning**

- **Max cook time, weeknights** and **Max cook time, weekends** (or **No limit**): suggestions
  and planning prefer recipes within these times.
- **Weekend days**: which days use the weekend cook time.

**Nutrition**

These nudge What can I make and Plan my week toward meals that fit how you want to eat. Sous
doesn't track what you eat.

- **Favour**: recipes high in these rank higher (Fibre, Iron, Calcium, Protein).
- **Go easy on**: recipes high in these rank lower (Sodium, Sugars, Saturated fat).
- **High in protein from**: how many grams of protein per serving count as high in protein.

**Notifications**

- **Daily digest**: once a day, tonight's dinner, what to use soon, what to thaw for tomorrow
  and when to start a marinade. Set its **Digest time**. **Exact timing** makes it arrive right
  at that time; without it, it may arrive up to about 15 minutes late. If notifications are off
  for Sous, the digest shows on Today instead, and **Notification settings** takes you to turn
  them on.
- **Weekly plan reminder**: once a week, a reminder to plan the week ahead, skipped if it's
  already planned. Set its **Reminder day** and **Reminder time**.

**AI**

**Use AI** and one row per AI provider (Gemini Nano, Gemini, ChatGPT), plus **Preferred cloud
AI**. See [ai.md](ai.md) and, to set them up, [AI-SETUP.md](../AI-SETUP.md).

**Your data**: export and import, below.

## Export your data

**Settings > Your data > Export your data** saves everything to one file you can keep, or move
to another phone. Choose where to save it (for example Downloads or a cloud drive).

The file is a zip with:

- all your data: recipes, kitchen, plan, grocery list, history, notes, ratings, your catalog
  changes and settings;
- a readable Markdown file for each recipe, so you can read your recipes without Sous;
- your recipe photos.

It doesn't contain Gemini's setup, your ChatGPT sign-in or the App Check token, so after moving
to a new phone you set up AI again. The file isn't encrypted: keep it somewhere private.

## Import from a file

**Settings > Your data > Import from a file** replaces everything in Sous with an export.

1. Pick the file. Sous checks all of it first ("Checking the file…").
2. **Replace all your data?** shows the export's date and how many recipes, kitchen items and
   meals it has. Everything in Sous now (recipes, kitchen, plan, history, notes and settings) is
   replaced, and this can't be undone. Tap **Replace**, or **Cancel**.
3. When it's done Sous restarts.

If the file can't be used, nothing changes and Sous says why: it isn't a Sous export, it's
damaged, or it was made by a newer version of Sous (update Sous, then try again). If an import
fails part way, your data hasn't changed.

## Android backup

Android can back up Sous to your Google account and restore it on a new phone. That backup holds
your data and settings but not recipe photos (Android limits its size) and nothing to do with AI.
For a full copy, including photos, use **Export your data**.

What's stored and sent where is in [PRIVACY.md](../PRIVACY.md).
