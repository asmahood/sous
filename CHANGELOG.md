# Changelog

All notable changes to Sous are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [2.7.1] - 2026-12-23

Better AI suggestions, from real-world checks with Gemini.

### Fixed
- Plan it with AI covers every dish in the meal: if the AI leaves a dish out, the plan adds that dish's start time instead of skipping its cooking.
- Suggest something new keeps to the cuisine you pick, sides included (your own sides only when they fit it), gives realistic cooking times and reasons specific to each dish, and remembers your last cuisine and kind while the app is open. A new seasoning says it's saved as a trial only when you save the meal.
- Ask AI in the seasoning picker gives up to three options again instead of just one, and a new idea's name matches what's in it (no more citrus marinades without any citrus).

## [2.7.0] - 2026-12-23

Suggest something new gives whole meals true to the cuisine you pick, a main with your sides or new ones, ordered by how much you'd need to buy.

### Added
- Suggest something new suggests whole meals: a new main with one or two sides, each one of your recipes or a new one, with any rub, marinade, glaze, dressing or sauce. Cook it now, add it to the plan, or just save its recipes in one tap (new seasonings are saved as trials), or add what it's missing to your grocery list.

### Changed
- Suggest something new asks for a Meal, Snack or Dessert (with 1, 2 or any sides for a meal) instead of a Main, Side, Snack or Dessert. Today's Mains, Sides and All filters open it on Meal.
- Suggest something new stays true to the cuisine you pick instead of bending to what's in your kitchen, lists what you'd need to buy, and orders its ideas from fewest to most items to buy. Ideas are clearly different from recipes you already have.

## [2.6.0] - 2026-12-23

Cook a meal now: pick a main and sides from Today, say when you want to eat, and Sous tells you when to start each dish so they're ready together, with reminders and an optional AI cooking plan.

### Added
- Cook a meal on Today: pick a main and sides, say when you want to eat (now, in an hour or a time later today) and start cooking, without planning the meal first. Cook now in Compose a meal asks when you want to eat too.
- Cook mode for a meal of several dishes shows when to start each so they're ready together, with a reminder notification at each later start that opens that dish. Change the eat time or a dish's minutes there and the starts are planned again; a planned meal starts from its slot's time. Stop cooking, Done or marking the meal cooked cancels the reminders.
- Plan it with AI in cook mode's start times: with Gemini or ChatGPT set up, get a short timed plan for the meal (such as preheating the oven for both dishes, or starting the rice while the chicken roasts), with a reminder at each step. Back to simple start times brings back the start times; if AI can't make a plan, the start times stay.

### Fixed
- Tapping a cook timer's notification reopens cook mode with the sides' seasonings, glazes and dressings, and with any seasoning changed in cook mode.

## [2.5.0] - 2026-12-22

Seasonings redesign: each dish keeps its own rub, marinade or sauce and its own marinate time, and you choose something different only when you want to, from what you've used before, your library or AI. Sauces are new.

### Added
- Sauce recipes, and Sauced as a seasoning for mains and sides: sauces work like rubs, marinades, glazes and dressings in planning, cooking, the grocery list and made-ahead batches (a made-ahead sauce keeps 7 days).
- A seasoned recipe can say what it comes with, like a cookbook's own marinade: choose one of yours or create a new one right from the recipe form. The recipe page shows it, and you can tap through to it.
- After cooking a meal with a seasoning AI made up for it, Sous asks whether to keep it in your library: Keep adds it, Discard hides it but keeps the meal's history.
- Ask AI in the seasoning picker: with Gemini or ChatGPT set up, get up to 3 picks for this dish, each with why it suits it: ones from your library that fit its cut, cuisine and cooking method, or new ones made mostly from your kitchen. A new one is tried on this meal first and stays out of your library until you keep it; a new marinade can suggest a marinate time, which Sous asks before saving on the dish. Trials nobody cooked or planned for 30 days are cleared away.
- Importing a recipe that has its own marinade, rub, sauce, glaze or dressing as a separate list (from a web page, pasted text, photos or an AI idea) now sets the dish's Seasoning and, when you save, offers to save that part as its own recipe linked as Comes with, or to keep its ingredients in the dish.
- Suggest a sauce on the Recipes tab filtered to sauces and on a sauced dish's recipe page, and Ask Sous suggests sauces too; they save straight to your library like rubs and marinades.

