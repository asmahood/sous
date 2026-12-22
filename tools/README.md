# tools

Python tooling for the bundled ingredient catalog. Needs Python 3.10+; the build uses only the standard library, and the tests also need pytest.

## Build the seed database

```sh
python3 tools/build_seed.py          # rewrite app/src/main/assets/seed/sous-seed.db
python3 tools/build_seed.py --check  # exit 1 if the committed file is out of date
python3 tools/build_seed.py --links  # list each ingredient's FoodKeeper product and CNF food, to proofread ids
```

Rebuild and commit `sous-seed.db` whenever anything under `seed/` changes, and bump `seed/VERSION` when the change should reach existing installs. The build is deterministic: the same sources give a byte-identical file with the same SQLite version, whatever order rows appear in. Different SQLite versions (e.g. a CI runner's Python versus yours) can lay identical content out differently on disk. `--check` therefore treats the file as up to date when its bytes match *or* its schema and every row match, so CI runs `--check` rather than a raw byte diff. Errors name the file and line, e.g. `seed error: aliases.csv:7: alias 'scallion' is already used by 'green-onion'`.

## Run the tests

```sh
python3 -m venv .venv && .venv/bin/pip install -r tools/requirements-dev.txt
.venv/bin/pytest tools/
```

The tests build the seed from `seed/` and check the result: required fields, shelf-life rules, Health Canada overrides, alias and seed_key uniqueness, unit factors and plausible densities, CNF links and nutrients, label values, a way to grams for every ingredient with nutrition, substitutions and their units, search, reproducibility, and that the committed database is up to date. `test_room_schema.py` compares `seed_schema.sql` with Room's exported schema under `app/schemas/` and fails on any drift in the catalog tables.

## How the database is built

Source formats are described in [`seed/README.md`](../seed/README.md). The tables are defined in [`seed_schema.sql`](seed_schema.sql).

- **Shelf life.** FoodKeeper gives pantry, fridge, freezer and after-opening times. A Health Canada row overrides fridge and freezer: a blank cell keeps FoodKeeper's value, and `none` clears it. Then `shelf-life-estimates.csv` fills locations both sources leave empty; filling a cell a source already set (or Health Canada cleared) is an error. `shelf_life_source` is `SOUS_ESTIMATE` if any estimate applies, else `HEALTH_CANADA` if a Health Canada row applies, otherwise `FOODKEEPER`.
- **Durations.** Values must be between 1 day and 100 years. Ranges use the lower bound ("3-5 days" → 3). A month is 30 days and a year is 365. FoodKeeper periods shorter than a day ("2 hours") count as "not stored there". FoodKeeper's date-of-purchase (`DOP_`) periods are used only when the plain period is missing. NULL days means the ingredient isn't normally stored in that location.
- **Never expires.** All shelf lives are left NULL, and estimates aren't allowed. The ingredient still needs a `foodkeeper_id` (FoodKeeper covers salt, sugar, honey and so on).
- **Nutrition.** `ingredient_nutrition` holds the 12 Nutrition Facts nutrients per 100 g from the linked CNF food. `sat_trans_fat_g` is saturated + trans: NULL if saturated fat isn't reported, and unreported trans fat counts as 0. NULL means CNF doesn't report that nutrient. Intentionally unlinked ingredients get no row, unless `seed/label-nutrition.csv` gives label values for them: then the row has `cnf_food_code` NULL, `cnf_food_name` the label's short name, `serving_grams` from the file and `source = SEED_LABEL`. A label-valued ingredient needs a way to grams too. `cnf_food` holds the whole CNF list; the app reads it from the bundled seed file (it isn't copied into the app's database) to link a custom ingredient to a CNF food.
- **Typical serving.** Each CNF food gets one default serving from its household measures (`MEASURE NAME.csv`, `CONVERSION FACTOR.csv`; grams = `ConversionFactorValue` × 100, rounded to 0.1 g). Measures CNF lists without a name are skipped. In order: its reference amount, a bare-gram measure such as `30g` (if there are several, the highest `MeasureID`, which is the newer one); else the bare-millilitre measure other than `100ml` with the lowest `MeasureID` (`15ml` for oils, `250ml` for milk); else the measure with the lowest `MeasureID`. `cnf_food.serving_grams` and `serving_label` (the measure's description) hold it, and are NULL for the few foods with no named measure. `ingredient_nutrition.serving_grams` is `cnf-links.csv`'s `serving_grams` if given, otherwise the linked food's default, so every linked seeded ingredient has one.
- **Ids.** Ingredient ids follow `seed_key` order, so adding an ingredient renumbers the ones after it. They are local to the seed file. The app must match seeded rows by `seed_key`, never by id, and must rebuild its own search rows instead of copying `ingredient_fts`.
- **Substitutions.** `substitution` has one row per row of `substitutions.csv` (`source = SEED`, `hidden = 0`) and `substitution_part` one per part, both pointing at seed-local ingredient ids. Substitution ids follow `seed_key` order. Units are stored normalised (lowercase); the build fails if an amount can't be converted to its ingredient's base unit, using the same rules as the app's unit converter. The app merges them by `seed_key`: it updates unedited ones and never touches ones the user edited (`source = USER`) or hid.
- **Search.** `ingredient_fts` (FTS4, unicode61) has one row per ingredient with `rowid` = ingredient id, the name, and its aliases joined with ", ".

### Enum values

Enum columns store these Kotlin enum constant names:

| Column | Values |
|---|---|
| `tracking_mode`, `default_tracking_mode` | `EXACT`, `LEVEL` |
| `base_unit`, `default_base_unit` | `GRAM`, `MILLILITRE`, `EACH` |
| `usual_location`, `default_location`, `opened_location` | `PANTRY`, `FRIDGE`, `FREEZER` |
| `shelf_life_source` | `HEALTH_CANADA`, `FOODKEEPER`, `SOUS_ESTIMATE` (our own estimate, see `seed/shelf-life-estimates.csv`; the app adds `CUSTOM` for user edits) |
| `protein` | `CHICKEN`, `TURKEY`, `BEEF`, `PORK`, `LAMB`, `FISH`, `SEAFOOD`, `TOFU`, `LEGUMES`, `EGGS`, `VEGETABLES` |
| `ingredient_nutrition.source` | `SEED` (from CNF), `SEED_LABEL` (from a cited label, `label-nutrition.csv`); the app adds `USER` |
| `substitution.source` | `SEED` (the app adds `USER` and `AI`) |

## Updating the downloaded sources

Downloads go in `seed/external/` and are treated as untrusted data: they are only parsed and validated, never executed. Unpack downloads in a fresh empty directory, and run the scripts with `python3 -I` so nothing from that directory gets imported.

- **Canadian Nutrient File:** download `cnf-fcen-csv.zip` from Health Canada, unzip it into an empty directory, then run `python3 -I tools/trim_cnf.py <that dir> seed/external/cnf`. This keeps `FOOD NAME`, `NUTRIENT NAME` and `NUTRIENT AMOUNT` with only the 13 nutrient IDs the build uses, plus `CONVERSION FACTOR` and `MEASURE NAME` for the kept foods' measures (about 3.5 MB instead of 30 MB), in the original CSV format. Pass `--food-codes 2394,841,...` to keep only some foods.
- **FoodKeeper:** save the FSIS FoodKeeper JSON export as `seed/external/foodkeeper.json`. Only products referenced from `ingredients.csv` are read. FSIS refuses automated downloads of `https://www.fsis.usda.gov/shared/data/EN/foodkeeper.json`, so the committed copy comes from the Internet Archive (`https://web.archive.org/web/<timestamp>id_/<that URL>`; the `id_` suffix returns the original bytes). The archive may serve it gzip-compressed: decompress it before saving. Record the capture date in `seed/README.md`. The export writes IDs as floats (`1.0`); the build accepts whole-number floats.
