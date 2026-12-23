# Sous architecture

How the code is laid out and how data moves through it. For building and running it, see
[DEVELOPMENT.md](DEVELOPMENT.md); for tests, [TESTING.md](TESTING.md).

## Modules

| Module | What it is |
| --- | --- |
| `:app` | The Android app: Jetpack Compose (Material 3) screens and ViewModels, Room, DataStore, Hilt, WorkManager notifications and the AI providers. |
| `:engine` | Pure Kotlin on the JVM, with no Android dependency: the domain model and every rule that decides something (matching recipes to stock, scoring, plan simulation, grocery lists, units, nutrition, shelf life, recipe import parsing). It's fast to test, and CI fails it under 90% line coverage (the `model` package is left out). |

`:app` depends on `:engine`; never the other way round. The engine is handed plain data
(a `KitchenSnapshot`, a list of recipes, a unit table) and returns plain results. It reads no
database, files or clock of its own.

```mermaid
flowchart TD
    UI["Screens + ViewModels<br/>(app: ui/*)"] --> Repos["Repositories<br/>(app: data/*)"]
    UI --> Router["AiRouter<br/>(app: ai)"]
    Repos --> Room[("Room: sous.db")]
    Repos --> DS[("DataStore: settings")]
    Repos --> Files[("Files: recipe photos")]
    Repos --> KSR["KitchenStateRepository"]
    KSR --> Room
    KSR --> Engine["Engine<br/>(:engine, pure Kotlin)"]
    Repos --> Engine
    Router --> Nano["Gemini Nano<br/>(on device)"]
    Router --> Gemini["Gemini<br/>(Firebase AI Logic)"]
    Router --> ChatGpt["ChatGPT<br/>(Responses API)"]
    Seed[("Bundled seed:<br/>sous-seed.db")] --> Merger["SeedMerger"] --> Room
```

## Packages

All app code is under `com.asmahood.sous`, all engine code under `com.asmahood.sous.engine`.

### `:app`

| Package | What lives there |
| --- | --- |
| (root) | `SousApplication` (start-up work, below), `MainActivity`, `SplashGate`, `StartViewModel`. |
| `ui/<feature>` | One package per area: `today`, `recipes`, `importer`, `kitchen`, `ingredient`, `bulkadd`, `usesoon`, `plan`, `week`, `compose`, `suggest`, `grocery`, `cook`, `history`, `stats`, `nutrition`, `catalog`, `tags`, `digest`, `asksous`, `settings`, `backup`, `setup`. A screen is a `…Screen` composable, a `…ViewModel` and a `…UiState`; callbacks are passed as an `…Actions` class. |
| `ui/navigation` | `SousNavHost` (every route, and the debug-only deep links) and navigation helpers such as passing an undoable result back to the previous screen. |
| `ui/components`, `ui/theme` | Shared composables (including `UndoSnackbar`) and the Material theme. |
| `data/db` | `SousDatabase`, entities (`entity`), DAOs (`dao`), Room relations (`relation`), entity ↔ engine model mappers (`mapper`), `migration/Migrations.kt` and type converters. |
| `data/<area>` | Repositories, one area each: `recipe`, `inventory`, `grocery`, `plan`, `week`, `cook`, `rating`, `note`, `tag`, `substitution`, `nutrition`, `catalog`, `stats`, `importer`. An interface (`InventoryRepository`) with an `Offline…` implementation over Room. |
| `data/kitchen` | `KitchenStateRepository`: the engine's live view of the kitchen (below). |
| `data/seed` | The bundled catalog and `SeedMerger` (below). |
| `data/backup` | Export and import (below). |
| `data/settings` | `SettingsRepository` over the `settings` Preferences DataStore. |
| `data/setup` | First-launch setup: whether to offer it, and whether the database holds anything the user made. |
| `data/web` | `PageFetcher`: fetches a shared web page for recipe import. The only network code outside `ai`. |
| `ai` | The AI layer (below): `AiProvider`, `AiRouter`, tasks, drafts and their parser, chat. Providers in `ai/nano`, `ai/gemini`, `ai/chatgpt`. |
| `notifications/digest`, `notifications/nudge`, `notifications/timer` | The daily digest, the weekly plan-your-week nudge and cook-mode timers. Each keeps its own small DataStore of app state. |
| `di` | Hilt modules: database, DataStore, repositories, engine, AI, coroutine dispatchers and scopes, the clock. |

