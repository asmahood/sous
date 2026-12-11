"""Unit tests for the source parsers and the shelf-life precedence rules."""

import json
import re
from decimal import Decimal

import pytest

import build_seed as bs
from build_seed import SeedError


# -- durations ---------------------------------------------------------------

@pytest.mark.parametrize(
    "text, days",
    [
        ("5 days", 5),
        ("1 day", 1),
        ("3-5 days", 3),
        ("3 - 5 days", 3),
        ("3–5 days", 3),
        ("2 weeks", 14),
        ("8 months", 240),
        ("1-2 Years", 365),
        ("", None),
        ("   ", None),
    ],
)
def test_parse_duration_takes_lower_bound(text, days):
    assert bs.parse_duration(text, "here") == days


@pytest.mark.parametrize("text", ["5", "five days", "0 days", "5-3 days", "2 hours", "3 days or so"])
def test_parse_duration_rejects_bad_text(text):
    with pytest.raises(SeedError, match="here"):
        bs.parse_duration(text, "here")


@pytest.mark.parametrize("text, value", [("250", 250.0), ("0.53", 0.53), ("1/10", 0.1), ("1/10.5", 1 / 10.5), (" 2/0.5 ", 4.0)])
def test_parse_positive_number(text, value):
    assert bs.parse_positive_number(text, "here") == pytest.approx(value)


@pytest.mark.parametrize("text", ["0", "-1", "abc", "1/0", "", "1/", "1/2/3", "/2"])
def test_parse_positive_number_rejects(text):
    with pytest.raises(SeedError):
        bs.parse_positive_number(text, "here")


# -- FoodKeeper --------------------------------------------------------------

def fk_record(**periods):
    record = {"ID": 1}
    for prefix, (low, high, metric) in periods.items():
        record[f"{prefix}_Min"], record[f"{prefix}_Max"], record[f"{prefix}_Metric"] = low, high, metric
    return record


@pytest.mark.parametrize(
    "period, days",
    [
        ((3, 5, "Days"), 3),
        ((1, 2, "Weeks"), 7),
        ((6, 9, "Months"), 180),
        ((1, 2, "Years"), 365),
        ((None, 4, "Days"), 4),  # only a max given
        ((None, None, "Indefinitely"), None),
        ((2, None, "Hours"), None),  # under a day: not stored there
        ((48, None, "Hours"), 2),
        ((1.5, 2, "Weeks"), 10),
    ],
)
def test_foodkeeper_days(period, days):
    assert bs.foodkeeper_days(fk_record(Refrigerate=period), "Refrigerate", "fk") == days


def test_foodkeeper_unknown_metric_is_an_error():
    with pytest.raises(SeedError, match="Metric"):
        bs.foodkeeper_days(fk_record(Refrigerate=(1, 2, "When ripe")), "Refrigerate", "fk")


def test_foodkeeper_non_numeric_value_is_an_error():
    with pytest.raises(SeedError, match="expected a number"):
        bs.foodkeeper_days(fk_record(Refrigerate=("1", 2, "Days")), "Refrigerate", "fk")


def test_load_foodkeeper_reads_product_sheet(tmp_path):
    path = tmp_path / "fk.json"
    path.write_text(json.dumps({"sheets": [
        {"name": "Category", "data": [[{"ID": 1}]]},
        {"name": "Product", "data": [[{"ID": 7}, {"Name": "Milk"}, {"Refrigerate_Min": 7}]]},
    ]}))
    products = bs.load_foodkeeper(path)
    assert products == {7: {"ID": 7, "Name": "Milk", "Refrigerate_Min": 7}}


def test_load_foodkeeper_accepts_whole_float_ids(tmp_path):
    # The real export writes IDs as floats (1.0).
    path = tmp_path / "fk.json"
    path.write_text(json.dumps({"sheets": [{"name": "Product", "data": [[{"ID": 7.0}, {"Name": "Milk"}]]}]}))
    assert list(bs.load_foodkeeper(path)) == [7]


