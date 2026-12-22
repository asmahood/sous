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
| **Gemini Nano** | On your phone. Private and free; needs a supported phone and a download. | Substitutes; rubs, marinades, seasonings, glazes and dressings |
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
| Recipe ideas, substitutes, rubs, marinades, seasonings, glazes and dressings, Ask Sous | Gemini 3.5 Flash Lite → Gemini 3.1 Flash Lite → Gemini 3.8 Flash |
| Recipe from photos | Gemini 3.8 Flash → Gemini 3.5 Flash Lite → Gemini 3.1 Flash Lite |

Settings > AI shows which model answered last ("Last answered by Gemini 3.5 Flash Lite"). For
ChatGPT you choose the **Model**, or **Automatic**. Details and limits are in
[AI-SETUP.md](../AI-SETUP.md#8-free-tier-limits-and-which-model-answers).

## What AI can do

**Substitutes.** On a recipe or a suggestion with a missing ingredient, tap **Ask for a
substitute**. AI suggests up to three things you have that could stand in. **Use it this time**
uses one just for this cook; **Save** adds it to that ingredient's substitutions for good.

**Rubs, marinades, seasonings, glazes and dressings.** **Suggest a rub** or **Suggest a
marinade** on a main's rub or marinade slot, and **Suggest a seasoning**, **Suggest a glaze** or
**Suggest a dressing** on a side's slot, ask for ideas for its **Protein** and **Cuisine** from
what you have. They're in the picker too, and on the Recipes tab filtered to rubs, marinades,
glazes or dressings. Each idea shows whether you have everything. **Save** opens it as a new
recipe for you to check: a seasoning saves as a Spice rub (a side's seasoning uses your rubs),
a glaze as a Glaze and a dressing as a Dressing, with what it suits.

**Recipe ideas.** **Suggest something new** (on Today, and on the Recipes tab when you filter by
ingredient) asks for new recipes from your kitchen. Choose the **Type** (Main, Side, Snack or
Dessert), **Max time**, **Portions**, and anything it **Must use**. Snacks and desserts come in
snack-sized servings, and smoothies and shakes count as snacks; What can I make filtered to Snacks
or Desserts opens it with that type. **Add** opens a recipe as a new recipe to check and
save; **Discard** drops it. Recipe ideas need a cloud AI.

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