Two extra source sets: `app/src/debug` (deep links in its manifest, debug broadcast receivers,
the Gemini client with a delay hook) and `app/src/release` (the plain Gemini client). See
[DEVELOPMENT.md](DEVELOPMENT.md#debug-tools).

### `:engine`

| Package | What lives there |
| --- | --- |
| `model` | The domain model: catalog, recipes, inventory and events, planning, grocery, enums (`Location`, `TrackingMode`, `BaseUnit`, `Protein`, …). |
| `snapshot` | `KitchenSnapshot`: everything the rules read, at one moment, plus `KitchenSettings`. |
| `match` | `Matcher`: can a recipe be made from the stock now, and what's short (buckets, made-ahead rubs, marinades, glazes and dressings). |
| `score` | `Scorer`: ranks suggestions, with reasons. |
| `plan` | `PlanSimulator` (reservations and shortfalls over the planned week), `WeekPlanner`, leftovers, variety. |
| `grocery` | The grocery list: automatic items from shortfalls and keep-stocked levels, merged with manual ones. |
| `cook` | What cooking a recipe deducts from which batches; cook mode steps and timers; start times for a meal of several dishes (`StartTimes`). |
| `compose`, `pairing`, `protein` | Meal composition, seasoning picks (rubs and marinades for mains; seasonings, glazes and dressings for sides), main-protein suggestions. |
| `substitution` | Resolves substitutes for a missing ingredient from stock. |
| `units`, `scaling` | Unit conversion and formatting; recipe scaling. |
| `nutrition` | Per-serving Nutrition Facts, daily values and badges. |
| `shelflife` | Use-by estimates and labels. |
| `importer`, `recipes`, `search` | Recipe page parsing (JSON-LD, HTML), pasted text, ingredient line parsing, catalog name matching. |
| `stats`, `digest` | Waste and variety stats; the daily digest's content. |
| `backup` | `RecipeMarkdown`, the readable recipe files in an export. |

## Data

### The database

`SousDatabase` (Room, file `sous.db`) is at **version 6**. The exported schema for every version
is committed under `app/schemas/com.asmahood.sous.data.db.SousDatabase/` (`1.json` to `6.json`).
The migrations in `data/db/migration/Migrations.kt`:

| Step | Change |
| --- | --- |
| 1 → 2 | Drops the foreign key from `inventory_event.inventory_item_id`, so events keep their item id after the item is deleted and undo can recreate the item under that id. The table is rebuilt with every row and its id sequence kept. |
| 2 → 3 | Adds `grocery_buy_original` ("buy the original instead"). |
| 3 → 4 | Adds `plan_slot_portions` (portions for an empty lunch or dinner slot). |
| 4 → 5 | Adds `substitution.one_off` (an AI substitute used once); existing rows get 0. |
| 5 → 6 | Adds `meal_dish.for_dish_id`, the dish a seasoning goes with (null, as for every older row, means the main). Sides get their own seasoning choices: a Marinated side becomes None and a Rubbed side Seasoned; mains, meals, dishes and ratings are untouched. |

**The migration rule.** The app runs on a real phone with real data, so a schema change must
never lose it. For every change to an entity:

1. Bump `SousDatabase.VERSION` by exactly one, to N+1.
2. Write `MIGRATION_N_N+1` in `Migrations.kt` and append it to `ALL_MIGRATIONS`.
3. Commit the exported `N+1.json` (Room writes it on build; the migration tests read it from the
   debug build's assets).
4. Add a case to `MigrationTest` that fills version N with data and checks it survives.
   `MigrationCoverageTest` already fails if a step is missing or doesn't produce the exported schema.

Never add `fallbackToDestructiveMigration*` (not even on downgrade), never edit a migration or
schema JSON that has shipped (fix a mistake with a new version), and always open the database
through `SousDatabase.build`. A new column or table also needs a default in the export rows (see
[Export and import](#export-and-import)) and, for catalog tables, a matching `tools/seed_schema.sql`
(`tools/tests/test_room_schema.py` checks it).

Calculated things are never stored: reservations, availability and grocery shortfalls come from
the engine every time.

### Settings and other stores

- **Settings:** a Preferences DataStore file, `settings`, behind `SettingsRepository`. Backed up and
  exported with the database.
- **App state:** the digest, nudge and cook timer stores (`digest`, `nudge` and the timer file) describe
  this install, not the user's data. They aren't backed up or exported.
- **Recipe photos:** files under `files/photos/`, pointed at by `recipe.photo_path`. Exported, but
  left out of Android Auto Backup because of its size cap.
- **AI secrets:** Gemini's setup and ChatGPT's tokens are sealed with Android Keystore keys under
  `no_backup/` (see [AI](#ai)). Never backed up, exported or logged.

What Auto Backup copies is listed in `res/xml/data_extraction_rules.xml` and `backup_rules.xml`;
keep the two in sync.

### Recipe types

`RecipeTypes` (engine `model`) is the one rule for what each type is for: mains and sides are
**plannable** (plan slots, Plan my week, Compose a meal, Today's dinner suggestions), rubs,
marinades, glazes and dressings are **seasonings** (`SeasoningRules`, below), and snacks and
desserts are **off-plan**: made on their own, never planned. Making a snack or dessert is an
unplanned cook (`CookRepository.markCooked`) of one dish (role `SNACK` or `DESSERT`) that takes no
plan slot, so deduction, Undo, history and ratings work as for a meal. The servings not eaten then
become a PREPARED item counted in servings (`amount`, with the recipe id), kept for the recipe's
"leftovers keep" days (`RecipeDefaults.SNACK_KEEP_DAYS` or `DESSERT_KEEP_DAYS` when unset) and eaten
one at a time with `InventoryRepository.eatPortions`. A made-ahead rub, marinade, glaze or dressing
is the other kind of PREPARED item, at a level. Variety stats count only mains and sides.

### Seasonings

The full design is [design/seasonings-redesign.md](design/seasonings-redesign.md) (2.5).

A main is seasoned None, Rubbed, Marinated or Sauced; a side None, Seasoned, Glazed, Dressed or
Sauced. `SeasoningRules` (engine `model`) is the one place that says which choices a recipe type has
and which recipe type each pairs with: Rubbed and Seasoned with spice rubs, Marinated with
marinades, Glazed with glazes, Dressed with dressings, Sauced with sauces. Rubs, marinades, glazes,
dressings and sauces are the seasoning types (`DishRole.SEASONING`, never planned on their own).
Saving a recipe and importing a file both pass the choice through `SeasoningRules.normalise`. In a
meal, each SEASONING dish goes with one main or side (`meal_dish.for_dish_id`, resolved by
`baseOf`; null means the main), so pairing history, matching, cook mode tabs and ratings follow the
dish it was picked for. One seasoning per dish.

- **Marinate time is the dish's.** A Marinated main stores its own `marinate_min_hours` /
  `marinate_max_hours`; `MarinadeTiming` (too-late warnings, plan prep, the digest, the Today and
  cook caveats via `Matcher`) reads them from the base dish, not the marinade, so one marinade can
  take 1 hour on chicken and 4 on beef. A marinated dish without a time has no lead time
  (`MarinadeTiming.hoursNotSet`: "Marinate time not set"). Hours left on marinades from before
  version 7 are kept but unused; the migration and old-export import copy them onto the dishes
  (`MarinateHoursBackfill`: the marinade the dish last used, else the only one that suits its
  protein, else none).
- **Comes with.** `recipe.default_seasoning_id` names the seasoning a main or side comes with (a
  cookbook's own marinade), of its paired type; deleting that recipe clears it. The recipe
  repository and the importer drop one of the wrong type.
- **An import's own seasoning (#391).** `SeasoningComponents` (engine `importer`) finds a
  recipe's own rub, marinade, sauce, glaze or dressing in its ingredient groups: a heading line
  ("For the marinade:"), an HTML ingredient group whose heading names a kind (JSON-LD flattens
  groups, so `RecipePageParser` matches the page's lists back to its lines), or AI's `component`
  object. It rides on `ImportedRecipe.component`; the recipe form sets the dish's Seasoning
  (`SeasoningRules.seasoningWith`), shows it as a pending Comes with, and on Save offers it in a
  Comes with › New form filled from a new import token. The id that form returns links it and
  saves the dish.
- **Default pick, no rotation.** `SeasoningPicker.defaultPick` pre-selects the seasoning last used
  with the recipe (cooked or planned, `KitchenSnapshot.seasoningsUsedWith`), else the one it comes
  with, else none; it never picks a different one on its own. `SeasoningPicker.usedBefore` lists
  what it comes with first, then the rest newest first; `SeasoningPicker.library` is the rest of the
  library of that type, suits-this-protein first, none hidden (`KitchenStateRepository.observeSeasoningChoices`
  gives both from one state).
- **The picker (#389).** `SeasoningPickerSheet` is the one picker (Used before, Try something new,
  None this time) on every path that adds or changes a seasoned dish, built with
  `seasoningPickerView`. Its Ask AI row shows only when the host passes `onAskAi`; the host gets an
  `AskAiSeasoning` (base, kind, portions, meal, used-before ids to avoid). Off-plan choices in Mark
  cooked and cook mode live in the `SavedStateHandle` (`SeasoningOverrides`); Plan my week keeps
  them on `DraftSession.seasonings` and accepts them in place of the default. A planned meal can't
  tell None this time from nothing chosen (both are no SEASONING dish), so it reads "No rub" with
  Choose.
- **Keep or discard.** Mark cooked puts the cooked meal's TRIAL seasonings in `TrialSeasoningStore`;
  the shell's `TrialKeepPrompt` asks about each (Keep → LIBRARY, Discard → DISCARDED).
- **Trials.** `recipe.library_status` is `LIBRARY`, `TRIAL` (an AI seasoning tried on a meal, not
  yet kept) or `DISCARDED` (hidden, kept only for its meals' history). Trials plan, reserve and cook
  like any seasoning, but the recipe list (`observeLibrarySummaries`), the library options and the
  AI kitchen context leave them out; discarded ones are never offered or pre-selected.

### Kitchen state

Most screens need the same answer: what's in stock, what each recipe is short of, what the plan
reserves and what to cook tonight. `KitchenStateRepository` computes it once and shares it.

- `OfflineKitchenStateRepository` reads every table the snapshot needs in one transaction into a
  `KitchenSnapshot` (inventory with use-by status, recipes, history, the plan, settings, today's
  date).
- `KitchenEngine` runs the engine on it: `PlanSimulator` for reservations and shortfalls, `Matcher`
  for every recipe, `Scorer` for today's dinner suggestions. The result is a `KitchenState`.
- It recomputes on a write to any table in `KitchenStateDao.TABLES`, a change to a setting the
  engine reads, or a new local day (`DayTicker`). Bursts within 150 ms become one recompute, but
  the first one computes at once; a newer trigger cancels a recompute still running.
- The state is shared on the app scope while anything collects it, and for 5 s after. The
  application warms it up at start so Today usually finds it ready.

**Always on hand.** `TrackingMode.ALWAYS_ON_HAND` (water) is the third tracking mode, stored as
text like the others, so it needed no migration. The engine treats such an ingredient as always
available: `Matcher` gives its lines `LineStatus.AlwaysOnHand`, `PlanSimulator`, the grocery
builder and `CookDeductionPlanner` skip them, and a substitute's part of it takes no stock
(`SubstitutePart.tracked`). Its old kitchen batches stay in the database but don't count:
`KitchenSnapshot.batchesOf` leaves them out (`KitchenSnapshot.counts`), and Use soon and the
digest skip them. Nutrition still counts the lines.

### Cooking several dishes

A meal cooked now (a main and sides) should be ready all at once, so each dish gets a start time
from `StartTimes.plan` in the engine's `cook` package (design: [cook a meal now](design/cook-a-meal-now.md)).

- Each `StartTimesDish` has a total in minutes: a recipe's prep plus cook minutes
  (`StartTimesDish.totalMinutes`), or minutes the user entered for this meal. A made-ahead or
  leftover dish counts as `REHEAT_MINUTES` (10). A dish with no total starts with the earliest dish
  and is listed in `StartTimesPlan.unknown`.
- A dish starts its total before the eat time, so the longest starts first. If the earliest start
  is past (eating now, or an eat time gone by), every start moves later by `StartTimes.shiftFor`
  so the earliest is now; `readyAt` moves with them and `shifted` is set ("Ready about").
- Starts within `TOGETHER_MINUTES` (2) of a group's first start take that start
  (`StartTimesPlan.groups`). Times are `Instant`s, so a clock change doesn't move them; a
  marinade's lead time isn't part of a total (`MarinadeTiming` warns about it).
- The planner is pure and keeps no state: a change to the eat time or a dish's minutes is a new
  `plan` call.

### Actions and undo

Every inventory change is an **action**: one or more `inventory_event` rows sharing an `action_id`,
each holding a snapshot of the item as it was (`item_snapshot`). Repository calls return the
`actionId` with their result (`AddItemResult.Added`, `AdjustResult.Updated`, `MoveResult.Moved`, …).

- `InventoryRepository.undo(actionId)` puts every item the action touched back as it was and
  deletes the action's events, in one transaction. It returns `Undone`, `NotFound` (unknown or
  already undone) or `Superseded` (a later action changed one of the items, or a deleted item's
  ingredient is gone); in the last two cases nothing changes.
- Cooking (`CookRepository.undoCook`, with the pending cook kept in `CookUndoStore`) and putting
  groceries away (`PutAwayRepository.undo`) build on it: they undo the inventory action and then
  their own rows, in one transaction.
- Screens show the result with `UndoSnackbarEffect` and an `UndoableAction(message, actionId)`.
  When the action happened on another screen, the id is passed back through navigation
  (`ui/navigation/UndoableResultNavigation.kt`).

### The seed catalog and the seed merge

The ingredient catalog (about 450 ingredients, with shelf lives, units, nutrition and
substitutions) is built from CSVs in `seed/` by `tools/build_seed.py` into
`app/src/main/assets/seed/sous-seed.db`. How it's built is in [tools/README.md](../tools/README.md),
the sources in [seed/README.md](../seed/README.md).

At every start, `SeedMerger.mergeIfNeeded()` compares the seed's `seed_version` with the applied
version stored in settings, and merges when the seed is newer (or the catalog is empty):

- `AssetSeedFile` copies the asset to no-backup storage so SQLite can open it.
- Categories match by name and take the seed's values.
- Ingredients match by `seed_key`. New ones are inserted. Unedited ones (`user_modified = false`)
  take the seed's values, keeping their id, the user's keep-stocked level and anything the user
  added. Edited ones are never touched. A new seeded ingredient whose name a custom ingredient
  already uses adopts that ingredient (keeping the user's values, except that an always-on-hand
  seed such as Water makes it always on hand).
- Substitutions match by `seed_key` the same way: unedited ones update, ones the user edited or hid
  stay.
- Cuisines are added by name. Seeded rows a later seed drops are left in place.
- The search rows (`ingredient_fts`) are rebuilt for every ingredient the merge wrote.

The applied version only moves after a merge commits, so a failed merge is retried on the next
start. To change the catalog, edit `seed/`, rebuild, and bump `seed/VERSION`.

### Start-up

`SousApplication.onCreate` starts, on the app scope: finishing an interrupted import
(`Importer.recover`), the warm-up of the kitchen state, the day rollover (eating the planned
leftovers of days that ended), the digest and nudge schedulers, and the seed merge.

## AI

AI is optional and off until turned on in Settings. Everything goes through one class.

### Providers and the router

- `AiProvider` is one backend: its `tasks`, its `availability` (a Flow), its `kind` (on device or
  cloud) and calls that return drafts. `AiTask` is what AI can do: `SUBSTITUTES`, `RUBS`
  (rubs and marinades), `RECIPES` (Suggest something new: meal, snack and dessert ideas), `PHOTO_EXTRACT` (a recipe from photos)
  and `CHAT` (Ask Sous).
- `AiRouter` is the only way in. With AI off, nothing is called. Otherwise it tries the providers
  that support the task: **on-device first** (private and free), then the **preferred cloud AI**
  from Settings, then the other cloud AI. A provider that isn't available (needs a download, its
  notice isn't accepted, offline, out of quota, not set up, not signed in) is skipped without being
  called. One that fails, is busy or finds the request too long hands over to the next. Output the
  parser can't read (`AiFailure.BadOutput`) is returned as it is, so the feature offers Try again
  rather than quietly asking someone else. When nothing can run, the router reports the most
  actionable reason.

| Provider | Runs | Tasks | Notes |
| --- | --- | --- | --- |
| Gemini Nano (`ai/nano`) | On device, ML Kit GenAI Prompt API (AICore) | Substitutes, rubs | About a 4,000-token window. Model download is followed in the app scope; busy is retried with backoff; AICore's battery quota becomes Quota. ML Kit's usage-statistics upload is removed in the manifest. |
| Gemini (`ai/gemini`) | Cloud, Firebase AI Logic on the Gemini Developer API's no-cost tier | All | The default cloud AI. |
| ChatGPT (`ai/chatgpt`) | Cloud, the user's own ChatGPT plan (Sign in with ChatGPT) | All | Optional. |

### Drafts only

Providers return **drafts and never write to the database**. Every reply is JSON in the shapes
documented in `AiDrafts.kt` and read by `AiDraftParser`. The app then checks each draft with its own
code (the catalog linker, `Matcher`), and nothing is saved until the user saves it, labelled source
AI. Ask Sous (`AiChat.kt`) keeps the conversation only in memory, sends a minimal
`KitchenContext` (names, amounts, types and cuisines; no ids, dates, ratings or history) and
checks every card against the user's own recipes and the catalog before showing it.

Calls come from the foreground UI only: the on-device model refuses background use.

### Suggest something new

`AiRecipeIdeas` (ui/suggest) asks for 3 ideas: a whole meal, a snack or a dessert (`IdeaKind`).
The design is in [docs/design/suggest-a-meal.md](design/suggest-a-meal.md).

- **Request** (`RecipeIdeasRequest`, prompt `ChatGptPrompts.recipes`, shared by Gemini and ChatGPT):
  - The cuisine and the other picks come first; what's in the kitchen is only a tie-breaker, and
    missing ingredients (staples too) are fine.
  - The 3 ideas are asked to spread from cookable now, to a few items to buy, to the best fit even
    if it needs a shop.
  - The user's recipes of the kinds asked for go by name and cuisine, for new dishes to be clearly
    different from.
  - A meal is a new main plus 1 or 2 sides (`SidesWanted`). The library sides and seasonings go as
    short references (`S1`, `L1`), never ids, and AI answers with them. A dish may be seasoned per
    the seasonings model (a library seasoning or a new one). A marinated main gives its hours, and
    the cookable-now idea keeps marinades within the time until the next meal.
- **Answer:** meals come in the `meals` shape (`AiMealDraft`, Gemini schema `GeminiShape.MEALS`);
  snacks and desserts in the recipes shape.
- **Checking** (`MealIdea`, `RecipeIdea`):
  - Readiness is Sous's own: draft lines through `AiDraftLines`, the user's dishes through `Matcher`.
    A meal's missing items are every dish's and seasoning's, each once.
  - A new dish named like a saved main, side, snack or dessert, or an earlier dish, is dropped
    (case and plural don't count); a meal whose main is dropped goes whole.
  - A side by a reference that wasn't sent, or that isn't a side, is dropped; a meal left with none
    is main-only. A seasoning that doesn't fit its dish, or (new) has a required line that doesn't
    link to the catalog, is dropped, the dish kept.
  - Ideas are sorted by Sous's missing count, fewest first, ties in AI's order.
- **Meal actions** (`SuggestedMeals`, #399): Cook now, Add to plan and Save recipes only save the
  new dishes directly (`RecipeRepository.createRecipe`, no form): only the lines `AiDraftLines`
  linked confidently are saved, the rest left out and listed on the sheet's Saved step, never
  added to the catalog. A new seasoning is saved first as a trial (`saveSeasoningTrial`, shared
  with Ask AI) and set as the dish's Comes with, so Compose and Add meal pre-select it; the user's
  sides go by id. Cook now opens `ComposeMeal(mainId, cookNow, sideIds, portions)`, Add to plan
  `AddToPlan`. Add missing saves nothing: the user's recipes' shortfall through `GroceryAdds`, new
  dishes' linked shortfall as ingredient items and unlinked lines as text items.

### Gemini

- **Setup on the phone.** `GeminiConfig` (project id, app id, API key) is entered in Settings > AI,
  from the project's `google-services.json` or by hand. No Firebase value is in the repository or
  the APK, and there is no google-services Gradle plugin: Firebase is started at runtime as a named
  app. `GeminiStore` seals the values and the accepted data notice with an Android Keystore key in
  `no_backup/`. Until the notice is accepted the provider is `NeedsConsent` and is never called.
- **Model chains.** Each free-tier model has its own allowance, so each task has a chain
  (`GeminiProvider.CHAINS`):

  | Task | Models, in order |
  | --- | --- |
  | Recipes, substitutes, rubs, chat | Gemini 3.5 Flash Lite → Gemini 3.1 Flash Lite → Gemini 3.8 Flash |
  | Photo import | Gemini 3.8 Flash → Gemini 3.5 Flash Lite → Gemini 3.1 Flash Lite |

  A model that reports a usage limit is skipped until it resets (a minute, or midnight Pacific for
  a daily limit), and the same request goes to the next model at once. The skips are kept in
  memory only. Gemini is `Quota` only when every model in the chain is out.
- **Waiting.** Each attempt has a timeout that covers the App Check exchange as well as the
  request. A busy service or a timed-out attempt is retried once; a request never waits more than
  about 2 minutes.
- **App Check.** Requests use limited-use App Check tokens from the **debug provider**, which works
  as a per-phone allowlist: each install makes a secret, Settings shows it, and it is registered in
  the Firebase console. Only registered phones can use the project, so someone else with the Sous
  APK can't spend its quota. A refused key, an unregistered secret or a disabled API is shown as a
  `GeminiProblem` in Settings.
- Prompts are shared with ChatGPT (`ChatGptPrompts`), with a JSON response schema
  (`GeminiSchemas`), so drafts read the same whichever cloud model wrote them.

### ChatGPT

- **Sign in.** `ChatGptAuth` opens ChatGPT's sign-in page in a Custom Tab and listens for the
  redirect on a loopback address, with a short foreground service keeping Sous alive meanwhile.
  The ID token's signature and claims are checked and the plan scope must be granted. Sous never
  sees the password.
- **Tokens.** `ChatGptTokenStore` seals the session with an Android Keystore key in `no_backup/`.
  Tokens refresh one call at a time; sign-out deletes them and revokes the refresh token. Nothing
  token-like is logged (`Redact`).
- **Requests.** The Responses API, streamed, with `store: false`. The model is the user's choice
  from the plan's model list, or Automatic. Usage limits become `Quota` until they reset.

## Export and import

Settings > Your data exports everything to one zip and imports it back, replacing all data
(`data/backup`).

- `data.json`: the only part an import reads. A header (`formatVersion` 1, `appVersion`,
  `databaseVersion`, `exportedAt`), every table except `ingredient_fts` as rows keyed by column
  name (ids and foreign keys as they are, enums by constant name, dates as ISO-8601), and every
  setting with its type.
- `recipes/<slug>.md`: one readable Markdown file per recipe, for people; never read back.
- `photos/<file>`: each recipe photo.

Not exported: app state (digest, nudge, timers), Gemini's setup, ChatGPT's tokens and the App
Check secret.

**Import** (`Importer`) first reads and checks the whole file into a staging directory: format and
database versions (a file from a newer Sous is refused), every table, every link between rows and
every photo. Only then does it replace every table in one transaction, swap in the photos, write the
settings, rebuild the search index, merge a newer bundled seed, reschedule the digest and nudge and
cancel cook timers. The photo swap is recorded with a marker so `Importer.recover` can finish it
on the next start after a crash.

**Changing the format.** The row classes in `ExportTables.kt` are the v1 file, frozen and separate
from the Room entities. A schema change adds a property with a default (or a table list defaulting
to empty) so v1 files still read (as `meal_dish.for_dish_id` did in version 6, with a side's old
Rubbed or Marinated mapped as the migration does in `RecipeRow.toEntity()`); a rename keeps the old name and translates it in `toEntity()`.
Only a change a v1 file can't express bumps `ExportFormat.FORMAT_VERSION`, with an upgrade step
from v1.
