# Changelog

All notable changes to Sous are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Added

- Suggestions now show why they're picked. Cards on Today and an empty slot's suggestions have chips such as "Uses chicken · expires tomorrow", "Not made in 3 weeks", "30 min", "Makes 6 · covers 3 days" and "Liked last time", and any real drawback ("Made 4 days ago", "1 h 30 min on a weeknight") is shown in a different colour. A recipe opened from a Today card lists every reason under Why this.
- Mark a main or side as rubbed or marinated, and give a marinade how long it needs: at least so many hours, and optionally no more than so many.
- An optional weekly "Plan your week" reminder, off by default. Turn it on during setup or in Settings › Notifications and pick its day and time (Sunday at 10 am unless you change it). It's skipped when the next 7 days are already planned, goes away once they are, and tapping it opens Plan my week.
- An ingredient's page lists its substitutions, with ratios and notes ("1 cup buttermilk = 1 cup milk + 1 tbsp lemon juice"). Delete one with undo, and bring back built-in ones you deleted.
- Add your own ingredient substitutions, or edit any of them, from an ingredient's page: pick one or more ingredients with amounts, add a note such as "baking only", and say whether it works both ways.
- Substitutes you have in stock now count toward a recipe ("use onion instead of shallot"), and an ingredient a substitute covers drops off the grocery list.
- A substitute you have in stock now also stands in for a "to taste" ingredient or a pantry staple you're out of in your planned meals, so the grocery list no longer asks you to buy it for that meal.
- A recipe shows which substitute covers a line, with the amount to use and any note ("Use onion instead · 1 onion"). Tap Switch to use another substitute you have, or the original; for a planned meal the choice is kept for that meal. Today's cards say "Use onion instead of shallot" too.
- Mark as cooked shows the substitute each ingredient uses ("Onion for shallot · 150 g") and takes it from your kitchen instead. Tap Switch to use another substitute or the original; choices made on the recipe start the review. History and a recipe's cook history say which substitutes each cook used ("Used onion for shallot").
- The daily digest tells you when to start a marinade ("Start Teriyaki marinade tonight for tomorrow's Salmon"), and the digest screen lists it with how long it marinates and a link to its recipe.
- A rub or marinade you made ahead and froze now reminds you to thaw it: on the recipe's card, Tonight, the Plan tab's prep line and the daily digest, where Thawed moves it to the fridge.
- When you plan a rubbed or marinated meal, or accept one from Plan my week, Sous picks its rub or marinade for you: your best-rated pairing first, skipping the one you used last time. Its ingredients count toward the grocery list and what's reserved.
- What can I make now matches rubbed and marinated mains together with their rub or marinade.
- A planned meal's sheet lists the substitutes it uses ("Use onion instead of shallot"), with Buy shallot instead to put the original on the grocery list, and Use onion to go back. The grocery list shows the same choice on a meal's line ("(instead of onion)").
- A rubbed or marinated recipe shows its rub or marinade, with Change to pick another or None this time. The picker shows how each pairing was rated and how ready you are with it, and lists only those that suit the recipe's protein until you turn that off. The rub's ingredients, scaled to your portions, are listed in their own group and count toward the recipe's readiness and Add missing to list. A made-ahead batch is used in their place when you have one, and a marinade says how long to marinate. For a planned meal the choice is saved to the meal, and Cooked it records the rub or marinade with the recipe.
- Rate a rub or marinade with the dish it seasoned: the rating card asks "How was Roast chicken + Cajun rub?", one tap rates the dish and the pairing alike, and Rate separately gives the pairing its own row. A rub's or marinade's page lists the dishes it has been paired with, how often, and how the latest pairing went.
- A planned meal's sheet shows its rub or marinade ("Rub: Cajun rub"), with Change to pick another or None this time. If it's already too late to marinate for the time a marinade needs, when you plan the meal or change its marinade, Sous says so and lets you move the meal to another day, pick another marinade, or keep it anyway.
- Today's cards and Tonight show the rub or marinade a meal is matched with ("with Cajun rub"); open the recipe to change it. The Plan tab's prep line names the marinade ("Start marinating Roast chicken in Teriyaki marinade for Tue dinner").
- Cook notes: add a note to a recipe any time from its page, from Mark as cooked ("Note for next time") or from the rating card ("Add a note"). The latest note shows at the top of the recipe, the Cook notes section lists them all newest first with the cook each came from, and each cook in the recipe's history shows its notes, with Add note for that cook. Tap a note to edit or delete it.
- Set how many portions any lunch or dinner is for from its sheet on the Plan tab, empty slots included, for guests or someone away, and reset it to the default. Today's suggestions and an empty slot's suggestions are matched at those portions. If a planned meal's slot now eats more than it cooks, Sous asks whether to cook more; a leftovers slot shows the portions left unassigned and warns when the leftovers no longer cover every slot they're planned for.

