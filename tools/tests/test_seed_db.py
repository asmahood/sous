"""Checks on the database built from the committed seed sources."""

import csv
import json
import re
import shutil
import sqlite3
from pathlib import Path

import pytest

import build_seed as bs
from build_seed import SeedError

SEED_DIR = bs.DEFAULT_SEED_DIR


@pytest.fixture(scope="session")
def built_bytes():
    return bs.build_bytes(SEED_DIR)


@pytest.fixture(scope="session")
def db(built_bytes, tmp_path_factory):
    path = tmp_path_factory.mktemp("seed") / "sous-seed.db"
    path.write_bytes(built_bytes)
    # A scratch copy, opened read-write: older SQLite versions need write
    # access to run integrity_check on an FTS4 table.
    con = sqlite3.connect(path)
    con.row_factory = sqlite3.Row
    yield con
    con.close()


@pytest.fixture(scope="session")
def ingredients(db):
    return db.execute("SELECT * FROM ingredient ORDER BY id").fetchall()


def read_source(name):
    with (SEED_DIR / name).open(encoding="utf-8-sig", newline="") as f:
        return list(csv.DictReader(f))


# -- reproducibility -----------------------------------------------------------

def test_committed_database_is_up_to_date(built_bytes):
    committed = bs.DEFAULT_OUT
    assert committed.is_file(), "run python3 tools/build_seed.py"
    assert bs.is_up_to_date(committed, built_bytes), (
        "app/src/main/assets/seed/sous-seed.db is stale: run python3 tools/build_seed.py and commit it"
    )


def test_contents_comparison_spots_changes(built_bytes, tmp_path):
    path = tmp_path / "changed.db"
    path.write_bytes(built_bytes)
    con = sqlite3.connect(path)
    con.execute("UPDATE ingredient SET fridge_days = fridge_days + 1 WHERE seed_key = 'milk'")
    con.commit()
    con.close()
    assert bs.database_contents(path.read_bytes()) != bs.database_contents(built_bytes)
    assert not bs.is_up_to_date(path, built_bytes)


def test_rebuild_is_byte_identical(built_bytes):
    assert bs.build_bytes(SEED_DIR) == built_bytes


def test_source_row_order_does_not_matter(built_bytes, tmp_path):
    shuffled = tmp_path / "seed"
    shutil.copytree(SEED_DIR, shuffled)
    for path in shuffled.glob("*.csv"):
        header, *rows = path.read_text(encoding="utf-8").splitlines()
        path.write_text("\n".join([header, *reversed(rows)]) + "\n", encoding="utf-8")
    fk = shuffled / "external" / "foodkeeper.json"
    doc = json.loads(fk.read_text(encoding="utf-8"))
    for sheet in doc["sheets"]:
        sheet["data"].reverse()
    fk.write_text(json.dumps(doc), encoding="utf-8")
    assert bs.build_bytes(shuffled) == built_bytes


def test_database_settings(db):
    assert db.execute("PRAGMA journal_mode").fetchone()[0] == "delete"
    assert db.execute("PRAGMA encoding").fetchone()[0] == "UTF-8"
    assert db.execute("PRAGMA integrity_check").fetchone()[0] == "ok"
    assert db.execute("PRAGMA foreign_key_check").fetchall() == []


def test_seed_version(db):
    rows = db.execute("SELECT version FROM seed_version").fetchall()
    assert [r[0] for r in rows] == [int((SEED_DIR / "VERSION").read_text())]


# -- ingredients ---------------------------------------------------------------

def test_catalog_size(ingredients):
    assert len(ingredients) >= 300


def test_every_ingredient_has_required_fields(db, ingredients):
    category_ids = {r[0] for r in db.execute("SELECT id FROM category")}
    for row in ingredients:
        assert row["category_id"] in category_ids, row["seed_key"]
        assert row["tracking_mode"] in bs.TRACKING_MODES, row["seed_key"]
        assert row["base_unit"] in bs.BASE_UNITS, row["seed_key"]
        assert row["usual_location"] in bs.LOCATIONS, row["seed_key"]
        assert row["shelf_life_source"] in (
            bs.SOURCE_HEALTH_CANADA, bs.SOURCE_FOODKEEPER, bs.SOURCE_ESTIMATE), row["seed_key"]
        assert row["protein"] in (None, *bs.PROTEINS), row["seed_key"]
        assert row["user_modified"] == 0
        assert row["keep_stocked_min"] is None
        assert (row["each_unit_name"] is not None) == (row["base_unit"] == "EACH"), row["seed_key"]


