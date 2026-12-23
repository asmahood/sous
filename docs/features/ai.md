# AI and Ask Sous

![Ask Sous](../images/ask-sous.png)

AI in Sous is optional and off until you turn on **Use AI** in **Settings > AI**. It only ever
writes **drafts**: you see what it suggests, Sous checks it against your own kitchen and
recipes, and nothing is saved until you tap **Save**. With AI off, the AI buttons are hidden.

To set it up, see [AI-SETUP.md](../AI-SETUP.md). What's sent where is in
[PRIVACY.md](../PRIVACY.md).

## The three AI providers

| Provider | Where it runs | What it can do |
| --- | --- | --- |
| **Gemini Nano** | On your phone. Private and free; needs a supported phone and a download. | Substitutes; Suggest a rub, marinade, seasoning, glaze, dressing or sauce |
| **Gemini** | Online, in your own Firebase project's free tier. The default cloud AI. | Everything |
| **ChatGPT** | Online, with your own ChatGPT plan. | Everything |

## Which one answers

For each request Sous tries, in order:

1. **Gemini Nano**, if it can do the task and it's ready;
2. your **Preferred cloud AI** (Gemini unless you change it in Settings > AI);
3. the other cloud AI.

A provider that can't answer right now is skipped: not set up, not signed in, its notice not
accepted, still downloading, offline, or out of its limit. One that's busy or finds the request
too long passes it to the next. If AI's answer can't be read, Sous offers **Try again** instead
of quietly asking another provider. While it waits, Sous says who it's asking ("Asking Gemini Nano
for substitutes from what you have…") and roughly how long it can take.

Gemini uses several models and moves to the next when one reaches its free daily limit:

| Task | Gemini models, in order |
| --- | --- |
| Recipe ideas, substitutes, Suggest a rub (or marinade, seasoning, glaze, dressing, sauce), Ask AI in the seasoning picker, Ask Sous, Plan it with AI in cook mode | Gemini 3.5 Flash Lite → Gemini 3.1 Flash Lite → Gemini 3.8 Flash |
| Recipe from photos | Gemini 3.8 Flash → Gemini 3.5 Flash Lite → Gemini 3.1 Flash Lite |