@pytest.mark.parametrize(
    "doc",
    [
        [],
        {"sheets": [{"name": "Product", "data": [[{"ID": 1.5}]]}]},
        {"sheets": [{"name": "Product", "data": [[{"ID": True}]]}]},
        {"sheets": [{"name": "Product", "data": [[{"ID": 1.0}], [{"ID": 1}]]}]},
        {"sheets": []},
        {"sheets": [{"name": "Product", "data": [{"ID": 1}]}]},
        {"sheets": [{"name": "Product", "data": [[{"Name": "no id"}]]}]},
        {"sheets": [{"name": "Product", "data": [[{"ID": 1}], [{"ID": 1}]]}]},
    ],
)
def test_load_foodkeeper_rejects_unexpected_shapes(tmp_path, doc):
    path = tmp_path / "fk.json"
    path.write_text(json.dumps(doc))
    with pytest.raises(SeedError):
        bs.load_foodkeeper(path)


# -- shelf-life precedence -----------------------------------------------------

def ingredient(**overrides):
    fields = dict(
        seed_key="chicken-breast", name="Chicken breast", category="Meat & Poultry",
        tracking_mode="EXACT", base_unit="GRAM", each_unit_name=None, usual_location="FRIDGE",
        never_expires=False, protein=None, foodkeeper_id=4, where="ingredients.csv:2",
    )
    fields.update(overrides)
    return bs.IngredientSource(**fields)


FOODKEEPER = {
    4: fk_record(
        Pantry=(None, None, None),
        Refrigerate=(1, 2, "Days"),
        Freeze=(9, None, "Months"),
        Refrigerate_After_Opening=(3, 4, "Days"),
    ),
    8: fk_record(DOP_Refrigerate=(3, 5, "Weeks")),
}


def test_foodkeeper_only():
    life = bs.resolve_shelf_life(ingredient(), FOODKEEPER, {})
    assert life.days == {"PANTRY": None, "FRIDGE": 1, "FREEZER": 270}
    assert (life.opened_days, life.opened_location) == (3, "FRIDGE")
    assert life.source == "FOODKEEPER"


def test_health_canada_overrides_fridge_and_freezer():
    life = bs.resolve_shelf_life(ingredient(), FOODKEEPER, {"chicken-breast": {"FRIDGE": 2, "FREEZER": 180}})
    assert life.days == {"PANTRY": None, "FRIDGE": 2, "FREEZER": 180}
    assert life.source == "HEALTH_CANADA"


def test_health_canada_blank_cell_keeps_foodkeeper_and_none_clears():
    life = bs.resolve_shelf_life(ingredient(), FOODKEEPER, {"chicken-breast": {"FREEZER": None}})
    assert life.days == {"PANTRY": None, "FRIDGE": 1, "FREEZER": None}
    assert life.source == "HEALTH_CANADA"


def test_dop_period_used_when_plain_period_missing():
    life = bs.resolve_shelf_life(ingredient(seed_key="egg", foodkeeper_id=8), FOODKEEPER, {})
    assert life.days["FRIDGE"] == 21


def test_plain_period_in_hours_does_not_fall_back_to_dop():
    foodkeeper = {9: fk_record(Refrigerate=(2, None, "Hours"), DOP_Refrigerate=(5, None, "Days"),
                               Freeze=(1, None, "Months"))}
    life = bs.resolve_shelf_life(
        ingredient(seed_key="leftovers", foodkeeper_id=9, usual_location="FREEZER"), foodkeeper, {})
    assert life.days["FRIDGE"] is None


def test_never_expires_clears_shelf_lives():
    life = bs.resolve_shelf_life(ingredient(never_expires=True), FOODKEEPER, {})
    assert life.days == {"PANTRY": None, "FRIDGE": None, "FREEZER": None}
    assert life.opened_days is None


def test_usual_location_without_shelf_life_is_an_error():
    with pytest.raises(SeedError, match="usually kept in PANTRY"):
        bs.resolve_shelf_life(ingredient(usual_location="PANTRY"), FOODKEEPER, {})


def test_unknown_foodkeeper_id_is_an_error():
    with pytest.raises(SeedError, match="no product 99"):
        bs.resolve_shelf_life(ingredient(foodkeeper_id=99), FOODKEEPER, {})


def test_ingredient_needs_foodkeeper_or_health_canada():
    with pytest.raises(SeedError, match="needs a foodkeeper_id"):
        bs.resolve_shelf_life(ingredient(foodkeeper_id=None), FOODKEEPER, {})