def test_shelf_lives_positive_or_empty(ingredients):
    for row in ingredients:
        for column in ("pantry_days", "fridge_days", "freezer_days", "opened_days"):
            assert row[column] is None or row[column] > 0, (row["seed_key"], column)
        assert (row["opened_days"] is None) == (row["opened_location"] is None), row["seed_key"]
        assert row["opened_location"] in (None, *bs.LOCATIONS)


def test_usual_location_has_a_shelf_life(ingredients):
    for row in ingredients:
        days = {"PANTRY": row["pantry_days"], "FRIDGE": row["fridge_days"], "FREEZER": row["freezer_days"]}
        if row["never_expires"]:
            assert set(days.values()) == {None}, row["seed_key"]
        else:
            assert days[row["usual_location"]] is not None, row["seed_key"]


def estimated_keys():
    return {r["seed_key"] for r in read_source("shelf-life-estimates.csv")}


def test_health_canada_override_applied_with_lower_bound(db):
    hc = read_source("health-canada.csv")
    assert hc, "seed should exercise Health Canada overrides"
    estimated = estimated_keys()
    for source in hc:
        row = db.execute("SELECT * FROM ingredient WHERE seed_key = ?", (source["seed_key"],)).fetchone()
        expected = "SOUS_ESTIMATE" if source["seed_key"] in estimated else "HEALTH_CANADA"
        assert row["shelf_life_source"] == expected, source["seed_key"]
        for column, cell in (("fridge_days", source["fridge"]), ("freezer_days", source["freezer"])):
            if cell.lower() == "none":
                assert row[column] is None, (source["seed_key"], column)
            elif cell:
                low = int(re.match(r"\d+", cell).group())
                assert row[column] == low * bs.UNIT_DAYS[re.search(r"(day|week|month|year)", cell).group(1)]


def test_ingredients_without_health_canada_use_foodkeeper(db):
    hc_keys = {r["seed_key"] for r in read_source("health-canada.csv")}
    estimated = estimated_keys()
    for row in db.execute("SELECT seed_key, shelf_life_source FROM ingredient"):
        if row["seed_key"] in estimated:
            expected = "SOUS_ESTIMATE"
        else:
            expected = "HEALTH_CANADA" if row["seed_key"] in hc_keys else "FOODKEEPER"
        assert row["shelf_life_source"] == expected, row["seed_key"]


def test_estimates_fill_their_location(db):
    estimates = read_source("shelf-life-estimates.csv")
    assert estimates, "seed should exercise shelf-life estimates"
    for source in estimates:
        row = db.execute("SELECT * FROM ingredient WHERE seed_key = ?", (source["seed_key"],)).fetchone()
        column = {"PANTRY": "pantry_days", "FRIDGE": "fridge_days", "FREEZER": "freezer_days"}[source["location"]]
        assert row[column] == bs.parse_duration(source["duration"], "test"), source["seed_key"]
        assert source["reason"], source["seed_key"]


@pytest.mark.parametrize("key, fridge, freezer", [
    ("chicken-breast", 2, 180),  # Chicken/Turkey - pieces: 2-3 days, 6 months
    ("ground-beef", 1, 60),  # Ground meat: 1-2 days, 2-3 months
    ("salmon", 3, 60),  # Fatty fish: 3-4 days, 2 months
    ("egg", 21, None),  # Fresh in shell: 3-4 weeks, don't freeze
    ("tomato", None, 60),  # Tomatoes: don't refrigerate, 2 months
])
def test_health_canada_golden_values(db, key, fridge, freezer):
    row = db.execute("SELECT fridge_days, freezer_days FROM ingredient WHERE seed_key = ?", (key,)).fetchone()
    assert (row["fridge_days"], row["freezer_days"]) == (fridge, freezer)


def test_never_expires(db):
    keys = {r[0] for r in db.execute("SELECT seed_key FROM ingredient WHERE never_expires = 1")}
    assert {"salt", "granulated-sugar"} <= keys


def test_seed_keys_unique_and_well_formed(ingredients):
    keys = [r["seed_key"] for r in ingredients]
    assert len(keys) == len(set(keys))
    for key in keys:
        assert bs.SEED_KEY_RE.match(key), key