### Changed
- A new seasoning picker everywhere you plan or cook a seasoned dish: Used before (what the recipe comes with first, with when you last used each and how you rated it), Try something new (your whole library of that kind, those that suit the dish's protein first, with a search box when it's long) and None this time. It replaces the "Only rubs that suit…" switch.
- You can choose a dish's rub, marinade or sauce on Add meal, on each Plan my week dinner before you accept it, and on the cook screen before you start; a dish with none yet says "No marinade" with Choose, which never stops you planning.
- Marinate time now belongs to the marinated dish, not the marinade, so one marinade can take 1 hour on chicken and 4 on beef: set it on the dish's form (the marinade form no longer has it). Your existing times move over from the marinade each dish last used (or the only marinade that suits its protein); a dish with neither says "Marinate time not set" and gets no too-late warning.
- When you plan or cook a seasoned dish, Sous starts with the rub, marinade or sauce you last used with it instead of switching to a different one each time.

### Fixed
- Cooked it on a Today suggestion now cooks it with the rub or marinade the card shows; it used to leave it out.

## [2.4.2] - 2026-12-22

Small fixes from a first day of real use.

### Fixed
- You can set the use-by date when adding an item to your kitchen or reviewing a bulk add, not only when Sous can't estimate one. It starts at Sous's estimate; a date you pick is saved as Set by you, and Reset goes back to the estimate.
- Today's recipe cards stack their buttons down the right edge, so the recipe name and details are no longer squeezed.

## [2.4.1] - 2026-12-22

Water no longer has to be kept in your kitchen.

### Fixed
- Water no longer has to be stocked in your kitchen: it's in the ingredient catalog as Always on hand, so recipes that use it are never missing it, and it's never reserved by the plan, put on the grocery list or used up when you cook. Any ingredient can be switched to Always on hand on its page (a Water you added yourself is switched for you), and Ask Sous and recipe ideas count it as on hand.

## [2.4.0] - 2026-12-22

Snacks and desserts: recipes you make on their own, tracked against your kitchen, with protein powders in the catalog and AI snack ideas.

### Added
- New recipe types Snack and Dessert (smoothies are snacks). They're made on their own rather than planned: making one takes its ingredients from the kitchen like a cooked meal, with Undo, history and a rating, and the servings you don't eat right away go into the kitchen as a prepared item with a use-by (4 days unless the recipe says otherwise), eaten one serving at a time. They're never part of plan slots, Plan my week or Compose a meal, and variety stats still count only mains and sides.
- Smoothie and high-protein staples in the ingredient catalog, with nutrition: whey protein powder, whey protein isolate, plant (pea) protein powder and casein, measured by the scoop (30 g) as well as by weight or spoon, plus skim milk powder, hemp hearts, almond and cashew butter, and frozen strawberries, raspberries and blackberries. "1 scoop protein powder" in a recipe links to whey protein powder. Where the Canadian Nutrient File has no good match, the ingredient page shows typical label values and names the product they come from.
- Snacks and desserts in the app: the recipe form has the Snack and Dessert types (with how many days the leftovers keep, and no seasoning), What can I make on Today has Snacks and Desserts chips with readiness for one batch, and the Recipes tab can sort by protein per serving. Made it on the recipe or after cook mode asks how many servings you made and ate now, with Undo, and the rest show under Leftovers in the Kitchen and on Today, to eat one at a time.
- With AI on, Suggest something new can suggest snacks and desserts (Type: Snack or Dessert, in snack-sized servings; What can I make filtered to Snacks or Desserts opens it that way), and Ask Sous suggests them too ("a high-protein snack from what I have", "something sweet tonight"), as cards marked New snack or New dessert with whether you can make them now. Save opens them as a Snack or Dessert, and Ask Sous knows your own snacks and desserts.