### Changed

- A planned meal's Change portions is now Change portions cooked, next to the new portions eaten there.

### Fixed

- Shortfalls of things you count read as sensible amounts: a planned meal's Missing list, Mark as cooked and the grocery list's meal lines say "2 cartons short" or "⅓ can" instead of "1.11 carton", and a recipe says "have 1 carton of 1¼ cartons".
- The daily digest no longer stops arriving after a run that takes too long; the next day's digest stays scheduled.
- The grocery list no longer asks for a rub's or marinade's ingredients when you have a made-ahead batch of it, and now lists a "to taste" ingredient that will be past its use-by by the meal's day (or shows the substitute that covers it).
- The Plan tab's "Start marinating" reminder now uses the planned marinade's time.
- Accepting a Plan my week draft now warns when a meal's marinade can't marinate long enough in time: the Plan tab opens the meal so you can move it to another day, pick another marinade, or keep it anyway.
- A recipe opened from a planned meal now shows the same substitute as the plan and grocery list when an optional ingredient of the recipe uses the same item.
- Marking a meal cooked with a made-ahead rub or marinade now uses the batch instead of taking its spices from your kitchen. The review lists the batch: a marinade is set to Out and a rub keeps its level unless you tap Low or Out.
- A recipe's marinate warning no longer says "dinner is in 0 h": under an hour it gives the minutes left, and once there's no time it says it's too late to marinate for tonight's dinner. The Plan tab's prep line says when it's too late to marinate instead of "Start marinating", and moving a marinated meal from its day's details only offers slots with time to marinate.

## [1.0.0] - 2026-12-10

The first release. Sous knows what's in your kitchen and what's about to go off, suggests what to cook, plans your week around batch cooking and leftovers, and builds the grocery list for whatever's missing.

### Added

**Kitchen & inventory**

- A built-in catalog of over 400 common ingredients, each with a category, aliases and shelf lives for the pantry, fridge and freezer (from Health Canada where it covers an item, otherwise USDA FoodKeeper). It works offline.
- Add your own ingredients, and edit any ingredient's category, unit, unit weights, shelf life per location, usual location and aliases. Built-in ingredients can be reset to their defaults.
- Mark an ingredient as "keep stocked" with a minimum amount; dropping below it marks it Low.
- Track food in the Pantry, Fridge and Freezer: exact amounts for things you count or weigh, and Full / Low / Out for staples like spices, flour and oil.
- Use-by dates are estimated automatically and can be edited. Marking a jar or can as opened recalculates its use-by.
- The Kitchen tab shows your food by location, with several batches of the same thing grouped under one row. Sort by category or use-by, search, and see Leftovers and Low badges at a glance.
- Add a single item, or bulk add many at once by browsing the catalog by category, with a Starter staples shortcut.
- For any item: change the amount, use some, use it all, set its level, throw it out with a reason, mark it opened, or see its history. Most changes can be undone straight away.
- Move all or part of an item between locations. Its use-by is recalculated and the date it was frozen is recorded. You're warned before freezing food that's past its use-by, and thawed raw meat and seafood isn't offered for refreezing.
- A Use soon list shows food nearing its use-by, earliest first, plus a Past use-by section, with quick actions to find recipes, freeze, use or throw out. Its count shows on Today and Kitchen.
- Leftovers and made-ahead rubs and marinades show up in your kitchen like any other food.

**Recipes**

- Create recipes with a type (Main, Side, Spice rub or Marinade), servings, prep and cook time, ingredients, steps you can reorder, and a photo. Mains and sides also record how long leftovers keep and whether they freeze well.
- Type ingredients naturally ("2 cloves garlic, minced"). Sous suggests the matching catalog ingredient, learns from your corrections, and asks once when it needs a unit equivalent ("1 cup ≈ ___ g").
- Mark ingredients as optional or "to taste", so garnishes don't stop a recipe from being ready.
- Tag recipes with cuisines, a main protein (suggested from the ingredients) or, for rubs and marinades, what they suit, plus your own tags. Rename or delete your own cuisines and tags from Settings.
- Browse your library with readiness and rating on each card. Search by name or by one or more ingredients, filter by type, cuisine, protein, tag and total time, and sort.
- Jump to "Recipes using this" from any kitchen item or the Use soon list.
- Each recipe shows every ingredient as in stock, short, missing or reserved for a planned meal, and a Ready / Almost / Needs shopping summary.
- Scale a recipe to any number of portions, with amounts shown in readable units.
- Edit, duplicate and delete recipes.
- See each recipe's cook history, and browse every cook on the History screen, filtered by recipe, cuisine or protein. A cook logged by mistake can be deleted, and within a day its ingredients can be put back.