Settings > AI shows which model answered last ("Last answered by Gemini 3.5 Flash Lite"). For
ChatGPT you choose the **Model**, or **Automatic**. Details and limits are in
[AI-SETUP.md](../AI-SETUP.md#8-free-tier-limits-and-which-model-answers).

## What AI can do

**Substitutes.** On a recipe or a suggestion with a missing ingredient, tap **Ask for a
substitute**. AI suggests up to three things you have that could stand in. **Use it this time**
uses one just for this cook; **Save** adds it to that ingredient's substitutions for good.

**Rubs, marinades, seasonings, glazes, dressings and sauces.** **Suggest a rub** or **Suggest a
marinade** on a main's rub or marinade slot, **Suggest a seasoning**, **Suggest a glaze** or
**Suggest a dressing** on a side's slot, and **Suggest a sauce** on a sauced dish's slot, ask for
ideas for its **Protein** and **Cuisine** from what you have. They're on the Recipes tab filtered
to rubs, marinades, glazes, dressings or sauces too. Each idea shows whether you have everything.
**Save** opens it as a new recipe for you to check, straight into your library: a seasoning
saves as a Spice rub (a side's seasoning uses your rubs), a glaze as a Glaze, a dressing as a
Dressing and a sauce as a Sauce, with what it suits.

**Ask AI in the seasoning picker.** When you choose a dish's rub, marinade, sauce, seasoning,
glaze or dressing (on Add meal, Compose a meal, Plan my week, the plan, the cook screen, Mark
cooked or the recipe page), **Ask AI** under **Try something new** asks what suits *this* dish.
It sends the dish's name, protein, cuisine and its steps (so AI can tell a whole roast chicken
from grilled thighs), your recipes of that kind, what's in your kitchen, and the ones you've
already used with it, to avoid. You get up to three options, each with a line on why it suits
the dish:
- **From your library**: one of your own. **Use this** picks it for the dish.
- **New idea**: a new one made mostly from your kitchen, with whether you have everything.
  **Use this** saves it as a **trial** and picks it: it plans, reserves and cooks like any
  seasoning but stays out of your library. After you cook the meal Sous asks **Keep it in your
  library?**; you can also save it from its recipe page any time. Trials nobody cooked and nothing
  has planned for 30 days are deleted.
- A new marinade can come with a marinate time for the dish. If the dish has none, Sous asks
  **Marinate <dish> for N hours?**: change the hours if you like and tap **OK** to save them on
  the dish, or **Skip**. If the dish already has a time, that time is used.

Ideas that name ingredients Sous doesn't know, or a recipe you don't have, are left out; when
that leaves nothing, the sheet says so with **Try again**. Ask AI needs a cloud AI (Gemini or
ChatGPT): it's hidden with only Gemini Nano.

**Recipe ideas.** **Suggest something new** (on Today, and on the Recipes tab when you filter by
ingredient) asks for new ideas true to the cuisine you pick, even when you'd need to buy things.
Choose a **Meal**, **Snack** or **Dessert**; for a meal, how many **Sides** (1, 2 or Any). Then
pick the **Cuisine**, **Max time** (for a meal, the whole meal), **Portions**, and anything it
**Must use**. What can I make opens it on Meal for Mains, Sides and All, and on Snack or Dessert
for those filters. You get up to three ideas, from cookable now to worth a shop, ordered by how
many items Sous finds you'd need to buy, fewest first, with **Ready**, **Almost** or **Needs
shopping** and what's missing. New dishes are clearly different from recipes you already have.

A meal is a new main with one or two sides. Each side is one of your recipes (marked **Yours**) or
a new one (marked **New**). A dish can come with a rub, marinade, glaze, dressing or sauce: one of
yours or a new one. A new marinated main says how long it marinates. Open a meal to see every dish
in full, then:

- **Cook now** opens Compose a meal with the meal's dishes, to say when you want to eat and start
  cooking.
- **Add to plan** opens the day and slot picker with the meal's dishes.
- **Save recipes only** just saves them.
- **Add missing to grocery** puts what the meal is missing on your grocery list and saves nothing.

The first three save the new dishes straight into your recipes, without a recipe form for each.
A new rub, marinade, glaze, dressing or sauce is saved as a trial, and the dish comes with it. Your
own sides are used as they are. Sous lists what it saved, each with **Edit**. An ingredient line
that matches nothing in your catalog is left out of the saved recipe, and the list says which;
Edit to add it. A snack or dessert idea opens with **Save**, as a new recipe to check and save;
**Discard** drops the ideas. Recipe ideas need a cloud AI.

**Cooking plan.** In cook mode for a meal of several dishes, **Plan it with AI** in the Start
times strip asks for a short timed plan so everything is ready together. It sends each dish's
name, whether it's the main or a side, its ingredients and steps, its rub, glaze or sauce's steps,
its prep and cook time (or the minutes you set for this meal), and how many minutes until you
eat. AI answers with about 5 to 12 lines, each so many minutes before you eat and about one dish
or none. Lines about a dish Sous didn't send or after the eat time are left out. One tap is one
request: AI isn't asked again by itself, not even when you change the eat time. This needs a
cloud AI: the button is hidden with only Gemini Nano, or when AI can't run (off, offline or out
of its limit). See [cooking.md](cooking.md#cook-mode).

**Recipe from photos.** **New recipe > From photos** reads a recipe from photos of a book or
card, one per page. The draft opens next to your photos, with anything AI wasn't sure of
highlighted. This needs a cloud AI. See [recipes.md](recipes.md#adding-a-recipe).

## Ask Sous

**Ask Sous** (the button on Today) is a chat about what to cook with what you have. Start with
one of the suggestions (**What can I make tonight?**, **Use up what's expiring**, **Something
quick**, **A rub or marinade idea**) or ask your own question.

Answers can come with cards:

- **Your …**: one of your own recipes, with whether you can make it now. Tap it to open it.
- A **new recipe** (marked New main, side, snack or dessert: ask for "a high-protein snack from
  what I have" or "something sweet tonight"), **rub** or **marinade**, or a side's **seasoning**, **glaze** or **dressing**
  ("What should I put on roasted carrots?"): **Show recipe** to read it, **Save** to open it as a
  new recipe of that type, with what it suits, to check and save.
- **Compose a … meal**: opens Compose a meal for that cuisine.

Sous checks every card against your recipes and the catalog before showing it. It sends AI only a
short summary of your kitchen: item names and amounts, your recipes' names, types and cuisines
(snacks and desserts included, with whether each is ready).
The chat lives only on screen: **New chat** starts over, and Sous forgets the chat when you
close it. Ask Sous needs a cloud AI.

## When AI isn't available

When AI can't help, Sous says why: "AI is off in Settings", "You're offline", "AI needs a download in
Settings", "Set up Gemini in Settings > AI", "Sign in to use AI", or "AI limit reached, try
again later". **Settings > AI** shows each provider's status (see
[AI-SETUP.md](../AI-SETUP.md#when-somethings-wrong)).

For contributors, how the AI layer is built is in [ARCHITECTURE.md](../ARCHITECTURE.md#ai).