## [2.3.0] - 2026-12-21

Two-week plan: the Plan tab shows just this week and next week.

### Changed
- The Plan tab shows just this week and next week, starting on your phone's first day of the week. This week opens on today, with the days already gone folded into Earlier this week, and meals planned further ahead are listed under Later until their week comes. Add to plan, Move, Another day, leftover slots and Plan my week only offer days in these two weeks.

## [2.2.0] - 2026-12-21

Side seasonings: sides are seasoned, glazed or dressed, with Glaze and Dressing as new recipe types.

### Added
- New recipe types Glaze and Dressing. A side's Seasoning is now None, Seasoned, Glazed or Dressed: a seasoned side uses your rubs, a glazed side your glazes and a dressed side your dressings, picked by what suits vegetables (or the side's protein). When you plan a meal, each side gets its own pick, and its ingredients count in readiness, the plan, the grocery list and cooking, like a main's rub. A glaze or dressing made ahead keeps in the fridge for a week.
- Season, glaze or dress your sides in the app: the recipe form has the Glaze and Dressing types and a side's Seasoning choice, and a side's slot is called Seasoning, Glaze or Dressing, with Change, None this time and how you rated each with it. Plan slots and Compose a meal show and change each side's seasoning, glaze or dressing under the side, cook mode labels its steps ("Glaze: Honey butter glaze"), and History shows what each main or side was cooked with.
- Cook now and Straight to review in Compose a meal bring each side's seasoning, glaze or dressing along: cook mode shows its steps on the side's tab, Mark cooked uses its ingredients, and History and ratings show it with that side.
- With AI on, a side can Suggest a seasoning, Suggest a glaze or Suggest a dressing, and the Recipes tab filtered to glazes or dressings can suggest them too. Ask Sous suggests seasonings, glazes and dressings for sides ("What should I put on roasted carrots?") as cards you save as the right type, and knows your own glazes and dressings.

### Changed
- Marinades are for mains only: a side set to Marinated is now set to None, and a side set to Rubbed is now Seasoned. Its cook history and pairing ratings are kept.

## [2.1.0] - 2026-12-21

Ask Sous: a cooking-only chat that knows your kitchen, with cards you can open or save as recipes.

### Added
- Ask Sous: tap Ask Sous on Today to chat about what to cook. Sous knows what's in your kitchen and your recipes, answers follow-ups ("make it spicier"), and sticks to cooking. The chat isn't saved: closing it forgets it, and New chat starts over. When AI can't be used, Ask Sous says why instead of sending anything.
- Ask Sous answers come with cards: one of your recipes with how ready it is (tap to open it), a new recipe or a rub or marinade idea with what you have and what's missing (Save opens the recipe form, marked as from AI), or Compose a meal in a cuisine. Ask about meal plans, menus, shopping, techniques, leftovers or storing food too; seasoning questions come with a rub or marinade you can save.

### Changed
- The Gemini and ChatGPT notices now say that your Ask Sous messages are sent too.

## [2.0.1] - 2026-12-20

Cloud AI lasts the day: Sous moves between Gemini's free models when one reaches its daily limit.

### Fixed
- Gemini lasts the day on the free tier: when one Gemini model reaches its daily limit, Sous moves on to the next at once (Gemini 3.5 Flash Lite, then 3.1 Flash Lite, then 3.8 Flash; photo import starts with 3.8 Flash, the best at reading printed pages) and skips it until the limit resets at midnight Pacific. Settings > AI shows which Gemini model last answered, or which one reached its daily limit and which is used instead.

## [2.0.0] - 2026-12-20

