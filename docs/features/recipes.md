# Recipes

![A recipe](../images/recipe.png)

The **Recipes** tab is your recipe library. Every recipe shows whether you can make it now:
**Ready**, **Almost** or **Needs shopping**.

## Finding a recipe

- **Search recipes** by name.
- Filter by **Ingredient** (recipes that use all of the ones you pick), **Type**, **Cuisine**,
  **Main protein**, **Tag**, **Max time** or **Nutrition**. **Clear all** removes the filters.
- **Sort** by **Name**, **Readiness**, **Rating**, **Total time**, **Recently cooked**, **Least
  recently cooked** or **Protein per serving** (most first, with each card showing its grams, like
  "24 g protein"; recipes without nutrition data come last). With **Type** set to **Snack** and
  **Nutrition** to **High in protein**, it lists your high-protein snacks. Sorted by protein, or
  filtered to something High in, cards show that badge first.
- **Recipes using this** on a kitchen item, or **Recipes** in Use soon, opens the list filtered
  to that ingredient.

The top bar also has **Compose a meal** (see [plan.md](plan.md#compose-a-meal)) and the
**Ingredient catalog**.

## A recipe

A recipe shows its photo, type, servings and times, then:

- **Portions**: scale the recipe to the portions you want, to your household, or ×2.
- Whether it's ready, what's missing, and whether something needs thawing or marinating first.
  **Add missing to list** puts what's missing on the grocery list.
- **Ingredients**, each with its state: "In stock", "Short: have 200 g of 400 g", "Missing",
  "In the freezer: thaw first", and so on. Water, and anything else switched to **Always on
  hand**, is "Always on hand": never missing, and still counted in nutrition (see
  [kitchen.md](kitchen.md#exact-amounts-levels-or-always-on-hand)).
- **Steps**, **Nutrition**, **Cook notes** and **Cook history**.

**Start cooking** opens cook mode and **Cooked it** marks it cooked (see
[cooking.md](cooking.md)); a snack or dessert has **Made it** instead (see
[Snacks and desserts](#snacks-and-desserts)). The ⋮ menu has **Compose a meal**, **Add to plan**, **Duplicate** and
**Delete**. Deleting a recipe keeps its past cooks in your history.

## Adding a recipe

There are three ways to add one.

**By hand.** Tap **New recipe** (or **New recipe > Type it in**). Fill in the **Name**, **Type**
(**Main**, **Side**, **Spice rub**, **Marinade**, **Glaze**, **Dressing**, **Sauce**, **Snack** or **Dessert**), what it makes, prep and cook times, ingredients
(one per line, like "2 cloves garlic, minced"), steps, cuisine, main protein and tags. Add a photo
from the gallery or the camera. Sous links each ingredient line to its catalog; check the ones it
highlights before you save.

**Share a web page.** In your browser (or any app), share a recipe page to **Sous**. Sous
fetches the page, reads the recipe and its photo, and opens it as a new recipe with "Imported from
…". Check it and **Save**. If the page has no recipe Sous can read, paste the ingredients and steps
instead (**Paste instead**). Sous warns you if you already imported that page.

**From photos (AI).** With a cloud AI set up, **New recipe > From photos** reads a recipe from a
book or card: **Take photo** or **Choose photos**, one per page in order (up to 6), then **Read
recipe**. The draft opens as a new recipe with your photos beside it, and highlights what to check
against them. If it can't read the photos, **Enter it myself**. See [ai.md](ai.md).

## Rubs, marinades, glazes, dressings, sauces and pairings

Rubs, marinades, glazes, dressings and sauces are recipes too, of type **Spice rub**, **Marinade**,
**Glaze**, **Dressing** or **Sauce**.

A recipe's **Seasoning** says what it's paired with:

- a main is **None**, **Rubbed**, **Marinated** or **Sauced**;
- a side is **None**, **Seasoned** (it uses your spice rubs, so one blend can do a steak and the
  carrots), **Glazed**, **Dressed** or **Sauced**.

Changing the type resets a Seasoning the new type can't have.

A **Marinated** main has its own marinating time: **Marinate at least** and **No more than** some
hours. The time belongs to the dish, not the marinade, so one marinade can take 1 hour on chicken
and 4 on beef. A marinated dish without a time says **Marinate time not set** and gets no too-late
warning. Rubbed dishes have no wait: a rub is dry spices used straight away (an oil-based rub left
to sit is a marinade).

A seasoned main or side can say what it **Comes with**: its own rub, marinade or sauce, like the
one a cookbook recipe gives. Tap **Comes with** to choose one of yours of that kind (those that suit
the dish's protein come first), **None**, or **New marinade** (or rub, glaze, dressing or sauce) to
write it there and then; saving it brings you back with it chosen. Changing the Seasoning clears a
Comes with of the wrong kind. The recipe shows **Comes with: …**; tap it to open that recipe.

When an imported recipe (a shared page, pasted text, photos or an AI idea) has its own rub,
marinade, sauce, glaze or dressing as a separate list ("For the marinade"), Sous takes those lines
out of the dish, sets its Seasoning (a page's glaze or dressing makes it a side), and shows that
seasoning under **Comes with** as "… (new)". When you **Save**, Sous asks **Save its marinade
too?**: **Save marinade** opens it as a new marinade, filled in from the import and suiting the
dish's protein; saving it links it as Comes with and saves the dish. **Keep in this recipe** puts
its lines back among the dish's. Choosing another Comes with, or **None**, skips the question.
Only the first such list is taken; a second stays with the dish.

A seasoned main or side has a slot named for it: **Rub**, **Marinade**, **Seasoning**, **Glaze**,
**Dressing** or **Sauce**. Sous starts with the one you last used with this recipe, else the one it
comes with; it never switches to a different one on its own. With neither, the slot says **No rub**
(or marinade, sauce and so on) with **Choose**; that never stops you planning or cooking. Its
ingredients are listed with the recipe's, and a planned marinade adds a "Start marinating…"
reminder to the plan.

**Change** (or **Choose**) opens the seasoning picker:

- **Used before**: the ones you've used with this recipe, what it comes with first ("Comes with
  this recipe"), each with when you last used it and how you rated it with this dish ("Not tried
  with this" if you haven't).
- **Try something new**: **From your library**, every one of that kind, those that suit the dish's
  protein first ("Suits chicken"; a side without one: vegetables) and the rest after, none hidden.
  A long list has a search box. With Gemini or ChatGPT set up, **Ask AI** asks for up to three
  that suit this dish, from your library or new from your kitchen (see
  [ai.md](ai.md#what-ai-can-do)).
- **None this time**: cook it plain this once.

Each shows whether you have what it needs ("With it: ready", "With it: missing 2") or its
made-ahead batch. The same picker is used everywhere you add or change a seasoned dish: the recipe,
Add meal, Compose a meal, Plan my week, a planned meal, Mark as cooked and cook mode.

A seasoning AI made up for one meal is a **trial**: it isn't in your recipe list yet. Its recipe
page has **Save to library** to keep it. After you cook a meal with it, Sous asks **Keep … in your
library?**: **Keep** adds it to your library; **Discard** hides it, but the meal keeps its history.
Dismissing the question leaves it a trial. A trial no cooked meal used and nothing has planned
for 30 days is deleted.

A rub, glaze or dressing you made ahead and kept in the kitchen is used as a **Made-ahead batch**
instead of its ingredients. Each one's **Cook history** lists the mains and sides you've **Paired
with** it.

With AI on, **Suggest a rub** or **Suggest a marinade** on a main, and **Suggest a seasoning**,
**Suggest a glaze** or **Suggest a dressing** on a side, asks AI for ideas from what you have. See
[ai.md](ai.md#what-ai-can-do).

## Snacks and desserts

Snacks (smoothies are snacks) and desserts are made on their own, never planned: they aren't offered
in plan slots, **Plan my week** or **Compose a meal**. Their form has **Leftovers keep** (4 days
unless you change it: say 1 for a smoothie) and **Freezes well**, but no main protein, **Suits** or
**Seasoning**.

Find them in the Recipes tab (**Type**: **Snack** or **Dessert**) and in **What can I make** on
Today (see [today.md](today.md#what-can-i-make)). Their readiness is for one batch, at the recipe's
own servings.

**Made it** (on the recipe, or at the end of cook mode) opens **Mark as made**: **Made** (the
servings; the recipe's by default), **Eaten now** (1 by default) and **Left over**, which can go to
the fridge or the freezer. **Mark made** takes the ingredients from the kitchen like a cooked meal,
with **Undo** ("Made Protein balls"). The servings left over go into the kitchen with the
recipe's use-by, under **Leftovers**, and you eat them one at a time from the Kitchen or Today's
Leftovers card (see [kitchen.md](kitchen.md#finding-things)). Making one shows in your history and asks
for a rating like a meal; variety stats count only mains and sides.

## Substitutions

When an ingredient is missing and you have something that can stand in, the recipe says "Use
buttermilk instead" or "Substitute available: …". Tap **Switch** or **Use it**; you can always go
back to the original.

Substitutions come from the catalog (**Built-in**) or from you (**Mine**). Manage them on the
ingredient's page in the **Ingredient catalog**, under **Substitutions**: **Add substitution**,
**Edit** or **Delete**. Deleting a built-in one hides it, and you can restore it later. Editing a
built-in one makes it yours.

With AI on, **Ask for a substitute** on a missing ingredient asks AI for a substitute from what you
have. **Use it this time** uses it once; **Save** adds it to the ingredient's substitutions.

## Nutrition

Each recipe has a **Per serving** nutrition panel (calories, fat, sodium, carbohydrate, fibre,
sugars, protein and more, with % daily values), worked out from the catalog. If some ingredients
have no nutrition data, the panel says how many weren't counted. Salt added to taste isn't
included.

Badges call out what stands out: **High in fibre**, **High in iron**, **High in calcium**, **High
in protein**, and warnings for **High in sodium**, **High in sugars** and **High in saturated
fat**. Set what counts as high in protein, and which nutrients to favour or go easy on, in
**Settings > Nutrition** (see [settings-and-data.md](settings-and-data.md)).

## Cuisines, tags and the ingredient catalog

- **Cuisines & tags** (in Settings) renames or deletes your own cuisines and tags. Built-in
  cuisines can't be changed.
- The **Ingredient catalog** lists every ingredient Sous knows (about 450 to start with). Open one
  to change its category, usual location, shelf life, tracking (or switch it to **Always on
  hand**), units, other names, nutrition and substitutions, or add your own with **New ingredient**. **Reset to default** undoes your edits to
  a built-in ingredient.