def test_seed_keys_match_sources_and_ids_follow_key_order(ingredients):
    source_keys = sorted(r["seed_key"] for r in read_source("ingredients.csv"))
    assert [r["seed_key"] for r in ingredients] == source_keys
    assert [r["id"] for r in ingredients] == list(range(1, len(source_keys) + 1))


def test_category_tracking_defaults(db):
    level = {r[0] for r in db.execute(
        "SELECT name FROM category WHERE default_tracking_mode = 'LEVEL'")}
    assert level == {"Spices & Seasonings", "Oils & Condiments"}
    assert db.execute("SELECT COUNT(*) FROM category").fetchone()[0] == 10


def test_only_water_is_always_on_hand(db):
    rows = db.execute(
        "SELECT seed_key, base_unit, never_expires, keep_stocked_min FROM ingredient "
        "WHERE tracking_mode = 'ALWAYS_ON_HAND'").fetchall()
    assert [tuple(r) for r in rows] == [("water", "MILLILITRE", 1, None)]
    aliases = {r[0] for r in db.execute(
        "SELECT alias FROM ingredient_alias a JOIN ingredient i ON i.id = a.ingredient_id "
        "WHERE i.seed_key = 'water'")}
    assert {"warm water", "boiling water", "cold water"} <= aliases


# -- aliases, units, search ------------------------------------------------------

def test_aliases_unique_normalised_and_not_names(db):
    aliases = [r[0] for r in db.execute("SELECT alias FROM ingredient_alias")]
    assert len(aliases) == len(set(aliases))
    names = {r[0].lower() for r in db.execute("SELECT name FROM ingredient")}
    for alias in aliases:
        assert alias == " ".join(alias.split()).lower(), alias
        assert alias not in names, alias
    assert db.execute("SELECT COUNT(*) FROM ingredient_alias WHERE is_seeded != 1").fetchone()[0] == 0


def test_unit_factors_positive(db):
    rows = db.execute("SELECT unit, factor, is_seeded FROM ingredient_unit").fetchall()
    assert rows
    for unit, factor, seeded in rows:
        assert factor > 0, unit
        assert seeded == 1


@pytest.mark.parametrize("query, name", [
    ("scallion", "Green onion"),
    ("coriander", "Cilantro"),
    ("garlic", "Garlic"),
    ("evoo", "Olive oil"),
    ("flour", "All-purpose flour"),
    ("tomatoes", "Tomato"),
    ("chickpeas", "Canned chickpeas"),
    ("prawns", "Shrimp"),
    ("lemon juice", "Lemon"),
    ("lime juice", "Lime"),
    ("orange juice", "Orange"),
    ("protein powder", "Whey protein powder"),
    ("whey isolate", "Whey protein isolate"),
    ("pea protein", "Plant protein powder"),
    ("hemp seeds", "Hemp hearts"),
    ("powdered milk", "Skim milk powder"),
])
def test_search_finds_names_and_aliases(db, query, name):
    rows = db.execute(
        "SELECT i.name FROM ingredient_fts f JOIN ingredient i ON i.id = f.rowid WHERE ingredient_fts MATCH ?",
        (query,),
    ).fetchall()
    assert name in [r[0] for r in rows]


def test_fts_has_one_row_per_ingredient(db):
    ids = [r[0] for r in db.execute("SELECT id FROM ingredient ORDER BY id")]
    assert [r[0] for r in db.execute("SELECT rowid FROM ingredient_fts ORDER BY rowid")] == ids


# -- nutrition -------------------------------------------------------------------

def test_every_ingredient_linked_or_intentionally_unlinked(db):
    links = {r["seed_key"]: r for r in read_source("cnf-links.csv")}
    labels = {r["seed_key"]: r for r in read_source("label-nutrition.csv")}
    nutrition = {r["seed_key"]: r for r in db.execute(
        "SELECT i.seed_key, n.* FROM ingredient i LEFT JOIN ingredient_nutrition n ON n.ingredient_id = i.id")}
    assert set(links) == set(nutrition)
    for key, link in links.items():
        if link["cnf_food_code"]:
            assert nutrition[key]["cnf_food_code"] == int(link["cnf_food_code"]), key
            assert nutrition[key]["source"] == "SEED"
        elif key in labels:
            assert nutrition[key]["cnf_food_code"] is None, key
            assert nutrition[key]["cnf_food_name"] == labels[key]["label"], key
            assert nutrition[key]["source"] == "SEED_LABEL", key
        else:
            assert link["note"], key
            assert nutrition[key]["ingredient_id"] is None, key
    assert any(not link["cnf_food_code"] and key not in labels for key, link in links.items()), \
        "sample should exercise an unlinked ingredient"