AI assistant: substitutes and rub or marinade ideas from Gemini Nano on your phone, new recipe ideas and recipe import from photos with cloud AI (your own free Gemini project, or your ChatGPT plan), all as drafts you review. AI is optional, and nothing is sent until you set up and turn on a cloud AI.

### Added

#### AI
- Settings has an AI section: turn AI suggestions on or off, and see the AI model that runs on your phone (Gemini Nano, on phones that support it), whether it's ready, and a Download button with progress when it needs one.
- Ask for a substitute: when nothing you have in stock covers a missing ingredient, the recipe view (and an Almost card on Today) can ask AI for up to 3 substitutes made only from what you have, one ingredient or a few together, each with amounts and how it changes the dish. Use one just this time, or save it to your substitutions so matching uses it from then on.
- Suggest a rub or marinade: a rubbed or marinated recipe, and the recipe list filtered to Spice rub or Marinade, can ask AI for up to 3 ideas built from the spices and staples you have, optionally for a cuisine (and a protein, from the list). Each shows its ingredients and amounts, steps and what it suits, with what you have and what's missing checked by the app. Save one to review it in the recipe form; it's saved as a Spice rub or Marinade from AI and shows in the picker as not tried yet.
- Sign in with ChatGPT (optional): in Settings > AI, sign in with your ChatGPT account and Sous can use your ChatGPT plan for AI drafts when the on-device model can't help. Sign-in happens on ChatGPT's own page and has to finish within 3 minutes; the row shows whether it's ready, the model that last answered, a usage-limit message with Manage usage, and Sign out. Nothing is sent to OpenAI until you sign in, and your sign-in is never backed up or exported.
- Gemini as a cloud AI (optional, the default cloud AI): in Settings > AI, set up Gemini once with your own Firebase project's google-services.json (or its values), then turn it on after a one-time notice that the free tier may use requests to improve Google's products. The row shows whether it's ready, this phone's App Check token to register, Turn off and Remove setup. With Gemini and ChatGPT both available, choose your Preferred cloud AI. AI drafts that the on-device model can't make now say to set up or turn on Gemini in Settings > AI.
- Choose the ChatGPT model: in Settings > AI, while signed in to ChatGPT, pick a model your plan offers or leave it on Automatic, which uses a quick setting for substitutes and rubs, your plan's top model for recipe ideas, and a model that reads images for photo import. If a chosen model is no longer offered, Sous uses Automatic and says so.
- Suggest something new: What can I make, a recipe search by ingredient, and a use-soon item's Recipes can ask AI for up to 3 new recipes built from what's in your kitchen, using what needs using soon first and not repeating your saved recipes. Optionally pick main or side, a cuisine, a max time, the portions and ingredients it must use (the one you came from is already picked). Each idea shows its time, portions and whether you're Ready, Almost or Needs shopping, as the app works it out; open one for its ingredients, what's missing and its steps. Try again, discard them, or Save one to review it in the recipe form, with its prep and cook times; it's saved as a recipe from AI. With Gemini not turned on yet, its one-time notice shows right there.
- Import a recipe from photos: New recipe > From photos takes or picks photos of a cookbook page or recipe card (up to 6 pages, in order) and reads them with your cloud AI (Gemini, or ChatGPT). The recipe form opens filled in, with prep and cook times kept apart and anything AI wasn't sure of highlighted to check against the photos (a hard-to-read part comes back as AI's best guess, highlighted, rather than left out), which stay at the top of the form to look at; keep one as the recipe's photo. If the photos can't be read, enter the recipe yourself with them shown for reference.
- Honest waits in the AI sheets: while AI works on substitutes, rubs, new recipe ideas or photos, the sheet says which model is answering (also after falling back from the on-device model to the cloud) and how long to expect: up to half a minute on the phone, up to a minute from the cloud. After about 30 seconds it says it's taking longer than usual, and when the cloud AI gets no answer and tries again it says so; Cancel stays there throughout. A Gemini request now gives up after about 2 minutes instead of waiting over 3.
- No analytics from the on-device AI: Google's ML Kit library behind Gemini Nano would queue usage statistics for Google; Sous turns off its uploader, so nothing is queued or sent.

