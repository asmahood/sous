# seed

Sources for the bundled ingredient catalog. `tools/build_seed.py` turns them into `app/src/main/assets/seed/sous-seed.db`; see [`tools/README.md`](../tools/README.md) for how to build and test.

Everything joins on `seed_key`: a stable id per ingredient made of lowercase words joined by `-` (`green-onion`). Never change or reuse a published key; the app uses it to tell which rows came from the seed. Rename an ingredient by editing `name` and leave the key alone.

The hand-written files are UTF-8 CSVs with a header row. Row order doesn't matter. Durations are written as text: `5 days`, `3-5 days` (the build uses the lower bound), `2 weeks`, `8 months`, `1 year`.

| File | Columns | Notes |
|---|---|---|
| `VERSION` | a whole number | Bump it when a change should reach existing installs. |
| `categories.csv` | `name, sort_order, default_tracking_mode, default_base_unit, default_location, default_pantry, default_fridge, default_freezer` | The fixed category set. Defaults apply to new ingredients, and to blank cells in `ingredients.csv`. |
| `ingredients.csv` | `seed_key, name, category, tracking_mode, base_unit, each_unit_name, usual_location, never_expires, protein, foodkeeper_id` | One row per ingredient. Blank `tracking_mode` / `base_unit` / `usual_location` use the category default. `each_unit_name` is required for base unit `EACH` (e.g. `bulb`) and only allowed for it. `never_expires` is `yes` or blank. `foodkeeper_id` is the FoodKeeper product ID. |
| `health-canada.csv` | `seed_key, health_canada_item, fridge, freezer` | Hand-transcribed from Health Canada's safe food storage chart; `health_canada_item` is Health Canada's own wording. These values override FoodKeeper. A blank cell keeps FoodKeeper's value, and `none` means Health Canada says not to store it there. |
| `aliases.csv` | `seed_key, alias` | Other names to search by, singular (`scallion`). Stored lowercase. An alias must be unique and can't be another ingredient's name. |
| `units.csv` | `seed_key, unit, factor` | Ingredient-specific units. `factor` is base units per 1 unit: `chicken-breast,breast,250` (g), `garlic,clove,1/10` (bulbs), `all-purpose-flour,ml,0.53` (g). It must be > 0. |
| `cnf-links.csv` | `seed_key, cnf_food_code, serving_grams, note` | Every ingredient needs a row. Give a CNF food code (`FoodCode`, not `FoodID`), or leave the code blank and say why in `note` to mark it intentionally unlinked. `serving_grams` is an optional typical serving. |
| `cuisines.csv` | `name` | Seeded cuisines. |
| `external/foodkeeper.json` | USDA FSIS FoodKeeper JSON export | Downloaded data (CC0); untrusted. |
| `external/cnf/*.csv` | Canadian Nutrient File 2015 CSVs (`FOOD NAME`, `NUTRIENT NAME`, `NUTRIENT AMOUNT`), cp1252 | Downloaded data (Open Government Licence – Canada); untrusted. Trim with `tools/trim_cnf.py`. |

## Current data is a sample

This is a small sample of 15 ingredients that exercises every rule. The real catalog of a few hundred ingredients replaces it.

- The CNF files hold real CNF 2015 rows, trimmed to 17 foods.
- `external/foodkeeper.json` uses the real FoodKeeper JSON layout, but its product IDs and values are **illustrative**. Replace it with the real export and remap `foodkeeper_id`.
- The `health-canada.csv` values are approximate and need checking against the current Health Canada chart.