def test_label_nutrition_rows_match_the_source(db):
    labels = read_source("label-nutrition.csv")
    assert labels, "sample should exercise label values"
    columns = [c for c, _, _ in bs.CNF_NUTRIENTS]
    for label in labels:
        row = db.execute(
            "SELECT n.* FROM ingredient_nutrition n JOIN ingredient i ON i.id = n.ingredient_id WHERE i.seed_key = ?",
            (label["seed_key"],)).fetchone()
        assert label["citation"], label["seed_key"]
        assert row["serving_grams"] == float(label["serving_grams"])
        for column in columns:
            expected = float(label[column]) if label[column] else None
            assert row[column] == expected, (label["seed_key"], column)


def test_label_nutrition_golden_values(db):
    row = db.execute(
        "SELECT n.* FROM ingredient_nutrition n JOIN ingredient i ON i.id = n.ingredient_id "
        "WHERE i.seed_key = 'whey-protein-isolate'").fetchone()
    assert (row["cnf_food_code"], row["cnf_food_name"], row["source"]) == (
        None, "NOW Whey Protein Isolate, unflavoured", "SEED_LABEL")
    assert (row["calories_kcal"], row["protein_g"], row["serving_grams"]) == (393, 89.29, 30)


@pytest.mark.parametrize(
    "key", ["whey-protein-powder", "whey-protein-isolate", "plant-protein-powder", "casein-protein-powder"])
def test_protein_powders_have_a_30_g_scoop(db, key):
    assert seeded_units(db)[key]["scoop"] == 30


def test_nutrients_non_negative(db):
    columns = [c for c, _, _ in bs.CNF_NUTRIENTS]
    for table in ("ingredient_nutrition", "cnf_food"):
        for row in db.execute(f"SELECT {', '.join(columns)} FROM {table}"):
            for column, value in zip(columns, row):
                assert value is None or value >= 0, (table, column)


def test_nutrition_matches_cnf_reference(db):
    columns = [c for c, _, _ in bs.CNF_NUTRIENTS]
    differs = " OR ".join(["n.cnf_food_name IS NOT c.name", *(f"n.{c} IS NOT c.{c}" for c in columns)])
    mismatched = db.execute(
        f"SELECT n.ingredient_id FROM ingredient_nutrition n JOIN cnf_food c ON c.food_code = n.cnf_food_code "
        f"WHERE {differs}"
    ).fetchall()
    assert mismatched == []
    assert db.execute("SELECT COUNT(*) FROM ingredient_nutrition WHERE serving_grams <= 0").fetchone()[0] == 0


def test_nutrition_golden_values(db):
    # All-purpose flour links CNF food code 6642, whose FoodID is 501865:
    # catches joining nutrient amounts on the wrong id.
    row = db.execute(
        "SELECT n.* FROM ingredient_nutrition n JOIN ingredient i ON i.id = n.ingredient_id "
        "WHERE i.seed_key = 'all-purpose-flour'").fetchone()
    assert row["cnf_food_code"] == 6642
    assert row["cnf_food_name"] == "Grains, wheat flour, white, all purpose, unbleached"
    assert (row["calories_kcal"], row["protein_g"], row["carbohydrate_g"], row["iron_mg"]) == (366, 12.17, 72.35, 4.99)
    assert row["serving_grams"] == 30


GRAM_UNITS = {"mg": 0.001, "g": 1.0, "kg": 1000.0, "oz": 28.349523125, "lb": 453.59237}


def seeded_units(db):
    units: dict[str, dict[str, float]] = {}
    for key, unit, factor in db.execute(
        "SELECT i.seed_key, u.unit, u.factor FROM ingredient_unit u JOIN ingredient i ON i.id = u.ingredient_id"
    ):
        units.setdefault(key, {})[unit] = factor
    return units


