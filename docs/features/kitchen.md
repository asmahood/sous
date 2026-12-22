# Kitchen

![The Kitchen tab](../images/kitchen.png)

The **Kitchen** tab is what you have: your pantry, fridge and freezer. Sous uses it to suggest
what to cook, to work out what a planned meal is short of, and to build the grocery list.

## Finding things

- The tabs at the top are **Pantry**, **Fridge**, **Freezer** and **All**.
- **Search** finds an item by name. **Sort** orders items by **Category** or **Use-by date**.
- Cooked food sits under **Leftovers**, with the servings left of a snack or dessert you made
  (protein balls, a pan of brownies), counted in servings. Rubs, marinades, glazes and dressings
  you made ahead sit under **Made ahead**.
- Each item shows its use-by: "Use by today", "Use by tomorrow", "Use by Friday · 4 days",
  "Expired yesterday" and so on. An icon marks items to use soon and expired ones.
- "Low" marks an item you keep stocked that's below its minimum.
- If you've bought the same thing more than once, **Show batches** lists each batch with its own
  use-by.
- "2 eggs reserved for Fri dinner" means a planned meal needs that much. Reserved stock is still
  yours to use; the meal is then short and goes on the grocery list.

## Adding things

- **Add item** (the button at the bottom): search for the ingredient, or add a new one. Then set
  the **Amount** (or **Level**), the **Location**, whether it's **Already opened**, and the
  **Use-by**. The use-by always shows, starting at Sous's estimate from the ingredient's shelf life
  where you put it (the after-opening one if it's already opened). Pick another date if it's been
  around a while: it's saved as **Set by you**, and **Reset** goes back to the estimate. Where Sous
  can't estimate one (not usually kept there) you have to pick a date; things that don't expire say
  so, with **Set a date** if you want one anyway.
- **Bulk add** (top bar): tick everything you have, by category or by search, then **Review** and
  **Save all**. Tap a row to change its amount, location or use-by (the same way as Add item). **Starter staples** ticks the usual salt, pepper, oils, flour, sugar, rice and
  spices in one go. Bulk add is also offered on first launch ("Set up my kitchen").
- Groceries you buy are added when you put them away (see [grocery.md](grocery.md)), and
  leftovers when you mark a meal cooked (see [cooking.md](cooking.md)).

## Exact amounts, levels or always on hand

Each ingredient is tracked one of two ways (set in the ingredient catalog, under **Tracking**),
unless it's always on hand:

- **Exact amount**: "500 g", "6". Cooking takes off what the recipe uses.
- **Level (Full/Low/Out)**: for staples like salt or oil, where amounts don't matter. Cooking
  doesn't change them; you tap **Low** or **Out** when it runs down, and Low or Out puts it on the
  grocery list.

Turn on **Keep stocked** for an ingredient and set a **Minimum** to have it added to the grocery
list whenever you have less than that.

**Always on hand** (a switch above Tracking) is for things you never run out of, like water, which
comes switched on. Sous doesn't track it: recipes always count it as available, and it's never
missing, reserved by the plan, put on the grocery list or used up when you cook. There's nothing
to add of it (Add item says so, and Bulk add leaves it out), and a grocery item of it is cleared
when you put groceries away without going in the kitchen. Kitchen items you had of it stay listed,
marked "Always on hand, not counted", so you can remove them (**Thrown out** removes one, even
at Out); they don't count anywhere and never show in Use soon. Switch it off to track the ingredient again: its kitchen items count again, and
Sous asks for a new amount or level only for ones that don't fit how it's tracked.

## Changing an item

Tap an item to see its details, where it's reserved, and its history. From there:

- **Used some** or **Used all** (or **Eat a portion** for leftovers and snack or dessert
  servings, one at a time; **Eat 1** on Today's Leftovers card does the same).
- **Thrown out**: all or some, with a reason (**Expired**, **Spoiled**, **Other**). It counts in
  [Stats](stats.md).
- **Move** to another location. Moving to or from the freezer re-estimates the use-by. Sous warns
  you that freezing won't make an expired item safe, and that thawed food shouldn't be refrozen.
- **Open one** or **Mark opened**: opened items keep for less time, so the use-by changes.
- **Edit use-by**, **Add to grocery list** and **Recipes using this**.

## Use soon

**Use soon** opens from the card on Today or the banner on Kitchen. It lists:

- **Next few days**: items whose use-by is within your **Use-soon window** (2 days unless you change
  it in Settings). For each: **Recipes** that use it, **Freeze**, **Thrown out** or **Used**.
- **Past use-by**: "Used it, threw it out, or still good?" Tap **Still good** to pick a new
  use-by, or **Thrown out** or **Used**.

## Undo

Most changes show a message with **Undo** at the bottom of the screen, for example "Used 200 g of
rice" or "Moved chicken thighs to the freezer". Undo puts every item back exactly as it was.

Undo only works while nothing has changed the item since. If something has, Sous says "Can't undo:
the item has changed since" and leaves it alone. Adding items doesn't offer Undo: delete or
adjust the item instead.
