# Suggest something new: whole meals, cuisine first (design)

Date: 2026-12-22 · Status: approved by Adam (2026-12-22) · Source: Adam's day-one notes 3 and 6.

## Why

- **Inventory beats cuisine today.** Adam asked for a Korean dessert with no flour or sugar in his kitchen and got bananas with blueberries and maple syrup. The prompt says "Use mostly what is in the kitchen; a few common staples are fine", so cuisine loses. He's fine being told to go buy things.
- **Main/side is too granular.** He wants a whole meal: a main plus side(s).

## What Adam decided

1. Suggestions honour the cuisine (and the other picks) first. Missing ingredients are fine.
2. The 3 ideas are ordered by how much he'd have to buy, mirroring Today:
   - idea 1 needs the fewest purchases
   - idea 2 is missing only a few items
   - idea 3 can be missing many; it's his call whether to shop for it
3. Instead of picking Main or Side, he gets a **whole meal**: a main plus one or more sides. Snacks and desserts stay their own choices.
4. The sides in a suggested meal can be **either** existing side recipes of his that fit, **or** new ones the AI writes.
5. New dishes must **not be too similar to recipes he already has** (no near-duplicates of his existing mains, sides, snacks or desserts).

## Goals

- Meal ideas that are true to the cuisine.
- A clear spread from "cook it now" to "worth a shop", shown with Sous's own Ready / Almost / Needs shopping and a missing-items list.
- A whole meal can be saved, planned or cooked in one go. Its new recipes are saved and its existing ones reused.

## Non-goals

- Changing Today's What can I make, the recipe-idea flow for a single recipe elsewhere, or photo/web import.
- Weekly multi-meal planning (Plan my week stays as it is).

## Anti-goals

- A suggestion that ignores the cuisine to fit the kitchen.
- Saving duplicate copies of sides he already has.
- Adding to grocery or the library without him choosing to.

## How it works today (2.4.1)

- `IdeaAsk` (ui/suggest/AiRecipeIdeas.kt):
  - type is MAIN, SIDE, SNACK or DESSERT
  - optional cuisine and max minutes
  - portions
  - must-use items
- `RecipeIdeasRequest` → `ChatGptPrompts.recipes`, shared with Gemini; Nano is unavailable. The prompt contains "Use mostly what is in the kitchen…".
- Results are de-duplicated and capped at 3. Each is checked against stock with `Matcher.bucketOf` (Ready / Almost ≤3 missing / Needs shopping), but they're shown in AI order.
- UI: SuggestRecipeViewModel / SuggestRecipeSheet.
  - Save as recipe
  - plan
  - after 2.6, Cook now through the cook-a-meal flow

## Design

