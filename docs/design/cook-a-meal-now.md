# Cook a meal now: several dishes, ready together (design)

Date: 2026-12-22 · Status: approved by Adam (2026-12-22) · Source: Adam's day-one note 7.

## Why

Adam opens Sous wanting to eat now or in about an hour without having planned the meal. From Today he can only "Cooked it" a single recipe. He can't pick a main plus sides and have Sous tell him when to start each so they're ready together. He doesn't want a minute-by-minute list. He wants guidance like "start the main, and at the half-way mark start the side", with an optional smarter AI plan.

## What Adam decided

- **A, staggered starts from recipe times:** the longest dish starts first, and the others start so everything finishes together.
- **B, an AI cooking plan:** AI reads all the recipes and says when to do what. It's offered on top of A.
- **(Dropped) C, step N of every dish side by side:** steps differ too much in length.

## Goals

- From Today, in a couple of taps, he picks a main and any sides and says when he wants to eat: now, in 1 hour, or at a time.
- Cook mode tells him when to start each dish, with a reminder at each start time, so all dishes finish at the eat time.
- Optionally, "Plan it with AI" turns the recipes into a short combined schedule (shared preheat, hands-off windows), shown in cook mode with the same reminders.
- Planned meals get the same guidance from "Start cooking" on the Tonight card, using the slot's meal time.

## Non-goals

- A minute-by-minute merged step list built without AI.
- Structured step data (per-step durations, active/passive flags). Steps stay free text.
- Changing how cooking is recorded, deducted or undone. The existing Mark-as-cooked review stays.
- Suggest-a-whole-meal (notes 3 and 6). That's the next topic, and it will reuse this flow's "cook now" target.

## Anti-goals

- Guidance that is confidently wrong with no way to adjust it. Start times must be editable, and an AI plan must be easy to drop back to A.
- Blocking cooking on missing data or AI. Cook mode always opens.
- Reminders that fire after he has cancelled or finished the meal.

## How it works today (2.4.1)

- **Compose meal** (ui/compose) picks a main, several sides and their seasonings, and has **Cook now**. That opens cook mode with every dish (`ComposedMeal.toCookMode()`); Done opens the Mark-as-cooked review. Its entry points are Recipes, a main's detail, a plan slot and Ask Sous. **There is none on Today.**
- **Cook mode** (ui/cook; `engine/cook/CookSession.kt`) has one tab per dish (seasoning steps first) and a pager of steps. Timers are parsed from the step text (`StepDurations`), and a running-timers bar and notifications reopen cook mode.
- Recipes have nullable `prepMinutes` and `cookMinutes`. Steps are plain text.
- No meal-level "eat at" time exists. `Settings.dinnerTime` (default 18:00) and a fixed noon lunch are used for planned meals and marinade timing. `MarinadeWontFit` warns in cook mode when the marinade needs longer than the time left until dinner.

## Design

### 1. Entry from Today
- Today gets a **Cook a meal** action. It sits near "Suggest something new" at the top of What can I make; builder places it.
- It opens Compose meal in cook-now mode: pick the main and sides, with seasonings via the picker from milestone 2.5. The bottom action becomes **Start cooking** (primary), with Add to plan still available.
- The "Cooked it" icon on a main's Today card keeps working as today (single-recipe review). The card body's recipe detail keeps "Start cooking" and "Compose meal".
- Compose, in cook-now mode only (from Today's Cook a meal, or Compose's Cook now), gets an **Eat at** row: **Now** (default), **In 1 hour**, or **Pick a time** (today, later than now). The eat time is used for this cook only; it is never saved on a plan slot *(my call)*.

### 2. Staggered starts (A), engine
- New engine planner, e.g. `engine/cook/StartTimes.kt`: given the dishes' total minutes and an eat time, it returns each dish's start time.
- **Dish total minutes:**
  - Use prep + cook minutes, whichever are set.
  - A made-ahead or leftover dish counts as 0 (reheat only); builder may use a small fixed reheat time.
  - A dish with neither time set has no total. See the cook mode notes below.
- **Seasonings:** marinade lead time isn't part of the total. Marinating happens before; the existing MarinadeWontFit/MarinadeTiming warnings stay. A rub or sauce's own steps count only if the seasoning recipe has times.
- **Rule:**
  - start(dish) = eatAt − total(dish).
  - If eatAt is "now" or the earliest start is in the past, shift every start later so the earliest is now. The eat time then becomes now + longest total, and Sous shows "Ready about 7:05".
  - Starts within 2 minutes of each other count as "start together".
- Pure Kotlin with unit tests, including no times, all zero, ties, a past eat time and a single dish.