def test_every_linked_ingredient_has_a_gram_path(db):
    units = seeded_units(db)
    rows = db.execute(
        "SELECT i.seed_key, i.base_unit FROM ingredient_nutrition n JOIN ingredient i ON i.id = n.ingredient_id"
    ).fetchall()
    assert rows
    missing = [key for key, base in rows if base != "GRAM" and not GRAM_UNITS.keys() & units.get(key, {}).keys()]
    assert missing == []


# Citrus counted per fruit: their ml row is the juice in one fruit, not the
# whole fruit's volume, so it implies no density.
JUICE_BY_VOLUME = {"lemon", "lime", "orange"}


def test_implied_densities_are_plausible(db):
    # Grams per millilitre wherever an ingredient converts both ways; an
    # inverted factor (g per ml where ml per g is meant) lands far outside.
    units = seeded_units(db)
    densities = {}
    for key, base in db.execute("SELECT seed_key, base_unit FROM ingredient"):
        if key in JUICE_BY_VOLUME:
            continue
        own = units.get(key, {})
        if base == "GRAM" and "ml" in own:
            densities[key] = own["ml"]
        elif base == "MILLILITRE" and "g" in own:
            densities[key] = 1 / own["g"]
        elif base == "EACH" and "ml" in own and "g" in own:
            densities[key] = own["ml"] / own["g"]
    assert len(densities) > 100
    implausible = {k: round(d, 3) for k, d in densities.items() if not 0.1 <= d <= 1.5}
    assert implausible == {}


@pytest.mark.parametrize("key, amount, unit, grams", [
    ("soy-sauce", 250, "ml", 269.4),  # CNF 250ml measure
    ("canned-tomatoes", 1, "can", 807.4),  # 796 ml can at CNF's 250ml density
    ("chicken-bouillon", 1, "cube", 10.5),
    ("cooking-spray", 250, "ml", 230.4),  # canola oil's density
    ("canned-chickpeas", 1, "can", 253),  # CNF "1 can" of drained chickpeas
    ("canned-chickpeas", 250, "ml", 164),  # CNF 250ml of drained chickpeas
    ("canned-kidney-beans", 1, "can", 266),  # CNF "1 can, drained"
    ("canned-kidney-beans", 250, "ml", 166.9),
])
def test_gram_conversion_golden_values(db, key, amount, unit, grams):
    base, each = db.execute("SELECT base_unit, each_unit_name FROM ingredient WHERE seed_key = ?", (key,)).fetchone()
    own = seeded_units(db)[key]
    if unit == each:
        in_base = amount
    elif unit == {"GRAM": "g", "MILLILITRE": "ml"}.get(base):
        in_base = amount
    else:
        in_base = amount * own[unit]
    assert in_base / own["g"] == pytest.approx(grams, abs=0.1)


@pytest.mark.parametrize("key, amount, unit, fruits", [
    ("lemon", 1, "tbsp", 1 / 3),  # 1 lemon is about 3 tbsp of juice
    ("lemon", 45, "ml", 1),
    ("lime", 2, "tbsp", 1),  # about 2 tbsp of juice per lime
    ("orange", 80, "ml", 1),  # about 1/3 cup per orange
])
def test_citrus_juice_converts_by_volume(db, key, amount, unit, fruits):
    base, each = db.execute("SELECT base_unit, each_unit_name FROM ingredient WHERE seed_key = ?", (key,)).fetchone()
    assert (base, each) == ("EACH", key)
    in_ml = amount * {"ml": 1, "tsp": 5, "tbsp": 15}[unit]
    assert in_ml * seeded_units(db)[key]["ml"] == pytest.approx(fruits, abs=0.001)


def test_every_linked_ingredient_has_a_serving(db):
    missing = db.execute(
        "SELECT i.seed_key FROM ingredient_nutrition n JOIN ingredient i ON i.id = n.ingredient_id "
        "WHERE n.serving_grams IS NULL OR n.serving_grams <= 0").fetchall()
    assert [r[0] for r in missing] == []


def test_seeded_serving_is_override_else_cnf_default(db):
    links = {r["seed_key"]: r for r in read_source("cnf-links.csv")}
    rows = db.execute(
        "SELECT i.seed_key, n.serving_grams, c.serving_grams AS cnf_serving FROM ingredient_nutrition n "
        "JOIN ingredient i ON i.id = n.ingredient_id JOIN cnf_food c ON c.food_code = n.cnf_food_code").fetchall()
    assert len(rows) == sum(1 for link in links.values() if link["cnf_food_code"])
    for row in rows:
        override = links[row["seed_key"]]["serving_grams"]
        assert row["serving_grams"] == (float(override) if override else row["cnf_serving"]), row["seed_key"]