def test_estimate_fills_a_gap_and_marks_the_source():
    life = bs.resolve_shelf_life(ingredient(usual_location="PANTRY"), FOODKEEPER, {},
                                 {"chicken-breast": {"PANTRY": 3}})
    assert life.days == {"PANTRY": 3, "FRIDGE": 1, "FREEZER": 270}
    assert life.source == "SOUS_ESTIMATE"


def test_estimate_alone_is_enough():
    life = bs.resolve_shelf_life(ingredient(foodkeeper_id=None), FOODKEEPER, {}, {"chicken-breast": {"FRIDGE": 4}})
    assert life.days == {"PANTRY": None, "FRIDGE": 4, "FREEZER": None}
    assert life.source == "SOUS_ESTIMATE"


def test_estimate_cannot_replace_a_source_value():
    with pytest.raises(SeedError, match="already has a FRIDGE shelf life"):
        bs.resolve_shelf_life(ingredient(), FOODKEEPER, {}, {"chicken-breast": {"FRIDGE": 4}})


def test_estimate_cannot_override_health_canada_none():
    with pytest.raises(SeedError, match="Health Canada says not to keep"):
        bs.resolve_shelf_life(ingredient(), FOODKEEPER, {"chicken-breast": {"FREEZER": None}},
                              {"chicken-breast": {"FREEZER": 30}})


def test_estimate_on_never_expires_is_an_error():
    with pytest.raises(SeedError, match="never expires"):
        bs.resolve_shelf_life(ingredient(never_expires=True, usual_location="PANTRY"), FOODKEEPER, {},
                              {"chicken-breast": {"PANTRY": 30}})


# -- hostile or malformed input ------------------------------------------------

def test_foodkeeper_rejects_absurd_periods():
    for value in (1e308, 10**30, float("inf")):
        with pytest.raises(SeedError):
            bs.foodkeeper_days(fk_record(Freeze=(value, None, "Years")), "Freeze", "fk")


def test_foodkeeper_deeply_nested_json_is_a_seed_error(tmp_path):
    path = tmp_path / "fk.json"
    path.write_text("[" * 100_000 + "]" * 100_000)
    with pytest.raises(SeedError, match="not valid JSON"):
        bs.load_foodkeeper(path)


@pytest.mark.parametrize("text", ["1e-400", "1e400", "nan", "inf"])
def test_parse_positive_number_rejects_extremes(text):
    with pytest.raises(SeedError):
        bs.parse_positive_number(text, "here")


def test_parse_duration_rejects_huge_values():
    with pytest.raises(SeedError):
        bs.parse_duration("99999 years", "here")


# -- Canadian Nutrient File ------------------------------------------------------

NUTRIENT_NAMES = {
    203: "g", 204: "g", 205: "g", 208: "kCal", 269: "g", 291: "g",
    301: "mg", 303: "mg", 306: "mg", 307: "mg", 601: "mg", 605: "g", 606: "g",
}


def write_cnf(directory, amounts, units=None, foods=((10, 20, "Test food"),), measures=(), factors=()):
    """Write a minimal CNF directory.

    amounts: [(FoodID, NutrientID, value)]; measures: [(MeasureID, description)];
    factors: [(FoodID, MeasureID, ConversionFactorValue)].
    """
    directory.mkdir(exist_ok=True)
    units = {**NUTRIENT_NAMES, **(units or {})}
    (directory / bs.CNF_NUTRIENT_NAME_FILE).write_text(
        "NutrientID,NutrientUnit\r\n" + "".join(f"{i},{u}\r\n" for i, u in units.items()), encoding="cp1252")
    (directory / bs.CNF_FOOD_FILE).write_text(
        "FoodID,FoodCode,FoodDescription\r\n" + "".join(f"{i},{c},{n}\r\n" for i, c, n in foods), encoding="cp1252")
    (directory / bs.CNF_NUTRIENT_AMOUNT_FILE).write_text(
        "FoodID,NutrientID,NutrientValue\r\n" + "".join(f"{f},{n},{v}\r\n" for f, n, v in amounts), encoding="cp1252")
    (directory / bs.CNF_MEASURE_NAME_FILE).write_text(
        "MeasureID,MeasureDescription,MeasureDescriptionF,,\r\n"
        + "".join(f'{i},"{d}",,,\r\n' for i, d in measures), encoding="cp1252")
    (directory / bs.CNF_CONVERSION_FACTOR_FILE).write_text(
        "FoodID,MeasureID,ConversionFactorValue,ConvFactorDateOfEntry\r\n"
        + "".join(f"{f},{m},{v},2015-01-01\r\n" for f, m, v in factors), encoding="cp1252")
    return directory