### 3. Cook mode with start times (A)
- A **"Start times" strip** at the top of cook mode lists each dish and when to start it ("Chicken thighs · now", "Rice · 6:30 (in 28 min)", "Carrots · 6:45"). It also shows "Ready about 7:00".
- A dish whose start hasn't come yet shows its tab as **Later** (dimmed label) and is still openable.
- A **reminder notification** fires at each later start ("Time to start Rice"). Tapping it opens cook mode on that dish's tab. Reminders use the existing timer/notification plumbing (`CookTimerScheduler`). They are cancelled when the meal is finished (Done/review), cancelled, or the cook session is closed with Stop.
- **Adjust:**
  - Tap a dish in the strip to set its minutes (prefilled from the recipe) or its start time. Changing minutes re-plans the others.
  - A dish with no recipe times shows "How long does Rice take?" in the strip (a minutes field). Until it's answered, that dish starts with the main.
  - Minutes he enters here are used for this meal only. Builder may offer "Save to recipe".
- The strip's header has the **eat time**, which he can change ("Ready at 7:00 · change"); that re-plans all starts. This is how a planned meal opened from Tonight moves its time *(my call)*.
- **Reminders are their own kind, not timers** *(my call)*: a scheduled notification when due, not shown in the running-timers bar and no ongoing countdown notification; the strip shows the countdown. Builder extends the scheduler/store with a reminder type or adds a sibling.
- **The session outlives the screen** *(my call)*: eat time, edited minutes, start times and an AI plan persist in their own store (like `CookTimerStore`), keyed so that reopening cook mode for the same meal, or tapping a reminder, restores them. Closing/back keeps reminders running. Cook mode gets **Stop cooking** (overflow) which cancels reminders and clears the session; **Done** (→ review) does the same. A session older than 12 hours is dropped.
- A single-dish cook shows no strip (unchanged behaviour).

### 4. AI cooking plan (B)
- In the Start times strip: **Plan it with AI**. It's only shown when an AI provider (Gemini/ChatGPT) is set up, and hidden otherwise.
- **Request:** each dish's name, role, ingredients, steps, prep/cook minutes, its seasoning's steps and the eat time. **Response:** a short list of timed instructions, each tied to a dish where possible: `{at (minutes before eat time), dish (optional), text}`. Ask for about 5–12 lines, grouped by moment and not a minute-by-minute script. Examples: preheat the oven for both, start rice while the chicken roasts, toss carrots in at the end.
- **Display:** the strip switches to the AI plan, a timed list with clock times. Each line has its reminder, and tapping a dish line opens that dish's tab. **Back to simple start times** restores A.
- **Validation:**
  - Drop lines with an unknown dish or a time after the eat time.
  - A dish with no line of its own gets its simple start-time line ("Start {dish}.", or "Reheat {dish}." when made ahead), so no dish's cooking is left out (#405). The prompt also says every dish must be cooked, with a line of its own.
  - If the earliest line falls before now (e.g. AI added a preheat), shift the whole plan later, the same rule as A, and move "Ready about" accordingly *(my call)*.
  - If nothing usable is left, or the call fails or times out, keep A and show "Couldn't make an AI plan".
  - The plan isn't stored after the session ends.
- Prompts are shared between Gemini and ChatGPT, as for other AI features. Nano is not supported. Quotas: one call per tap, no automatic calls.

### 5. Planned meals
"Start cooking" on the Tonight card and from a planned meal opens the same cook mode, with the eat time = the slot's meal time. If that's past or "now" applies, the same rule as above is used. Plan screens don't change.

### 6. Data and docs
- No Room change is expected: eat time, start times, AI plan and reminders live in the cook session and its saved state. Builder confirms that the cook-mode process-death handling keeps them (e.g. SavedStateHandle or the existing cook-session store).
- Docs: docs/features cook mode and Today pages, CHANGELOG.

## Constraints

- One ticket agent at a time. This builds on milestone 2.5 (the new seasoning picker in compose/cook screens), so it **runs after 2.5**, as milestone **2.6**.
- Device checks run on Sous Dev only.
- Notifications follow the existing channel and permission handling.

## Proposed task split (sequenced)

1. **Engine:** the StartTimes planner and tests.
2. **Today entry + compose cook-now + Eat at.**
3. **Cook mode start-times strip, adjust, reminders, planned meals.**
4. **AI cooking plan** (request, prompt, parsing/validation, strip display, fallback).

## Left to the builder

- Exact placement and copy of Cook a meal, the Eat at row and the strip.
- Reheat time for made-ahead dishes.
- Whether to offer "Save to recipe" for minutes entered in cook mode.
- The notification ID scheme, and how session state survives process death.
