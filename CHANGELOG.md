# Changelog

All notable changes to Sous are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Added

- Settings has a Nutrition section: pick nutrients to favour (fibre, iron, calcium, protein) and to go easy on (sodium, sugars, saturated fat), and set how much protein per serving counts as High in protein (20 g to start). What can I make and Plan my week rank recipes high in a favoured nutrient higher and ones high in a go-easy nutrient lower. Nothing is picked to start, so rankings stay as they were until you choose, and a recipe is never marked down for nutrients it has no data for. Sous doesn’t track what you eat.
- A recipe has a Nutrition section with the 12 nutrients per serving and their % Daily Value, plus High in and ⚠ caution badges at the top. It stays per serving whatever portions you pick, includes the rub or marinade you chose, and says which ingredients aren't counted and why, which optional ingredients are left out, and that sodium doesn't include salt added to taste. A recipe with no nutrition data yet lists the ingredients to link.
- The catalog has a No nutrition data filter that lists the ingredients without nutrition yet, so you can find the ones to link. It works with the category chips and search.
- Every seeded ingredient linked to the Canadian Nutrient File now has a typical serving size (for example 125 g of chicken, 140 g of apple or 15 ml of ketchup), ready for per-serving nutrition.
- Sauces, vinegars, cream, broths and canned and jarred goods now convert to and from grams, so a recipe can measure them either way. A can of chickpeas or kidney beans counts as its drained beans, so a millilitre amount of them now needs more cans than before (500 ml is about 1.3 cans, not 0.9).
- Suggestions show when nutrition moved them: a “High in fibre” chip for a nutrient you favour, and a “High in sodium” caution for one you go easy on.
- Recipe cards on the Recipes tab show up to two nutrition badges, High in first, and so do ingredient search results.
- What can I make cards and the plan's suggestions for an empty slot show up to two nutrition badges too, High in first, leaving out any a suggestion's reasons already say.
- The Recipes tab has a Nutrition filter: show recipes high in fibre, iron, calcium or protein, and leave out ones high in sodium, sugars or saturated fat. It works with the other filters and the search, and filters on all of a recipe's badges, not just the two on its card.
- What can I make has the same Nutrition filter, under the Mains / Sides / All switch, and says so when it hides every suggestion.
- An ingredient's page has a Nutrition section: its Canadian Nutrient File food, its badges per typical serving and the 12 nutrients per serving (for example “Per serving (125 ml, 129 g)”) or per 100 g. You can link a food by searching the list, change or remove the link, and Reset to default brings back a seeded ingredient's own link. An egg or a millilitre ingredient with no weight asks “1 egg = ___ g” so recipes can count it.
- New ingredient has an optional Nutrition field: search the Canadian Nutrient File and link a food as you add the ingredient, including from a recipe, or leave it unlinked.

## [1.1.0] - 2026-12-10

Pairings and polish: substitutions, rubs and marinades, reasons on suggestions, per-slot portions and cook notes.

### Added

#### Substitutions
- An ingredient's page lists its substitutions, with ratios and notes ("1 cup buttermilk = 1 cup milk + 1 tbsp lemon juice"). Add your own, edit any of them, say whether one works both ways, and bring back built-in ones you deleted.
- Substitutes you have in stock count toward a recipe ("Use onion instead of shallot"), including for "to taste" lines and staples you're out of. An ingredient a substitute covers drops off the grocery list.
- The recipe view, Today's cards and a planned meal's sheet say which substitute covers a line, with the amount and any note. Tap Switch to use another substitute or the original. For a planned meal the choice is kept, and Buy shallot instead puts the original on the grocery list.
- Mark as cooked takes the substitute from your kitchen instead of the original, and History says which substitutes each cook used.

#### Rubs and marinades
- Mark a main or side as rubbed or marinated, and give a marinade a minimum (and optional maximum) marinating time.
- A rubbed or marinated recipe has a rub or marinade slot. Pick one, or None this time. The picker shows how each pairing was rated and how ready you are, and lists only those that suit the recipe's protein until you turn that off. The rub's ingredients, scaled to your portions, count toward the recipe's readiness and Add missing to list.
- When you plan a rubbed or marinated meal, or accept one from Plan my week, Sous picks the rub or marinade for you: your best-rated pairing first, skipping the one you used last time. Change it from the meal's sheet. Today's cards and Tonight show it ("with Cajun rub").
- Marinades carry a lead time. The Plan tab's prep line and the daily digest tell you when to start ("Start Teriyaki marinade tonight for tomorrow's Salmon"), and the recipe shows how long to marinate.
- If it's too late to marinate when you plan a meal, change its marinade or accept a Plan my week draft, Sous says so and lets you move the meal to another day, pick another marinade, or keep it anyway. Moving a marinated meal only offers days with time to marinate.
- A made-ahead batch of a rub or marinade stands in for its ingredients: in the recipe's readiness, the grocery list and the plan. Cooking uses the batch instead of the spices (a marinade is set to Out, a rub keeps its level unless you change it), and a frozen batch reminds you to thaw it.
- Rate a rub or marinade with the dish it seasoned from the rating card ("How was Roast chicken + Cajun rub?"). A rub's or marinade's page lists the dishes it has been paired with and how each went.

#### Suggestions
- Suggestions show why they're picked, as chips such as "Uses chicken · expires tomorrow", "Not made in 3 weeks", "30 min" and "Liked last time", with any real drawback ("Made 4 days ago", "1 h 30 min on a weeknight") in a different colour. A recipe opened from a Today card lists every reason under Why this.

#### Planning
- Set how many portions any lunch or dinner is for, empty slots included, and reset it to the default. Suggestions match those portions. If a meal now eats more than it cooks, Sous asks whether to cook more, and a leftovers slot warns when the leftovers no longer cover every slot.
- An optional weekly "Plan your week" reminder, off by default. Turn it on in setup or Settings › Notifications and pick its day and time. It's skipped when the week is already planned.

#### Cook notes
- Add a note to a recipe from its page, from Mark as cooked ("Note for next time") or from the rating card. The latest note shows at the top of the recipe, all notes are listed newest first with the cook each came from, and you can edit or delete them.

### Changed

- A planned meal's Change portions is now Change portions cooked, next to the new portions eaten there.
- Shortfall amounts for counted items read as you'd buy them ("2 cartons short", "⅓ can short") instead of raw decimals.

### Fixed

- The daily digest no longer stops arriving after a run that takes too long.
- The grocery list now lists a "to taste" ingredient that will be past its use-by by the meal's day.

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

[Unreleased]: https://github.com/asmahood/sous/compare/v1.1.0...HEAD
[1.1.0]: https://github.com/asmahood/sous/compare/v1.0.0...v1.1.0
[1.0.0]: https://github.com/asmahood/sous/releases/tag/v1.0.0