**Today**

- What can I make: your recipes sorted into Ready, Almost (1–3 missing) and Needs shopping, for mains, sides or both.
- Suggestions are ranked by food that's about to expire, fewest items to buy, variety, the time you have, and how well a recipe batch-cooks. Recipes you rated 👎 sink to the bottom.
- Cards say when something needs thawing or a marinade won't be ready before dinner.
- From a suggestion, open the recipe, cook it, add it to the plan, or add an Almost recipe's missing items to the grocery list in one tap.
- A Tonight card for today's planned meal, a Leftovers card where you can eat a portion, and your Use soon count.
- If a planned meal wasn't marked cooked, Sous asks whether you cooked it, want to move it, or want to remove it. Leftovers marked eaten automatically can be corrected.
- Mark a meal as cooked: review the portions and amounts used, confirm optional ingredients and staple levels, and send leftovers to the fridge or freezer with a use-by. Undo if you tapped it by mistake.
- After cooking, a card asks "How was it?" with 👍 / 😐 / 👎, with sides rated separately. Ratings shape future suggestions.

**Plan**

- See your week as lunch and dinner slots (Cook, Leftovers, Skip or Empty), with each cook linked to the meals its leftovers cover. Scroll on to later weeks.
- Add a meal with sides, choose how many portions to cook, and accept the suggested leftover slots or pick your own. Move, skip or remove meals.
- Empty slots offer leftovers that will still be good and suggestions that fit.
- Add a recipe or suggestion to the plan from wherever you find it.
- Ingredients for planned meals are set aside, so suggestions don't use Thursday's chicken, and you're warned before cooking with them.
- At the end of each day, planned leftovers are counted as eaten.

**Plan my week**

- Choose which days to plan and which dinners you can cook on, and Sous proposes a meal for each, sized to cover the days until the next cook.
- Proposals use expiring food first, avoid repeating a cuisine or protein on back-to-back cook days, and pre-assign leftovers.
- Swap, lock or remove any meal, add a side, reassign leftovers, and regenerate everything you haven't locked.
- A summary shows how many grocery items the plan needs and how much of your use-soon food it uses. Accept it to write it into your plan.

**Grocery list & put away**

- The list builds itself from what the next week's planned meals are short of, showing which meals need each item, plus staples running low and keep-stocked items below their minimum. It updates as the plan and kitchen change.
- Items you remove stay off the list until you need more.
- Add items from the catalog or as plain text (paper towels), edit or remove them, and add ingredients from recipes and kitchen items.
- The list is grouped by category in your store's order, which you can rearrange.
- Tick items into your cart while you shop, then Put away at home: amounts, locations and use-by dates are filled in for you. Sous suggests the freezer for food you won't use before it goes off, sets staples to Full, and lets you add anything extra you bought. Your kitchen updates and the list recalculates.

**Daily digest**

- One notification a day (5 pm by default), only when there's something to say: tonight's dinner, food to use soon, and anything to move from the freezer for tomorrow.
- Tap it to open the digest, with quick actions to find recipes, freeze an item or mark it thawed.
- Optional exact timing. If notifications are off, the digest shows on Today instead.

**Settings & setup**

- A short first-launch setup asks for your dinner portions, offers the daily digest, and leads into bulk add to stock your kitchen.
- Settings for dinner and lunch portions, dinner time, the use-soon window, how long leftovers can be planned, max cook time on weeknights and weekends, which days count as the weekend, store section order, and the digest's time and timing.
- Your data is backed up automatically to your Google account. Recipe photos aren't included.

### Known limitations / coming in 1.1

- Substitutes: using an in-stock substitute for a missing ingredient.
- Rub and marinade pairing: choosing a rub or marinade for a main, scaling it with the main, and rating the pairing.
- Reasons on suggestion cards explaining why a recipe is suggested.
- The weekly plan nudge notification.
- Marinade start reminders in the daily digest.
- Cook notes.

[Unreleased]: https://github.com/asmahood/sous/compare/v1.0.0...HEAD
[1.0.0]: https://github.com/asmahood/sous/releases/tag/v1.0.0