def test_cnf_keys_by_food_code_and_reads_nutrients(tmp_path):
    cnf = bs.load_cnf(write_cnf(tmp_path / "cnf", [(10, 208, "366"), (10, 203, "12.17"), (10, 999, "5")]))
    assert set(cnf) == {20}  # FoodCode, not FoodID
    food = cnf[20]
    assert food.name == "Test food"
    assert food.nutrients["calories_kcal"] == 366
    assert food.nutrients["protein_g"] == 12.17
    assert food.nutrients["iron_mg"] is None


@pytest.mark.parametrize(
    "amounts, expected",
    [
        ([(10, 606, "1.25"), (10, 605, "0.5")], 1.75),
        ([(10, 606, "1.25")], 1.25),  # trans unreported counts as 0
        ([(10, 605, "0.5")], None),  # saturated unreported: unknown
        ([], None),
    ],
)
def test_cnf_sat_trans(tmp_path, amounts, expected):
    cnf = bs.load_cnf(write_cnf(tmp_path / "cnf", amounts))
    assert cnf[20].nutrients["sat_trans_fat_g"] == expected


@pytest.mark.parametrize(
    "amounts, units, message",
    [
        ([(10, 208, "-1")], None, "between 0"),
        ([(10, 208, "1E+999")], None, "between 0"),
        ([(10, 208, "NaN")], None, "between 0"),
        ([(10, 208, "lots")], None, "can't read"),
        ([(11, 208, "1")], None, "unknown FoodID"),
        ([(10, 208, "1"), (10, 208, "2")], None, "duplicate nutrient"),
        ([], {307: "g"}, "expected 'mg'"),
    ],
)
def test_cnf_rejects_bad_data(tmp_path, amounts, units, message):
    with pytest.raises(SeedError, match=re.escape(message)):
        bs.load_cnf(write_cnf(tmp_path / "cnf", amounts, units))


def test_cnf_undecodable_bytes_are_a_seed_error(tmp_path):
    directory = write_cnf(tmp_path / "cnf", [])
    (directory / bs.CNF_FOOD_FILE).write_bytes(b"FoodID,FoodCode,FoodDescription\r\n10,20,Bad \x81 byte\r\n")
    with pytest.raises(SeedError, match="can't read CSV"):
        bs.load_cnf(directory)


def test_cnf_duplicate_food_code(tmp_path):
    with pytest.raises(SeedError, match="duplicate"):
        bs.load_cnf(write_cnf(tmp_path / "cnf", [], foods=((10, 20, "A"), (11, 20, "B"))))


@pytest.mark.parametrize(
    "measures, expected",  # expected: the picked label
    [
        # A bare-gram reference amount wins; with several, the highest MeasureID.
        ([(341, "100ml"), (26, "1 bulb"), (990, "50g"), (1454, "30g")], "30g"),
        ([(1455, "100g"), (341, "100ml")], "100g"),
        # No grams: the lowest-MeasureID bare ml other than 100ml (by id, not by volume).
        ([(341, "100ml"), (385, "15ml"), (383, "125ml"), (139, "1 large")], "125ml"),
        ([(341, "100ml"), (385, "15ml"), (387, "5ml")], "15ml"),
        # Neither: the lowest MeasureID, even if it's 100ml.
        ([(477, "1 breast"), (341, "100ml")], "100ml"),
        ([(477, "1 breast"), (583, "1/2 fillet")], "1 breast"),
        ([], None),
    ],
)
def test_pick_cnf_serving(measures, expected):
    serving = bs.pick_cnf_serving([(i, d, Decimal("1")) for i, d in measures])
    assert (serving and serving[1]) == expected