### 1. What he picks
- **Kind:** **Meal** (default), **Snack** or **Dessert**. Main and Side are no longer separate choices; Today's Mains, Sides and All filters all open Suggest on Meal *(my call)*.
- Keeps cuisine, max minutes (for a meal, the whole meal's time), portions and must-use.
- New for Meal: **Sides: 1 / 2 / Any**. The default is Any, and the AI picks 1–2.

### 2. Prompt changes (Gemini and ChatGPT, shared)
- **Priority order:** cuisine and the other choices first (authentic dishes), then make use of the kitchen.
  - Replace "Use mostly what is in the kitchen" with: what's in the kitchen is a tie-breaker. Buying ingredients is fine.
  - Basic staples (flour, sugar, oil, salt, etc.) can be assumed or listed as missing, and they show as missing when not in stock.
- **Spread:** ask for 3 ideas that deliberately differ in how much they need bought:
  - one cookable with what's in stock (or as close as possible)
  - one needing a few items
  - one that's the best fit for the request even if it needs a shop
- **Meal:**
  - Each idea is a main plus sides.
  - The library sides he has (name, cuisine, key ingredients, the ones that are side recipes) are sent with the request.
  - Each side is either `existing: <recipe id>` with a one-line reason, or a full new side recipe.
  - The AI prefers an existing side when it genuinely suits the main and cuisine.
  - The main can be seasoned. Rubbed, Marinated and Sauced follow the 2.5 model: a library seasoning by id, or a new one. A new seasoning is saved as a trial (2.5 rules) only when the meal is saved, planned or cooked.
- **Snack/Dessert:** the same cuisine-first and spread rules, one recipe each.

- **Not too similar** (Adam): the request lists the names (and cuisine) of all his recipes of the relevant kinds; the prompt says new dishes must be clearly different from them (not the same dish renamed or a minor variation). The **main is always new** (it's "something new"); only sides may be existing. Sous also drops a new dish whose name matches an existing recipe (case/plural-insensitive) *(my call)*.
- **Seasonings on sides** too: a new side may be Seasoned/Glazed/Dressed/Sauced with a library seasoning by id or a new one (trial on save, 2.5 rules); an existing side uses the 2.5 default pick (last used, else comes-with, else none). Seasonings count toward missing items and the sort *(my call)*.
- **Marinades:** a new marinated main must come with marinate hours, saved on it (2.5 model). The first ("cookable now") idea avoids marinades longer than the time to the next meal *(my call)*.

### 3. Ordering and display
- Sous recomputes each idea's buckets and missing items from real stock, as today.
  - For a meal, it combines main + sides + seasoning into the total missing items. This uses the same combined bucket Compose meal shows today.
- Sous sorts by its own count, fewest missing first, ties by the AI's order. It does not trust the AI's claim.
- Each card shows the bucket label, missing items, the dishes (new ones marked **New**, existing ones marked **Yours**), time and a short why.
- If all three land in the same bucket, that's fine. They're still sorted. Sous doesn't re-ask.

### 4. Actions on a meal idea
- **Cook now**, which opens the 2.6 cook-a-meal flow with these dishes (Eat at row).
- **Add to plan**, which opens the existing add-meal/slot picker with these dishes.
- **Save recipes only.**
- **Add missing to grocery.**

The first three save the new dishes (main, new sides, new seasoning as trial) **directly** as recipes, no recipe form per dish, using the same catalog linking the form/import path uses; a short confirmation lists what was saved with links to edit each *(my call: opening the form 2-4 times is too much friction)*. Existing ones are used by id. Saved new dishes are normal recipes in his library. If he doesn't save, plan or cook, nothing is saved. Snack/dessert ideas keep their current actions.

### 5. Validation
- An `existing` id that doesn't exist, or isn't a side, is dropped from the idea. If the idea then has no side, it's shown main-only with "No side suggested".
- Ingredient lines that don't link to the catalog are handled as today.
- An empty or failed response shows the existing error.

## 2.7.1 fixes (#406)

Found with real Gemini runs:
- **Cuisine check:** with a cuisine picked, the prompt says every dish (the main, new sides, a snack or dessert) is of that cuisine and asks the AI to state each dish's cuisine. Sous drops a dish whose stated cuisine doesn't name the picked one (a main drops its meal). A dish with no stated cuisine is kept.
- **Spread vs cuisine:** the spread never bends the cuisine. If nothing true to it is cookable now, the first idea is the true one that needs the fewest purchases.
- **Your sides:** with a cuisine picked, only your sides of that cuisine or with no cuisine are sent. The prompt uses an untagged one only when it's a usual side in the cuisine (plain steamed rice).
- **Times:** the prompt asks for honest totals (every step counts, marinating apart). Sous raises a dish's time to the durations its steps state when those add up to more (marinating and "meanwhile" steps don't count).
- **Reasons:** they must name something about the dish, never a generic phrase.
- **Seasoning repeats:** a dish's lines that repeat its new seasoning's (same text, or the same ingredient and amount) are dropped.
- **Sheet:** remembers the last kind, cuisine and sides while the app is open. Today's All filter and the Recipes screen open on the last kind; Mains, Sides, Snacks and Desserts still choose it.

## Constraints

- Shares the Compose/cook-now wiring from 2.6 and the seasoning model from 2.5, so it runs after both, as **2.7**.
- One agent at a time. Device checks run on Sous Dev with Gemini.
- Quota: one call per Suggest tap, the same as today.

## Proposed task split

1. **Request, prompt and parsing:** Meal kind, cuisine-first, spread, existing/new sides, the seasoning per 2.5, validation, plus tests on the prompt text and parsing.
2. **UI:** Meal/Snack/Dessert picker, sides count, meal cards with Yours/New, sorting by Sous's count, and the actions (Cook now, Add to plan, Save, Add missing to grocery), plus a device check.

## Left to the builder

- Card layout and copy.
- How many library sides to send when he has many (cap and selection by cuisine/protein).
- Whether max minutes means the longest dish or the sum.