def test_cnf_food_servings(db):
    total, with_serving = db.execute("SELECT COUNT(*), COUNT(serving_grams) FROM cnf_food").fetchone()
    assert with_serving > 0.98 * total  # a few CNF foods have no named measure
    assert db.execute(
        "SELECT COUNT(*) FROM cnf_food WHERE (serving_grams IS NULL) != (serving_label IS NULL) "
        "OR serving_grams <= 0 OR serving_label = ''").fetchone()[0] == 0


@pytest.mark.parametrize(
    "code, grams, label",
    [
        (118, 10.0, "10g"),  # butter: the reference amount, not "1 stick" (113.5 g)
        (119, 30.0, "30g"),  # cheddar: the newer "30g" over "50g"
        (2394, 4.0, "4g"),  # garlic: not "1 bulb"
        (422, 13.7, "15ml"),  # olive oil: no gram measure, so 15ml, not 100ml
        (61, 257.8, "250ml"),  # milk
        (4234, 7.0, "1 envelope"),  # gelatin: no bare g or ml, so the first measure
    ],
)
def test_cnf_serving_golden_values(db, code, grams, label):
    row = db.execute("SELECT serving_grams, serving_label FROM cnf_food WHERE food_code = ?", (code,)).fetchone()
    assert (row["serving_grams"], row["serving_label"]) == (grams, label)


def test_sat_trans_is_sum_of_saturated_and_trans(db):
    # Butter, regular (CNF 118) reports both.
    value = db.execute("SELECT sat_trans_fat_g FROM cnf_food WHERE food_code = 118").fetchone()[0]
    assert value == pytest.approx(51.368 + 4.639)


def test_cuisines(db):
    names = [r[0] for r in db.execute("SELECT name FROM cuisine ORDER BY id")]
    assert names == sorted(names, key=str.lower)
    assert "Italian" in names


# -- substitutions ---------------------------------------------------------------

@pytest.fixture(scope="session")
def substitutions(db):
    return db.execute("SELECT * FROM substitution ORDER BY id").fetchall()


def test_substitutions_seeded(substitutions):
    assert len(substitutions) >= 40
    assert {(s["source"], s["hidden"]) for s in substitutions} == {("SEED", 0)}
    keys = [s["seed_key"] for s in substitutions]
    assert keys == sorted(keys) and len(set(keys)) == len(keys)
    assert all(re.fullmatch(r"[a-z0-9]+(-[a-z0-9]+)*", k) for k in keys)


def test_every_substitution_has_valid_parts(db, substitutions):
    for sub in substitutions:
        parts = db.execute(
            "SELECT ingredient_id, amount FROM substitution_part WHERE substitution_id = ?", (sub["id"],)
        ).fetchall()
        assert parts, sub["seed_key"]
        ingredient_ids = [p["ingredient_id"] for p in parts]
        assert sub["ingredient_id"] not in ingredient_ids, sub["seed_key"]
        assert len(set(ingredient_ids)) == len(ingredient_ids), sub["seed_key"]
        assert all(p["amount"] > 0 for p in parts) and sub["original_amount"] > 0
        if sub["two_way"]:
            assert len(parts) == 1, sub["seed_key"]


def test_substitution_amounts_convert_to_base_units(db):
    seed = bs.load_seed(SEED_DIR)
    by_id = {
        row["id"]: seed.ingredients[row["seed_key"]]
        for row in db.execute("SELECT id, seed_key FROM ingredient")
    }
    rows = db.execute(
        "SELECT ingredient_id, original_unit AS unit FROM substitution "
        "UNION ALL SELECT ingredient_id, unit FROM substitution_part"
    ).fetchall()
    for row in rows:
        assert bs.converts_to_base(row["unit"], by_id[row["ingredient_id"]], seed.units), tuple(row)


