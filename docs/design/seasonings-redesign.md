# Seasonings redesign: rubs, marinades and sauces (design)

Date: 2026-12-22 · Status: approved by Adam (2026-12-22) · Source: Adam's day-one notes 1, 2 and 5.

## Why

After a day of real use with his Blue Apron cookbook, Adam found the 2.2 seasoning model wrong for how he cooks:

- **Swapping by protein alone fails.** He has a "Tandoori-Style Roast Chicken" (chicken thighs in an Indian marinade, roasted in a baking dish) and a "Spice-Rubbed Roast Chicken" (whole chicken, Latin American rub, marinated 1 hour, lower oven temperature and shorter cook than his "Simple Roast Chicken"). Both seasonings are chicken marinades. Today Sous may put the Tandoori marinade on the whole chicken, which he'd never want.
- **Marinate time is on the wrong recipe.** It's stored on the marinade, but it depends on the dish that uses it. He might marinate chicken 1 hour and beef 4 hours in the same marinade.
- **No sauces.** He has chicken wings dusted in flour and spices, and a honey garlic sauce to coat them in. Sous has no sauce type.

## What Adam wants (his decisions)

1. Plain and seasoned versions of a dish stay **separate recipes**, e.g. Simple Roast Chicken (no seasoning) and Spice-Rubbed Roast Chicken (marinated). That's fine with him.
2. A recipe can be **set up with its own rub, marinade or sauce**, for cookbook recipes that come with one.
3. When he picks a seasoned recipe to plan or cook, he chooses what goes in its seasoning slot:
   - **Used before**: the seasonings he has used with this recipe (its own one first).
   - **Try something new**:
     - pick any from his library of that kind, or
     - **ask AI**, which either recommends one from his library that suits this dish, or **invents a new one from what's in his kitchen**. He can **save an invented one to his library later** if he likes it.
4. He also wants to cook the same dish the same way with a different seasoning, e.g. the spice-rubbed chicken method with a different rub. That's covered by "Try something new".
5. Marinate time belongs to the recipe that uses the marinade. Rubs are dry spices used right away: no wait time on rubbed dishes. (His "Spice-Rubbed Roast Chicken" uses an oil-based rub left for an hour, so in Sous it is a MARINATED dish.)
6. "Sauce" is a new kind of seasoning recipe, and "Sauced" a new option on mains and sides.
7. **Approach A: one seasoning slot per dish** (see Approaches). Revisit B only when a real case needs two.

## Goals

- A seasoned recipe remembers its own seasoning and opens on the one it uses.
- Sous never puts a seasoning on a dish on its own. The default is the last one used with this recipe, falling back to the recipe's own.
- Marinate lead time comes from the dish, so planning, too-late warnings, the digest and the Today caveat use the dish's time.
- Sauces work everywhere rubs, marinades, glazes and dressings do: recipes, picker, plan, cook, made-ahead, AI.
- AI "Try something new" can recommend one from the library with judgment about the dish (cut, cuisine, cooking method), or invent a new one from the kitchen.

## Non-goals

- More than one seasoning per dish, e.g. a marinade plus a finishing sauce (approach B).
- Cooking several dishes together with combined steps (note 7, the next topic).
- Suggest something new for whole meals (notes 3 and 6, a later topic).
- Changing the plain/seasoned split. A plain recipe stays plain.

## Anti-goals (a failure even if it works)

- Sous silently swaps in a seasoning the user didn't choose. This is the old "skip last used" rotation.
- An unsaved AI invention clutters the library.
- Existing data loses the seasoning history or marinate times already entered.

## Approaches

- **A. One slot per dish (chosen).** Keep the existing model: a main or side has one `Seasoning` value and a meal dish carries one seasoning recipe (`meal_dish.for_dish_id`). Add SAUCE/SAUCED, the recipe's own default seasoning, dish-level marinate time, and a new picker and AI flow. This is the smallest change and covers every example Adam gave. Limit: no marinade-plus-sauce on one dish; e.g. raita has to be its own side.
- **B. Several parts per dish.** A dish has any number of seasoning parts, each with its own slot and swap. It's more flexible, but changes how recipes, meal dishes, cook steps, history and AI store seasonings, and adds more choices every time he cooks. Deferred until a real case needs it.
- (Dropped) **Tighter auto-matching** by cut, cuisine and cooking method. It still makes Sous choose for him, which he doesn't want.

## How it works today (2.4.1)

- `RecipeType`: MAIN, SIDE, SPICE_RUB, MARINADE, GLAZE, DRESSING, SNACK, DESSERT.
- `Seasoning` on a recipe (`RecipeEntity.seasoning`):
  - Mains: NONE, RUBBED, MARINATED.
  - Sides: NONE, SEASONED, GLAZED, DRESSED.
  - `SeasoningRules.pairedType` maps each to its seasoning type.