### Fixed
- Recipes that call for lemon, lime or orange juice by the spoon or cup now count it against your lemons, limes and oranges (about 3 tbsp of juice per lemon, 2 per lime, ⅓ cup per orange), and "lemon juice" finds Lemon.

## [1.4.0] - 2026-12-19

Insights and data: a Stats screen for waste, saves and cooking variety, and export and import of all your data to a file you keep.

### Added

#### Insights
- A Stats screen, opened from Today's top bar, shows how much you threw out this week or month against the same days before (in items and leftover portions), what you waste most and why, how many use-soon items you saved, and how varied your cooking was this month against last: recipes, cuisines and proteins.

#### Your data
- Export all your data from Settings › Your data: recipes with their photos, your own and edited ingredients, substitutions, the kitchen, the plan, history, ratings, notes and settings go into one file saved wherever you choose (phone storage, Google Drive), with each recipe readable as plain text. Import an export to replace everything, for example on a new phone: Sous checks the file first, shows what's in it and asks before replacing anything, and a file that isn't an export, is damaged or comes from a newer Sous is turned away with nothing changed.

## [1.3.0] - 2026-12-13

Convenience: cook mode with step timers, compose a meal from a cuisine or a main, and import a recipe by sharing a web page. This is the first release that goes online, and only when you share a page to it.

### Added

#### Cooking
- Start cooking on a recipe, a planned meal's details or Today's Tonight card opens cook mode with the portions, substitutes and rub or marinade you chose. Cook mode lets you switch between a meal's dishes, labels the rub or marinade steps that come first ("Rub: Cajun rub", or "Use your made-ahead Lemon marinade"), warns on the marinade's first step when it won't fit before dinner, and shows each dish's latest cook note.
- In cook mode, tap a time in a step ("simmer 20 minutes") to start a timer. Running timers count down above the steps and can be cancelled there or from the notification; a timer keeps going with the app closed, and tapping its alert opens cook mode for that dish. Sous asks once to allow exact alarms, since alerts may be a few minutes late without them.

#### Planning
- Compose a meal: start from a cuisine ("Italian night") or a main, see the mains ranked with why and how ready each is, then pick sides suggested for it (sides with no cuisine "go with anything") and its rub or marinade. Every dish is scaled to one portion count, and the meal shows its combined Ready, Almost or Needs shopping with what's missing. Open it from the Recipes tab, a main's menu or an empty plan slot, and cook it now: cook mode switches between its dishes and ends on Mark cooked (or go straight to the review).
- Add a composed meal to the plan: pick a day and slot (or use the one you composed it for), and its main, sides, portions and rub or marinade are planned together. You're warned if it's too late to start the marinade.

#### Recipes
- Share a web page to Sous to import its recipe, whether Sous is closed or already open: the recipe form opens filled in from the page. You're warned if you already imported that page and told if you're offline, and on a page without recipe data you can paste the ingredients and steps instead.
- An imported recipe's ingredient lines are linked to your catalog straight away, and any Sous isn't sure about are highlighted for you to check (Looks right, or pick another) before it saves. The recipe keeps the page it came from, and saving warns you if another recipe was imported from the same page.
- An imported recipe shows the site it came from ("From example.com"); tap it to open the original page in your browser.

### Changed

#### Privacy
- Sous now has internet access, used only to fetch a page you share to it and that recipe's photo, over HTTPS. Nothing runs in the background, and there are no analytics or cookies.

### Fixed

- Scaled ingredient lines read in kitchen fractions ("½ can crushed tomatoes", "⅓ onion") instead of rounding up to a whole one, a unit already in the ingredient's name is no longer said twice ("½ celery stalk", not "1 stalk celery stalk"), and a counted ingredient follows its new amount ("1 onion", not "1 onions"). This applies to the recipe view and cook mode.
- A planned meal's Missing list and its Ready, Almost or Needs shopping (in the plan slot's details and on Today's Tonight card) now match its recipe: an ingredient you have nearly enough of (at least 80%) no longer counts as missing, a required "to taste" ingredient you have none of now does ("Parmesan: out"), and a counted ingredient is checked against the kitchen fraction the recipe shows.