def test_substitution_golden_value(db):
    sub = db.execute(
        "SELECT s.*, i.seed_key AS original FROM substitution s JOIN ingredient i ON i.id = s.ingredient_id "
        "WHERE s.seed_key = 'buttermilk-milk-vinegar'"
    ).fetchone()
    assert (sub["original"], sub["original_amount"], sub["original_unit"], sub["two_way"]) == ("buttermilk", 1, "cup", 0)
    parts = db.execute(
        "SELECT i.seed_key, p.amount, p.unit FROM substitution_part p JOIN ingredient i ON i.id = p.ingredient_id "
        "WHERE p.substitution_id = ? ORDER BY i.seed_key", (sub["id"],)
    ).fetchall()
    assert [tuple(p) for p in parts] == [("milk", 1, "cup"), ("white-vinegar", 1, "tbsp")]


# -- source validation -----------------------------------------------------------

def copy_seed(tmp_path: Path) -> Path:
    dest = tmp_path / "seed"
    shutil.copytree(SEED_DIR, dest)
    return dest


def append_line(path: Path, line: str) -> None:
    with path.open("a", encoding="utf-8") as f:
        f.write(line + "\n")


@pytest.mark.parametrize(
    "file, line, message",
    [
        ("aliases.csv", "garlic,scallion", "already used by 'green-onion'"),
        ("aliases.csv", "garlic,Cilantro", "is the name of 'cilantro'"),
        ("aliases.csv", "nope,thing", "unknown seed_key"),
        ("units.csv", "garlic,head,0", "greater than 0"),
        ("units.csv", "salt,g,2", "already the base unit"),
        ("units.csv", "garlic,bulb,1", "already the base unit"),
        ("units.csv", "garlic,clove,1/12", "duplicate unit"),
        ("ingredients.csv", "Bad Key,Bad,Produce,,,each,,,,1", "seed_key"),
        ("ingredients.csv", "garlic,Garlic 2,Produce,,,bulb,PANTRY,,,1", "duplicate seed_key"),
        ("ingredients.csv", "fiddleheads,Fiddleheads,Veg,,,,,,,287", "unknown category"),
        ("ingredients.csv", "fiddleheads,Fiddleheads,Produce,,GRAM,,,,PROTEINISH,287", "PROTEINISH"),
        ("health-canada.csv", "milk,Milk again,1 day,", "duplicate seed_key"),
        ("health-canada.csv", "garlic,Garlic,about a week,", "can't read duration"),
        ("cnf-links.csv", "garlic,2394,3,", "duplicate seed_key"),
        ("label-nutrition.csv", "nope,Label,Source,30" + ",1" * 12, "unknown seed_key"),
        ("label-nutrition.csv", "garlic,Label,Source,30" + ",1" * 12, "'garlic' is linked to a CNF food"),
        ("label-nutrition.csv", "whey-protein-isolate,Again,Source,30" + ",1" * 12, "duplicate seed_key"),
        ("label-nutrition.csv", "vegetable-bouillon,,Source,30" + ",1" * 12, "label is empty"),
        ("label-nutrition.csv", "vegetable-bouillon,Label,,30" + ",1" * 12, "citation is empty"),
        ("label-nutrition.csv", "vegetable-bouillon,Label,Source,0" + ",1" * 12, "greater than 0"),
        ("label-nutrition.csv", "vegetable-bouillon,Label,Source,30,-1" + ",1" * 11, "calories_kcal must be between"),
        ("label-nutrition.csv", "vegetable-bouillon,Label,Source,30,lots" + ",1" * 11, "calories_kcal must be a number"),
        ("shelf-life-estimates.csv", "milk,FRIDGE,5 days,again", "duplicate estimate"),
        ("shelf-life-estimates.csv", "nope,FRIDGE,5 days,why", "unknown seed_key"),
        ("shelf-life-estimates.csv", "garlic,PANTRY,5 days,", "reason is empty"),
        ("shelf-life-estimates.csv", "garlic,PANTRY,5 days,already has one", "already has a PANTRY shelf life"),
        ("shelf-life-estimates.csv", "egg,FREEZER,1 month,but Health Canada", "says not to keep 'egg' in FREEZER"),
        ("shelf-life-estimates.csv", "salt,PANTRY,1 year,salt", "never expires"),
        ("cuisines.csv", "italian", "duplicate cuisine"),
        ("substitutions.csv", "Bad Key,butter,1,cup,,", "seed_key"),
        ("substitutions.csv", "butter-margarine,butter,1,cup,,", "duplicate seed_key"),
        ("substitutions.csv", "nope-sub,nope,1,cup,,", "unknown ingredient 'nope'"),
        ("substitutions.csv", "milk-sub,milk,0,cup,,", "greater than 0"),
        ("substitutions.csv", "milk-sub,milk,1,,,", "unit is empty"),
        ("substitutions.csv", "milk-sub,milk,1,slice,,", "'slice' of 'milk' can't be converted"),
        ("substitutions.csv", "milk-sub,milk,1,cup,maybe,", "expected yes/no"),
        ("substitution_parts.csv", "nope-sub,milk,1,cup", "unknown substitution 'nope-sub'"),
        ("substitution_parts.csv", "butter-margarine,nope,1,g", "unknown ingredient 'nope'"),
        ("substitution_parts.csv", "butter-margarine,butter,1,g", "is the ingredient 'butter-margarine' replaces"),
        ("substitution_parts.csv", "butter-margarine,margarine,5,g", "already has a part for 'margarine'"),
        ("substitution_parts.csv", "butter-margarine,ghee,5,g", "two-way needs one"),
        ("substitution_parts.csv", "garlic-garlic-powder,basil,1,sprig", "'sprig' of 'basil' can't be converted"),
    ],
)
def test_bad_sources_fail_the_build(tmp_path, file, line, message):
    seed = copy_seed(tmp_path)
    append_line(seed / file, line)
    with pytest.raises(SeedError, match=re.escape(message)):
        bs.load_seed(seed)