- `recipe_suits` lists the proteins a seasoning suits. `SeasoningPicker.options` filters by paired type and suits, then ranks by pairing rating. `defaultPick` skips the one used last time (rotation).
- Meals: `meal_dish` rows with role SEASONING point at their base dish through `for_dish_id`. `PlanRepository.addMeal` pre-selects a seasoning, and `setSeasoning` swaps it.
- Marinate time: `RecipeEntity.marinateMinHours` and `marinateMaxHours` exist on every recipe but are edited and used only on MARINADE recipes (`MarinateHoursRow`; `MarinadeTiming.forMeal` reads the marinade's hours).
- AI: "Suggest a rub/marinade" (`RubRequest`, `NanoPrompts.rubs`, `AiRubs.kt`) invents up to 3 ideas mostly from stock. It doesn't pick from the library or ask for hours.

## Design

### 1. Sauce
- New `RecipeType.SAUCE` and `Seasoning.SAUCED`, allowed on both mains and sides. `pairedType(SAUCED) = SAUCE`.
- SAUCE behaves like the other seasoning types:
  - DishRole.SEASONING
  - not plannable on its own
  - can be made ahead (keep days 7, like glaze and dressing)
  - shown in the recipe list filters, the picker, Ask Sous cards and AI kinds
- Stored enum values need the EnumNames tests updated. No lead time.

### 2. Marinate time on the dish
- On a MARINATED main, the recipe form shows the marinate time row (min hours, optional max). The MARINADE recipe form no longer shows it.
- Reuse the existing `marinate_min_hours` / `marinate_max_hours` columns on the using recipe, so this needs no new columns.
- `MarinadeTiming` (start time, earliest start, too-late, digest, Today caveat) reads the hours from the base dish (the recipe the marinade is `for`), not from the marinade.
- **Data migration:**
  - For each MARINATED recipe with no hours of its own, copy the hours from the marinade it used most recently (latest `meal_dish` with that marinade `for` it). Otherwise use the hours of the single marinade that suits its protein, if exactly one does. Otherwise leave it empty.
  - Leave the old values on MARINADE rows (harmless, unused) or clear them. Builder's choice: clearing is tidier but needs export/import care.
- With no hours on a marinated dish, Sous shows "Marinate time not set" on the recipe and in the plan, and treats the lead time as 0 (no too-late warning). It never guesses.

### 3. The recipe's own seasoning
- A seasoned main or side can name its own seasoning recipe ("Comes with"). For approach A this is a new nullable `default_seasoning_id` column on `recipe` (FK to recipe, SET NULL on delete), so it needs a Room version bump with a real Migration and MigrationTest.
- Recipe form: when Seasoning is not None, a "Comes with" picker lists recipes of the paired type, plus "Create new" (opens a new seasoning recipe of that type and links it back) and "None".
- Changing the Seasoning value clears a "Comes with" of the wrong type. `SeasoningRules.normalise` already covers moving between main and side.
- Web import, photo import and AI recipe drafts: when the source has its own rub, marinade or sauce as a separate list, offer to save it as a seasoning recipe and link it as "Comes with". Builder's call whether this lands in this milestone or a follow-up; the minimum is a manual link.
- Export/import round-trips the link.

### 4. Default pick (no rotation)
When a seasoned dish is added to a meal (add meal, compose, Plan my week, cook now, off-plan cooks), the seasoning is, in this order:
1. the one last used with this recipe (from `meal_dish` history: the latest SEASONING row whose `for_dish_id` dish is this recipe and whose meal was cooked or planned)
2. else its "Comes with"
3. else none chosen. The dish shows "Choose a rub" (or marinade or sauce), and a missing choice doesn't block planning.

`SeasoningPicker.defaultPick`'s skip-last-used rotation is removed.

### 5. The picker
The bottom sheet `SeasoningPickerSheet` is rebuilt as:
- **Used before** (with this recipe): its "Comes with" first (labelled), then the others used with this recipe, most recent first. Each shows when it was last used and its pairing rating, if any.
- **Try something new**:
  - **From your library**: all recipes of the paired type not in Used before. The suits-this-protein ones come first and the rest stay reachable (no hard filter). A search box appears when the list is long.
  - **Ask AI**: see section 6.
- **None**: cook it without a seasoning this time.

Stock status (Ready / Almost / missing count) shows on each option, as today.

### 6. AI "Try something new"
One request to the active provider (Gemini or ChatGPT; Nano if it can do it), with:
- **The dish**: name, protein, cut if known, cooking method/temperature from its steps if available, cuisine, and the seasoning kind (rub, marinade or sauce).
- **The library** of that kind: name, cuisine and key ingredients.
- **The kitchen**: in-stock lines, as the current rub request sends them.
- **Avoid**: the ones in Used before.

It returns up to 3 options, mixing two kinds:
- **From your library**: names an existing seasoning recipe and says in one line why it suits this dish. It must not suggest one that clashes with the dish (e.g. Tandoori on a whole roast chicken may be ruled out by cuisine/cut).
- **New idea**: a full seasoning recipe (ingredients, short method) made mostly from the kitchen, with a one-line reason. For a marinade it also suggests a marinate time for this dish. If the dish has no time, picking the idea asks "Marinate <dish> for N hours?" (edit / OK / skip) and saves the confirmed time on the dish recipe; if the dish already has a time, the dish's time wins and the AI's suggestion is only shown as a note. No per-meal hours override *(my call)*.

Picking a library option sets it on the meal dish. Picking a new idea:
- saves it as a seasoning recipe marked **trial**. Trials are hidden from the library, recipe list and Used before for other dishes.
- sets the trial on the meal dish and links its ingredients for stock and grocery, so it plans, reserves and cooks like any seasoning
- after the meal is cooked (Cooked it, or the post-cook rating), Sous asks **"Keep <name> in your library?"**
  - Keep: clears trial. The recipe is now in the library and in Used before for this dish.
  - Discard: archives it (hidden everywhere, never offered again) rather than deleting it, so the cooked meal keeps which seasoning it used and its rating. *(my call: deleting would SET NULL `meal_dish.recipe_id` and lose history)*. So a trial has three states: trial, kept, discarded; builder picks the storage (column or `RecipeSource` value), and export round-trips it.
- the recipe screen of a trial has a "Save to library" button, so he can keep it any time.

Trials never used by a cooked meal and not used by any planned meal for 30 days are deleted (they have no history to keep). Builder's call on the exact rule.

Trials exist only in the picker flow above (they always belong to a meal). The existing "Suggest a rub/marinade" entry points (recipe list, Ask Sous) keep working and keep saving the chosen idea straight to the library, as today, since there the user is explicitly adding a recipe *(my call)*.

### 7. Where the picker appears
Everywhere a seasoned dish is added or changed:
- add meal
- compose meal
- Plan my week drafts
- plan meal detail (swap)
- off-plan cook now (Today)
- the cook screen before starting (change it this time)

Ask Sous seasoning cards save into the library (unchanged).

### 8. Data and docs
- One Room version bump covers `default_seasoning_id` and the trial flag. Alternatively, trial can be a `RecipeSource` value; builder's choice, but prefer no extra column if `source` fits. The migration includes the marinate-hours copy. Never destructive; exported schema and MigrationTest.
- Seed/catalog: no change.
- Export/import: SAUCE type, SAUCED, `default_seasoning_id`, trial and dish marinate hours round-trip. Old exports import with the same hours migration.
- Docs: docs/features recipes and plan pages, ARCHITECTURE (seasoning model), CHANGELOG.
- Tests per docs/TESTING.md.

## Constraints

- One ticket agent at a time; tasks touching the same code run in sequence.
- Room changes: real Migration, exported schema, MigrationTest; never destructive.
- Never touch the real Sous app's data during checks. Device checks run on Sous Dev.
- Release as 2.5 with a milestone, after Adam approves the CHANGELOG draft.

## Proposed task split (sequenced)

1. **Engine + data:** SAUCE/SAUCED, default pick without rotation, dish-level marinate time (`MarinadeTiming` from the base dish), `default_seasoning_id` + trial, migration incl. hours copy, export/import.
2. **Recipe form:** Seasoning incl. Sauced, "Comes with" picker with create-new, marinate time on the marinated dish (removed from the marinade form), "Marinate time not set" states, trial "Save to library".
3. **Picker:** Used before / Try something new / None everywhere in section 7, and the keep-or-discard prompt after cooking.
4. **AI:** library-or-new request and prompt for Gemini and ChatGPT (and Nano if feasible), trial saving, the existing "Suggest a rub/marinade" entry points moved onto it.
5. (Optional) **Imports:** save a source's own rub, marinade or sauce as "Comes with".

## Left to the builder

- Exact UI copy, layout and icons, within the app's existing patterns.
- Whether trial is a column or a `RecipeSource` value.
- Clearing or keeping old marinade hours after migration.
- Trial clean-up timing.
- Whether imports (task 5) ship in 2.5.