def test_pick_cnf_serving_uses_factor_times_100_rounded():
    assert bs.pick_cnf_serving([(1, "1 large egg", Decimal("0.52680"))]) == (52.7, "1 large egg")
    assert bs.pick_cnf_serving([(1, "4g", Decimal("0.04"))]) == (4.0, "4g")


def test_cnf_reads_servings(tmp_path):
    cnf = bs.load_cnf(write_cnf(
        tmp_path / "cnf", [],
        foods=((10, 20, "Garlic"), (11, 21, "Nothing measured"), (12, 22, "Unnamed only")),
        measures=((26, "1  bulb "), (1490, "4g")),
        factors=((10, 26, "0.24000"), (10, 1490, "0.04000"), (10, 7, "9.9"), (12, 7, "1.0")),
    ))
    assert (cnf[20].serving_grams, cnf[20].serving_label) == (4.0, "4g")
    assert (cnf[21].serving_grams, cnf[21].serving_label) == (None, None)
    # MeasureID 7 has no MEASURE NAME row: skipped, so food 22 has no serving.
    assert (cnf[22].serving_grams, cnf[22].serving_label) == (None, None)


def test_cnf_serving_label_whitespace_is_collapsed(tmp_path):
    cnf = bs.load_cnf(write_cnf(tmp_path / "cnf", [], measures=((26, " 1  bulb "),), factors=((10, 26, "0.24"),)))
    assert cnf[20].serving_label == "1 bulb"


@pytest.mark.parametrize(
    "factors, message",
    [
        ([(11, 26, "1")], "unknown FoodID"),
        ([(10, 26, "1"), (10, 26, "2")], "duplicate measure"),
        ([(10, 26, "0")], "above 0"),
        ([(10, 26, "-1")], "above 0"),
        ([(10, 26, "1001")], "at most 1000"),
        ([(10, 26, "NaN")], "above 0"),
        ([(10, 26, "lots")], "can't read"),
    ],
)
def test_cnf_rejects_bad_conversion_factors(tmp_path, factors, message):
    with pytest.raises(SeedError, match=re.escape(message)):
        bs.load_cnf(write_cnf(tmp_path / "cnf", [], measures=((26, "1 bulb"),), factors=factors))


def test_cnf_rejects_duplicate_measure_id(tmp_path):
    with pytest.raises(SeedError, match="duplicate MeasureID"):
        bs.load_cnf(write_cnf(tmp_path / "cnf", [], measures=((26, "1 bulb"), (26, "1 clove"))))


# -- substitution units ------------------------------------------------------------

def unit_ingredient(base_unit, each_unit_name=None, key="thing"):
    return bs.IngredientSource(
        seed_key=key, name=key, category="Produce", tracking_mode="EXACT", base_unit=base_unit,
        each_unit_name=each_unit_name, usual_location="PANTRY", never_expires=False, protein=None,
        foodkeeper_id=None, where="here",
    )


@pytest.mark.parametrize(
    "unit, base_unit, each_unit_name, units, ok",
    [
        ("cup", "MILLILITRE", None, {}, True),
        ("g", "MILLILITRE", None, {}, False),
        ("lb", "GRAM", None, {}, True),
        ("cup", "GRAM", None, {}, False),
        ("cup", "GRAM", None, {"ml": 0.5}, True),  # bridged through a density
        ("tsp", "GRAM", None, {"tbsp": 14}, True),  # bridged through another volume unit
        ("tub", "GRAM", None, {"tub": 500}, True),
        ("each", "EACH", "bulb", {}, True),
        ("bulb", "EACH", "bulb", {}, True),
        ("clove", "EACH", "bulb", {}, False),
        ("clove", "EACH", "bulb", {"clove": 0.1}, True),
        ("g", "EACH", "bulb", {"g": 0.02}, True),
        ("kg", "EACH", "bulb", {"g": 0.02}, True),
        ("each", "GRAM", None, {}, False),
    ],
)
def test_converts_to_base(unit, base_unit, each_unit_name, units, ok):
    ingredient = unit_ingredient(base_unit, each_unit_name)
    assert bs.converts_to_base(unit, ingredient, {("thing", u): f for u, f in units.items()}) is ok
