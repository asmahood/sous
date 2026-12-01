# seed

Sources for the bundled ingredient catalog. `tools/build_seed.py` turns them into `app/src/main/assets/seed/sous-seed.db`; see [`tools/README.md`](../tools/README.md) for how to build and test.

Everything joins on `seed_key`: a stable id per ingredient made of lowercase words joined by `-` (`green-onion`). Never change or reuse a published key; the app uses it to tell which rows came from the seed. Rename an ingredient by editing `name` and leave the key alone.

The hand-written files are UTF-8 CSVs with a header row. Row order doesn't matter. Durations are written as text: `5 days`, `3-5 days` (the build uses the lower bound), `2 weeks`, `8 months`, `1 year`.

| File | Columns | Notes |
|---|---|---|
| `VERSION` | a whole number | Bump it when a change should reach existing installs. |
| `categories.csv` | `name, sort_order, default_tracking_mode, default_base_unit, default_location, default_pantry, default_fridge, default_freezer` | The fixed category set. Defaults apply to new ingredients, and to blank cells in `ingredients.csv`. |
| `ingredients.csv` | `seed_key, name, category, tracking_mode, base_unit, each_unit_name, usual_location, never_expires, protein, foodkeeper_id` | One row per ingredient. Blank `tracking_mode` / `base_unit` / `usual_location` use the category default. `each_unit_name` is required for base unit `EACH` (e.g. `bulb`) and only allowed for it. `never_expires` is `yes` or blank. `foodkeeper_id` is the FoodKeeper product ID. |
| `health-canada.csv` | `seed_key, health_canada_item, fridge, freezer` | Hand-transcribed from Health Canada's safe food storage chart (see [Sources](#sources)); `health_canada_item` is Health Canada's own wording. These values override FoodKeeper. A blank cell keeps FoodKeeper's value, and `none` means Health Canada says not to store it there ("Don't freeze", "Doesn't freeze well", "Don't refrigerate"). |
| `shelf-life-estimates.csv` | `seed_key, location, duration, reason` | Our own estimates for a location where neither source gives a number (FoodKeeper says "use the package date" or "until ripe"). An estimate may only fill an empty cell, never replace or contradict a source value, and `reason` must say why, plainly marking our own reasoning apart from any source figure it builds on. An ingredient with any estimate gets `shelf_life_source = SOUS_ESTIMATE`. |
| `aliases.csv` | `seed_key, alias` | Other names to search by: regional names (`scallion`), the singular or plural of the name (`tomatoes` for Tomato), and common recipe wordings. Stored lowercase. An alias must be unique and can't be another ingredient's name. |
| `units.csv` | `seed_key, unit, factor` | Ingredient-specific units. `factor` is base units per 1 unit: `chicken-breast,breast,250` (g), `garlic,clove,1/10` (bulbs), `all-purpose-flour,ml,0.53` (g). It must be > 0. |
| `cnf-links.csv` | `seed_key, cnf_food_code, serving_grams, note` | Every ingredient needs a row. Give a CNF food code (`FoodCode`, not `FoodID`), or leave the code blank and say why in `note` to mark it intentionally unlinked. `serving_grams` is an optional typical serving. |
| `cuisines.csv` | `name` | Seeded cuisines. |
| `external/foodkeeper.json` | USDA FSIS FoodKeeper JSON export | Downloaded data (public domain / CC0); untrusted. See [Sources](#sources). |
| `external/cnf/*.csv` | Canadian Nutrient File 2015 CSVs (`FOOD NAME`, `NUTRIENT NAME`, `NUTRIENT AMOUNT`), cp1252 | Downloaded data (Open Government Licence – Canada); untrusted. All 5,690 foods, trimmed to the nutrients the build uses with `tools/trim_cnf.py`. |

## Catalog conventions

- **Scope.** About 450 common home-cooking ingredients as bought in Canadian grocery stores, including Canadian staples (peameal bacon, cheese curds, yellow split peas, maple syrup, Montreal steak spice, pierogies). Prepared foods, drinks and snacks are left out unless recipes commonly call for them.
- **FoodKeeper mapping.** Each ingredient links the closest FoodKeeper product. Several share a generic product (all dried pasta use "Pasta, dry, without eggs"; most ground spices use "Spice/spices, ground"). Run `python3 tools/build_seed.py --links` to proofread.
- **Health Canada.** A row is added only where the chart clearly names the food (beef, pork, lamb and veal cuts; ground meat; whole and cut chicken and turkey; lean and fatty fish; shellfish; bacon, sausages, hot dogs, cooked ham, lunch meat; eggs; milk, cottage cheese, yogurt, cheese by type, butter; and the listed vegetables). "Best before date" cells are left blank, so FoodKeeper (or an estimate) fills them. The chart's "12-24 hours" for live clams, mussels and lobster is under a day, so that fridge cell is left blank and FoodKeeper's 1 day stays. Sliced ham and turkey use "Deli packaged lunch meat" (3-4 days), not the un-opened lunch-meat time. The chart's spinach fridge time (2-4 weeks) is left blank, keeping FoodKeeper's 3 days; it is far longer than any other leafy green, including the chart's own leaf lettuce (3-7 days). Its freezer time still applies.
- **Tracking mode.** Spices & Seasonings and Oils & Condiments default to Level; so do flours, sugars, leaveners, cornstarch, cocoa, shortening, vanilla, molasses and corn syrup. Bouillon cubes are counted (Exact).
- **Never expires.** Only where FoodKeeper says "Indefinitely": salts, white, brown and icing sugar, cocoa powder and apple cider vinegar.
- **Protein.** The main-protein category used for variety rotation (not nutrition). Set for meat, poultry, fish, shellfish, eggs, tofu and tempeh, legumes, and vegetables that can carry a dish (potatoes, squash, cauliflower, broccoli, mushrooms, eggplant, peas, corn, beans).
- **Units.** Countable produce and products carry a `g` factor from a typical medium item (USDA sizes). Dry goods and spices carry an `ml` density (grams per millilitre) so cup and spoon amounts convert. Canned goods use Canadian can and carton sizes (796 ml tomatoes, 540 ml beans, 400 ml coconut milk, 900 ml broth).
- **CNF links.** Each ingredient links the closest raw, as-purchased CNF food. Where the match is approximate (basmati linked to long-grain white rice), `note` says so. Ingredients with no reasonable match (spice blends, paneer, oat beverage) are unlinked, with the reason in `note`.

## Sources

- **USDA FSIS FoodKeeper** data export, version 128 (`FMA-Data-v128.xlsx`, 661 products), a U.S. government work in the public domain (CC0). FSIS blocks automated downloads of `https://www.fsis.usda.gov/shared/data/EN/foodkeeper.json`. The committed file is the Internet Archive's capture of that URL from 2 July 2025 (`https://web.archive.org/web/20250702182320id_/https://www.fsis.usda.gov/shared/data/EN/foodkeeper.json`), decompressed and otherwise unchanged.
- **Health Canada, "Safe food storage"**, `https://www.canada.ca/en/health-canada/services/general-food-safety-tips/safe-food-storage.html`, "Fridge and freezer storage" table; page dated 2024-04-11, transcribed 2026-11-30. Contains information licensed under the Open Government Licence – Canada.
- **Health Canada, Canadian Nutrient File 2015** (`cnf-fcen-csv.zip`), `https://www.canada.ca/content/dam/hc-sc/migration/hc-sc/fn-an/alt_formats/zip/nutrition/fiche-nutri-data/cnf-fcen-csv.zip`, downloaded 2026-11-30. Contains information licensed under the Open Government Licence – Canada.