def test_substitution_without_parts_fails(tmp_path):
    seed = copy_seed(tmp_path)
    append_line(seed / "substitutions.csv", "milk-sub,milk,1,cup,,")
    with pytest.raises(SeedError, match="'milk-sub' has no parts"):
        bs.load_seed(seed)


def test_ingredient_missing_from_cnf_links_fails(tmp_path):
    seed = copy_seed(tmp_path)
    append_line(seed / "ingredients.csv", "fiddleheads,Fiddleheads,Produce,,GRAM,,,,,287")
    with pytest.raises(SeedError, match="no row for fiddleheads"):
        bs.load_seed(seed)


def test_linked_ingredient_without_gram_path_fails(tmp_path):
    seed = copy_seed(tmp_path)
    path = seed / "units.csv"
    lines = path.read_text(encoding="utf-8").splitlines(keepends=True)
    path.write_text("".join(l for l in lines if not l.startswith(("soy-sauce,g,", "ketchup,g,"))), encoding="utf-8")
    with pytest.raises(SeedError, match=re.escape("no gram conversion for ketchup, soy-sauce")):
        bs.load_seed(seed)


def test_label_values_need_a_gram_path(tmp_path):
    seed = copy_seed(tmp_path)
    # Vegetable bouillon is counted in cubes with no gram row and no CNF link.
    append_line(seed / "label-nutrition.csv", "vegetable-bouillon,Label,Source,10" + ",1" * 12)
    with pytest.raises(SeedError, match=re.escape("no gram conversion for vegetable-bouillon")):
        bs.load_seed(seed)


def test_unlinked_ingredient_needs_no_gram_path():
    seed = bs.load_seed(SEED_DIR)
    assert seed.cnf_links["vegetable-bouillon"].food_code is None
    assert not bs.has_gram_path(seed.ingredients["vegetable-bouillon"], seed.units)


def test_unknown_cnf_code_fails(tmp_path):
    seed = copy_seed(tmp_path)
    path = seed / "cnf-links.csv"
    path.write_text(path.read_text(encoding="utf-8").replace("garlic,2394,", "garlic,999999,"), encoding="utf-8")
    with pytest.raises(SeedError, match="999999"):
        bs.load_seed(seed)


def test_links_report(capsys):
    assert bs.main(["--links"]) == 0
    out = capsys.readouterr().out
    assert "garlic\tGarlic\t285: Garlic\t2394: Garlic, raw" in out
    assert "garam-masala" in out and "(unlinked)" in out
    assert "whey-protein-isolate\tWhey protein isolate\t465: Powdered milk\t(label) NOW Whey Protein Isolate, unflavoured" in out


def test_check_mode(tmp_path, built_bytes, capsys):
    out = tmp_path / "sous-seed.db"
    assert bs.main(["--out", str(out), "--check"]) == 1
    assert bs.main(["--out", str(out)]) == 0
    assert out.read_bytes() == built_bytes
    assert bs.main(["--out", str(out), "--check"]) == 0