## [1.2.0] - 2026-12-11

Nutrition: per-serving nutrition for recipes and ingredients from Health Canada's Canadian Nutrient File, High in and caution badges, nutrition filters, and optional preferences that nudge suggestions. Sous doesn't track what you eat.

### Added

#### Recipes
- A recipe has a Nutrition section: the 12 nutrients per serving with their % Daily Value, and High in (fibre, iron, calcium, protein) and ⚠ caution (sodium, sugars, saturated fat) badges at the top. It stays per serving whatever portions you pick and includes the rub or marinade you chose. It also says which ingredients aren't counted and why, which optional ones are left out, and that sodium doesn't include salt added to taste.
- Recipe cards on the Recipes tab, What can I make and the plan's suggestions show up to two nutrition badges, High in first.

#### Filters
- The Recipes tab and What can I make have a Nutrition filter: show recipes high in fibre, iron, calcium or protein, and leave out ones high in sodium, sugars or saturated fat. It works with the other filters and the search.

#### Preferences
- Settings › Nutrition: pick nutrients to favour and to go easy on, and set how much protein per serving counts as High in protein. What can I make and Plan my week rank recipes high in a favoured nutrient higher and ones high in a go-easy nutrient lower, and suggestions show a chip saying so ("High in fibre"). Nothing is picked to start, so rankings stay as they were until you choose, and a recipe is never marked down for nutrients it has no data for.

#### Ingredients
- An ingredient's page has a Nutrition section: its Canadian Nutrient File food, badges per typical serving, and the 12 nutrients per serving or per 100 g. Link a food by searching the list, change or remove the link, and Reset to default brings back a seeded ingredient's own link. An ingredient measured by count or volume with no weight asks "1 egg = ___ g" so recipes can count it.
- New ingredient has an optional Nutrition field to link a food as you add it, including from a recipe.
- The catalog has a No nutrition data filter to find the ingredients still to link.
- Every seeded ingredient linked to the Canadian Nutrient File has a typical serving size (for example 125 g of chicken, 140 g of apple, 15 ml of ketchup).

### Changed

- Sauces, vinegars, cream, broths and canned and jarred goods now convert to and from grams. A can of chickpeas or kidney beans counts as its drained beans, so a millilitre amount of them needs more cans than before (500 ml is about 1.3 cans, not 0.9).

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

[Unreleased]: https://github.com/asmahood/sous/compare/v2.4.1...HEAD
[2.4.1]: https://github.com/asmahood/sous/compare/v2.4.0...v2.4.1
[2.4.0]: https://github.com/asmahood/sous/compare/v2.3.0...v2.4.0
[2.3.0]: https://github.com/asmahood/sous/compare/v2.2.0...v2.3.0
[2.2.0]: https://github.com/asmahood/sous/compare/v2.1.0...v2.2.0
[2.1.0]: https://github.com/asmahood/sous/compare/v2.0.1...v2.1.0
[2.0.1]: https://github.com/asmahood/sous/compare/v2.0.0...v2.0.1
[2.0.0]: https://github.com/asmahood/sous/compare/v1.4.0...v2.0.0
[1.4.0]: https://github.com/asmahood/sous/compare/v1.3.0...v1.4.0
[1.3.0]: https://github.com/asmahood/sous/compare/v1.2.0...v1.3.0
[1.2.0]: https://github.com/asmahood/sous/compare/v1.1.0...v1.2.0
[1.1.0]: https://github.com/asmahood/sous/compare/v1.0.0...v1.1.0
[1.0.0]: https://github.com/asmahood/sous/releases/tag/v1.0.0
