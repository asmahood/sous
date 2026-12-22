#!/usr/bin/env python3
"""Build the bundled seed database from the source files in seed/.

Usage:
    python3 tools/build_seed.py            # (re)write app/src/main/assets/seed/sous-seed.db
    python3 tools/build_seed.py --check    # exit 1 if the committed database is out of date

The output is deterministic: the same sources always produce the same file,
regardless of row order in the source files. With the same SQLite version the
file is byte-identical; other SQLite versions may lay pages out differently,
so --check compares contents (schema and every row) when the bytes differ.

Files under seed/external/ are downloaded from third parties and are treated
as untrusted data: they are only parsed (json / csv), validated, and never
executed or used to build file paths.
"""

from __future__ import annotations

import argparse
import csv
import json
import math
import re
import sqlite3
import struct
import sys
import tempfile
from dataclasses import dataclass
from decimal import Decimal, InvalidOperation
from fractions import Fraction
from pathlib import Path

TOOLS_DIR = Path(__file__).resolve().parent
REPO_ROOT = TOOLS_DIR.parent
DEFAULT_SEED_DIR = REPO_ROOT / "seed"
DEFAULT_OUT = REPO_ROOT / "app" / "src" / "main" / "assets" / "seed" / "sous-seed.db"
SCHEMA_SQL = TOOLS_DIR / "seed_schema.sql"

# SQLite stamps the library version that last wrote the file into the header
# (offset 96). Overwrite it with a constant so builds made with different
# SQLite versions stay byte-identical. SQLite never reads this field back.
HEADER_VERSION_OFFSET = 96
HEADER_VERSION_VALUE = 3_000_000

# Enum values: the Kotlin enum constant names stored in the database.
TRACKING_MODES = ("EXACT", "LEVEL", "ALWAYS_ON_HAND")
BASE_UNITS = ("GRAM", "MILLILITRE", "EACH")
LOCATIONS = ("PANTRY", "FRIDGE", "FREEZER")
PROTEINS = (
    "CHICKEN", "TURKEY", "BEEF", "PORK", "LAMB", "FISH", "SEAFOOD",
    "TOFU", "LEGUMES", "EGGS", "VEGETABLES",
)
SOURCE_HEALTH_CANADA = "HEALTH_CANADA"
SOURCE_FOODKEEPER = "FOODKEEPER"
SOURCE_ESTIMATE = "SOUS_ESTIMATE"
NUTRITION_SOURCE_SEED = "SEED"
NUTRITION_SOURCE_SEED_LABEL = "SEED_LABEL"

SEED_KEY_RE = re.compile(r"^[a-z0-9]+(?:-[a-z0-9]+)*$")

# Durations in hand-written files: "5 days", "3-5 days", "8 months", "1 year".
DURATION_RE = re.compile(
    r"^(\d+)\s*(?:[-–]\s*(\d+)\s*)?(day|week|month|year)s?$", re.IGNORECASE
)
UNIT_DAYS = {"day": 1, "week": 7, "month": 30, "year": 365}

# Sanity limits for values read from sources.
MAX_DAYS = 100 * 365
MAX_NUTRIENT_PER_100G = 100_000  # sodium in table salt is ~39,000 mg

# Canadian Nutrient File: column -> (NutrientIDs summed, expected unit).
# For a sum, the first ID must be reported and the others count as 0 when
# missing: saturated + trans is NULL without saturated fat, but CNF often
# leaves trans fat unreported where it is negligible.
CNF_NUTRIENTS: tuple[tuple[str, tuple[int, ...], str], ...] = (
    ("calories_kcal", (208,), "kcal"),
    ("fat_g", (204,), "g"),
    ("sat_trans_fat_g", (606, 605), "g"),
    ("cholesterol_mg", (601,), "mg"),
    ("sodium_mg", (307,), "mg"),
    ("carbohydrate_g", (205,), "g"),
    ("fibre_g", (291,), "g"),
    ("sugars_g", (269,), "g"),
    ("protein_g", (203,), "g"),
    ("potassium_mg", (306,), "mg"),
    ("calcium_mg", (301,), "mg"),
    ("iron_mg", (303,), "mg"),
)
CNF_NUTRIENT_IDS = frozenset(i for _, ids, _ in CNF_NUTRIENTS for i in ids)
CNF_ENCODING = "cp1252"
CNF_FOOD_FILE = "FOOD NAME.csv"
CNF_NUTRIENT_NAME_FILE = "NUTRIENT NAME.csv"
CNF_NUTRIENT_AMOUNT_FILE = "NUTRIENT AMOUNT.csv"
CNF_MEASURE_NAME_FILE = "MEASURE NAME.csv"
CNF_CONVERSION_FACTOR_FILE = "CONVERSION FACTOR.csv"
# A measure's grams are ConversionFactorValue x 100; the largest CNF measure
# (a whole watermelon) is ~41, so anything past this is a broken row.
MAX_CNF_CONVERSION_FACTOR = 1_000
# Typical-serving measures: bare grams ("30g") are CNF's reference amounts;
# bare millilitres ("15ml") are the fallback for liquids.
CNF_GRAM_MEASURE_RE = re.compile(r"^\d+(?:\.\d+)?\s?g$")
CNF_ML_MEASURE_RE = re.compile(r"^\d+(?:\.\d+)?\s?ml$")


class SeedError(Exception):
    """A problem in the seed sources; the message says where."""


# --------------------------------------------------------------------------
# Small parsers
# --------------------------------------------------------------------------


def parse_duration(text: str, where: str) -> int | None:
    """Parse "3-5 days" style text into days, taking the lower bound.

    Blank means no value. Months count as 30 days and years as 365.
    """
    text = text.strip()
    if not text:
        return None
    m = DURATION_RE.match(text)
    if not m:
        raise SeedError(f"{where}: can't read duration {text!r} (expected e.g. '5 days', '3-5 days', '8 months')")
    low = int(m.group(1))
    high = int(m.group(2)) if m.group(2) else low
    if high < low:
        raise SeedError(f"{where}: range {text!r} runs backwards")
    days = low * UNIT_DAYS[m.group(3).lower()]
    if not 0 < days <= MAX_DAYS:
        raise SeedError(f"{where}: duration {text!r} must be between 1 day and 100 years")
    return days


def parse_bool(text: str, where: str) -> bool:
    value = text.strip().lower()
    if value in ("", "no", "false", "0"):
        return False
    if value in ("yes", "true", "1"):
        return True
    raise SeedError(f"{where}: expected yes/no, got {text!r}")


def parse_enum(text: str, allowed: tuple[str, ...], where: str) -> str:
    value = text.strip().upper().replace(" ", "_")
    if value not in allowed:
        raise SeedError(f"{where}: {text!r} is not one of {', '.join(allowed)}")
    return value


def parse_positive_number(text: str, where: str) -> float:
    try:
        parts = text.strip().split("/")
        if len(parts) > 2:
            raise ValueError
        value = float(Fraction(parts[0]) / Fraction(parts[1] if len(parts) == 2 else "1"))
    except (ValueError, ZeroDivisionError, OverflowError):
        raise SeedError(f"{where}: can't read number {text!r} (use e.g. 250, 0.53, 1/10 or 1/10.5)") from None
    if not (math.isfinite(value) and value > 0):
        raise SeedError(f"{where}: {text!r} must be greater than 0")
    return value


def normalise_term(text: str) -> str:
    """Lowercase and collapse whitespace (aliases, unit names)."""
    return " ".join(text.split()).lower()


def read_csv(path: Path, columns: tuple[str, ...]) -> list[tuple[str, dict[str, str]]]:
    """Read a hand-written UTF-8 CSV; returns (location, row) pairs."""
    if not path.is_file():
        raise SeedError(f"{path}: missing")
    try:
        with path.open(encoding="utf-8-sig", newline="") as f:
            reader = csv.DictReader(f)
            header = tuple(reader.fieldnames or ())
            if header != columns:
                raise SeedError(f"{path.name}: header must be {','.join(columns)} (got {','.join(header)})")
            rows = []
            for row in reader:
                where = f"{path.name}:{reader.line_num}"
                if None in row or any(v is None for v in row.values()):
                    raise SeedError(f"{where}: wrong number of fields")
                if not any(v.strip() for v in row.values()):
                    continue  # blank line
                rows.append((where, {k: v.strip() for k, v in row.items()}))
            return rows
    except (UnicodeDecodeError, csv.Error) as e:
        raise SeedError(f"{path.name}: can't read CSV ({e})") from None


# --------------------------------------------------------------------------
# Hand-compiled sources
# --------------------------------------------------------------------------


@dataclass(frozen=True)
class Category:
    name: str
    sort_order: int
    default_tracking_mode: str
    default_base_unit: str
    default_location: str
    default_pantry_days: int | None
    default_fridge_days: int | None
    default_freezer_days: int | None


@dataclass(frozen=True)
class IngredientSource:
    seed_key: str
    name: str
    category: str
    tracking_mode: str
    base_unit: str
    each_unit_name: str | None
    usual_location: str
    never_expires: bool
    protein: str | None
    foodkeeper_id: int | None
    where: str


CATEGORY_COLUMNS = (
    "name", "sort_order", "default_tracking_mode", "default_base_unit",
    "default_location", "default_pantry", "default_fridge", "default_freezer",
)
INGREDIENT_COLUMNS = (
    "seed_key", "name", "category", "tracking_mode", "base_unit",
    "each_unit_name", "usual_location", "never_expires", "protein", "foodkeeper_id",
)
HEALTH_CANADA_COLUMNS = ("seed_key", "health_canada_item", "fridge", "freezer")
ALIAS_COLUMNS = ("seed_key", "alias")
UNIT_COLUMNS = ("seed_key", "unit", "factor")
CNF_LINK_COLUMNS = ("seed_key", "cnf_food_code", "serving_grams", "note")
ESTIMATE_COLUMNS = ("seed_key", "location", "duration", "reason")
CUISINE_COLUMNS = ("name",)
SUBSTITUTION_COLUMNS = ("seed_key", "ingredient", "amount", "unit", "two_way", "note")
SUBSTITUTION_PART_COLUMNS = ("substitution", "ingredient", "amount", "unit")
LABEL_NUTRITION_COLUMNS = ("seed_key", "label", "citation", "serving_grams", *(c for c, _, _ in CNF_NUTRIENTS))


def load_categories(path: Path) -> dict[str, Category]:
    categories: dict[str, Category] = {}
    orders: set[int] = set()
    for where, row in read_csv(path, CATEGORY_COLUMNS):
        name = row["name"]
        if not name:
            raise SeedError(f"{where}: name is empty")
        if name in categories:
            raise SeedError(f"{where}: duplicate category {name!r}")
        try:
            order = int(row["sort_order"])
        except ValueError:
            raise SeedError(f"{where}: sort_order must be a whole number") from None
        if order in orders:
            raise SeedError(f"{where}: duplicate sort_order {order}")
        orders.add(order)
        categories[name] = Category(
            name=name,
            sort_order=order,
            default_tracking_mode=parse_enum(row["default_tracking_mode"], TRACKING_MODES, where),
            default_base_unit=parse_enum(row["default_base_unit"], BASE_UNITS, where),
            default_location=parse_enum(row["default_location"], LOCATIONS, where),
            default_pantry_days=parse_duration(row["default_pantry"], where),
            default_fridge_days=parse_duration(row["default_fridge"], where),
            default_freezer_days=parse_duration(row["default_freezer"], where),
        )
    return categories


def load_ingredients(path: Path, categories: dict[str, Category]) -> dict[str, IngredientSource]:
    ingredients: dict[str, IngredientSource] = {}
    names: dict[str, str] = {}
    for where, row in read_csv(path, INGREDIENT_COLUMNS):
        key = row["seed_key"]
        if not SEED_KEY_RE.match(key):
            raise SeedError(f"{where}: seed_key {key!r} must be lowercase words joined by '-'")
        if key in ingredients:
            raise SeedError(f"{where}: duplicate seed_key {key!r}")
        name = " ".join(row["name"].split())
        if not name:
            raise SeedError(f"{where}: name is empty")
        if name.lower() in names:
            raise SeedError(f"{where}: name {name!r} is already used by {names[name.lower()]!r}")
        category = categories.get(row["category"])
        if category is None:
            raise SeedError(f"{where}: unknown category {row['category']!r}")
        tracking = (
            parse_enum(row["tracking_mode"], TRACKING_MODES, where)
            if row["tracking_mode"] else category.default_tracking_mode
        )
        base_unit = (
            parse_enum(row["base_unit"], BASE_UNITS, where)
            if row["base_unit"] else category.default_base_unit
        )
        each_unit = normalise_term(row["each_unit_name"]) or None
        if base_unit == "EACH" and not each_unit:
            raise SeedError(f"{where}: base unit EACH needs an each_unit_name (e.g. 'bulb')")
        if base_unit != "EACH" and each_unit:
            raise SeedError(f"{where}: each_unit_name is only for base unit EACH")
        location = (
            parse_enum(row["usual_location"], LOCATIONS, where)
            if row["usual_location"] else category.default_location
        )
        protein = parse_enum(row["protein"], PROTEINS, where) if row["protein"] else None
        fk_id = None
        if row["foodkeeper_id"]:
            try:
                fk_id = int(row["foodkeeper_id"])
            except ValueError:
                raise SeedError(f"{where}: foodkeeper_id must be a whole number") from None
        ingredients[key] = IngredientSource(
            seed_key=key,
            name=name,
            category=category.name,
            tracking_mode=tracking,
            base_unit=base_unit,
            each_unit_name=each_unit,
            usual_location=location,
            never_expires=parse_bool(row["never_expires"], where),
            protein=protein,
            foodkeeper_id=fk_id,
            where=where,
        )
        names[name.lower()] = name
    return ingredients


# Sentinel for a Health Canada cell that says "not normally stored here".
NOT_STORED = "none"


def load_health_canada(path: Path, ingredients: dict[str, IngredientSource]) -> dict[str, dict[str, int | None]]:
    """seed_key -> {"FRIDGE": days|None, "FREEZER": days|None} for cells that override.

    A blank cell has no opinion (FoodKeeper stays); "none" means Health Canada
    says not to store it there.
    """
    overrides: dict[str, dict[str, int | None]] = {}
    for where, row in read_csv(path, HEALTH_CANADA_COLUMNS):
        key = row["seed_key"]
        if key not in ingredients:
            raise SeedError(f"{where}: unknown seed_key {key!r}")
        if key in overrides:
            raise SeedError(f"{where}: duplicate seed_key {key!r}")
        if not row["health_canada_item"]:
            raise SeedError(f"{where}: health_canada_item is empty (record Health Canada's wording)")
        cells: dict[str, int | None] = {}
        for column, location in (("fridge", "FRIDGE"), ("freezer", "FREEZER")):
            text = row[column]
            if text.lower() == NOT_STORED:
                cells[location] = None
            elif text:
                cells[location] = parse_duration(text, f"{where} {column}")
        if not cells:
            raise SeedError(f"{where}: no fridge or freezer value")
        overrides[key] = cells
    return overrides


def load_estimates(path: Path, ingredients: dict[str, IngredientSource]) -> dict[str, dict[str, int]]:
    """seed_key -> {location: days} for shelf lives neither source gives a number for.

    Each row needs a reason. resolve_shelf_life() refuses an estimate for a
    cell FoodKeeper or Health Canada already fills (or Health Canada clears).
    """
    estimates: dict[str, dict[str, int]] = {}
    for where, row in read_csv(path, ESTIMATE_COLUMNS):
        key = row["seed_key"]
        if key not in ingredients:
            raise SeedError(f"{where}: unknown seed_key {key!r}")
        location = parse_enum(row["location"], LOCATIONS, where)
        cells = estimates.setdefault(key, {})
        if location in cells:
            raise SeedError(f"{where}: duplicate estimate for {key!r} in {location}")
        if not row["reason"]:
            raise SeedError(f"{where}: reason is empty (say why the sources have no number)")
        days = parse_duration(row["duration"], f"{where} duration")
        if days is None:
            raise SeedError(f"{where}: duration is empty")
        cells[location] = days
    return estimates


def load_aliases(path: Path, ingredients: dict[str, IngredientSource]) -> dict[str, str]:
    """alias -> seed_key."""
    names = {i.name.lower(): i.seed_key for i in ingredients.values()}
    aliases: dict[str, str] = {}
    for where, row in read_csv(path, ALIAS_COLUMNS):
        key = row["seed_key"]
        if key not in ingredients:
            raise SeedError(f"{where}: unknown seed_key {key!r}")
        alias = normalise_term(row["alias"])
        if not alias:
            raise SeedError(f"{where}: alias is empty")
        if alias in aliases:
            raise SeedError(f"{where}: alias {alias!r} is already used by {aliases[alias]!r}")
        if alias in names:
            raise SeedError(f"{where}: alias {alias!r} is the name of {names[alias]!r}")
        aliases[alias] = key
    return aliases


def load_units(path: Path, ingredients: dict[str, IngredientSource]) -> dict[tuple[str, str], float]:
    """(seed_key, unit) -> base units per 1 unit."""
    units: dict[tuple[str, str], float] = {}
    for where, row in read_csv(path, UNIT_COLUMNS):
        key = row["seed_key"]
        ingredient = ingredients.get(key)
        if ingredient is None:
            raise SeedError(f"{where}: unknown seed_key {key!r}")
        unit = normalise_term(row["unit"])
        if not unit:
            raise SeedError(f"{where}: unit is empty")
        base = {"GRAM": "g", "MILLILITRE": "ml", "EACH": ingredient.each_unit_name}[ingredient.base_unit]
        if unit == base:
            raise SeedError(f"{where}: {unit!r} is already the base unit of {key!r}")
        if (key, unit) in units:
            raise SeedError(f"{where}: duplicate unit {unit!r} for {key!r}")
        units[(key, unit)] = parse_positive_number(row["factor"], f"{where} factor")
    return units


@dataclass(frozen=True)
class CnfLink:
    food_code: int | None  # None = intentionally unlinked
    serving_grams: float | None


def load_cnf_links(path: Path, ingredients: dict[str, IngredientSource]) -> dict[str, CnfLink]:
    links: dict[str, CnfLink] = {}
    for where, row in read_csv(path, CNF_LINK_COLUMNS):
        key = row["seed_key"]
        if key not in ingredients:
            raise SeedError(f"{where}: unknown seed_key {key!r}")
        if key in links:
            raise SeedError(f"{where}: duplicate seed_key {key!r}")
        code = None
        if row["cnf_food_code"]:
            try:
                code = int(row["cnf_food_code"])
            except ValueError:
                raise SeedError(f"{where}: cnf_food_code must be a whole number") from None
        elif not row["note"]:
            raise SeedError(f"{where}: unlinked ingredient needs a note saying why")
        serving = None
        if row["serving_grams"]:
            if code is None:
                raise SeedError(f"{where}: serving_grams given for an unlinked ingredient")
            serving = parse_positive_number(row["serving_grams"], f"{where} serving_grams")
        links[key] = CnfLink(code, serving)
    missing = sorted(set(ingredients) - set(links))
    if missing:
        raise SeedError(
            f"{path.name}: no row for {', '.join(missing)} "
            "(link a CNF food code, or leave the code blank with a note to mark it intentionally unlinked)"
        )
    return links


@dataclass(frozen=True)
class LabelNutrition:
    """Nutrition from a cited product label, for an ingredient CNF has no good match for."""

    label: str  # shown in the app: "Typical label values (<label>)"
    citation: str  # where the values come from; kept in the source file only
    serving_grams: float
    nutrients: dict[str, float | None]  # per 100 g; None = not on the label


def load_label_nutrition(
    path: Path, ingredients: dict[str, IngredientSource], cnf_links: dict[str, CnfLink],
) -> dict[str, LabelNutrition]:
    """seed_key -> label values. Only for ingredients left unlinked in cnf-links.csv."""
    labels: dict[str, LabelNutrition] = {}
    for where, row in read_csv(path, LABEL_NUTRITION_COLUMNS):
        key = row["seed_key"]
        if key not in ingredients:
            raise SeedError(f"{where}: unknown seed_key {key!r}")
        if key in labels:
            raise SeedError(f"{where}: duplicate seed_key {key!r}")
        if cnf_links[key].food_code is not None:
            raise SeedError(f"{where}: {key!r} is linked to a CNF food; leave its cnf-links.csv code blank to use label values")
        for column in ("label", "citation"):
            if not row[column]:
                raise SeedError(f"{where}: {column} is empty")
        nutrients: dict[str, float | None] = {}
        for column, _, _ in CNF_NUTRIENTS:
            text = row[column]
            if not text:
                nutrients[column] = None
                continue
            try:
                value = float(Decimal(text))
            except InvalidOperation:
                raise SeedError(f"{where}: {column} must be a number (got {text!r})") from None
            if not 0 <= value <= MAX_NUTRIENT_PER_100G:
                raise SeedError(f"{where}: {column} must be between 0 and {MAX_NUTRIENT_PER_100G} per 100 g")
            nutrients[column] = value
        labels[key] = LabelNutrition(
            label=row["label"],
            citation=row["citation"],
            serving_grams=parse_positive_number(row["serving_grams"], f"{where} serving_grams"),
            nutrients=nutrients,
        )
    return labels


def load_cuisines(path: Path) -> list[str]:
    seen: dict[str, str] = {}
    for where, row in read_csv(path, CUISINE_COLUMNS):
        name = " ".join(row["name"].split())
        if name.lower() in seen:
            raise SeedError(f"{where}: duplicate cuisine {name!r}")
        seen[name.lower()] = name
    return sorted(seen.values(), key=str.lower)


# Global units and their dimension and base factor, as the app's GlobalUnit
# defines them (Canadian metric cup).
GLOBAL_UNITS = {
    "mg": ("GRAM", 0.001), "g": ("GRAM", 1.0), "kg": ("GRAM", 1000.0),
    "oz": ("GRAM", 28.349523125), "lb": ("GRAM", 453.59237),
    "ml": ("MILLILITRE", 1.0), "l": ("MILLILITRE", 1000.0),
    "tsp": ("MILLILITRE", 5.0), "tbsp": ("MILLILITRE", 15.0), "cup": ("MILLILITRE", 250.0),
}
PLAIN_COUNT_UNIT = "each"
SUBSTITUTION_SOURCE_SEED = "SEED"


def converts_to_base(
    unit: str, ingredient: IngredientSource, units: dict[tuple[str, str], float],
) -> bool:
    """Whether the app's UnitConverter can turn `unit` of `ingredient` into its base unit.

    Mirrors its rules: a global unit of the base unit's dimension; for an
    EACH ingredient its each unit or "each"; one of the ingredient's own
    units; or a global unit bridged through an own unit of the same dimension
    (cup of flour through flour's ml density).
    """
    dimension = GLOBAL_UNITS.get(unit, (None,))[0]
    if dimension == ingredient.base_unit:
        return True
    if ingredient.base_unit == "EACH" and unit in (PLAIN_COUNT_UNIT, ingredient.each_unit_name):
        return True
    own = [u for (key, u) in units if key == ingredient.seed_key]
    if unit in own:
        return True
    return dimension is not None and any(GLOBAL_UNITS.get(u, (None,))[0] == dimension for u in own)


@dataclass(frozen=True)
class SubstitutionPart:
    ingredient: str
    amount: float
    unit: str


@dataclass(frozen=True)
class Substitution:
    seed_key: str
    ingredient: str
    amount: float
    unit: str
    two_way: bool
    note: str | None
    parts: tuple[SubstitutionPart, ...]


def _substitution_amount(
    row: dict[str, str], where: str, ingredients: dict[str, IngredientSource],
    units: dict[tuple[str, str], float],
) -> tuple[str, float, str]:
    """The (ingredient seed_key, amount, unit) of a substitution or part row."""
    key = row["ingredient"]
    ingredient = ingredients.get(key)
    if ingredient is None:
        raise SeedError(f"{where}: unknown ingredient {key!r}")
    amount = parse_positive_number(row["amount"], f"{where} amount")
    unit = normalise_term(row["unit"])
    if not unit:
        raise SeedError(f"{where}: unit is empty (use 'each' for a count)")
    if not converts_to_base(unit, ingredient, units):
        raise SeedError(
            f"{where}: {unit!r} of {key!r} can't be converted to its base unit "
            "(use a unit of its base unit's dimension, or one from units.csv)"
        )
    return key, amount, unit


def load_substitutions(
    path: Path, parts_path: Path, ingredients: dict[str, IngredientSource],
    units: dict[tuple[str, str], float],
) -> dict[str, Substitution]:
    heads: dict[str, tuple[str, dict[str, object]]] = {}
    for where, row in read_csv(path, SUBSTITUTION_COLUMNS):
        key = row["seed_key"]
        if not SEED_KEY_RE.match(key):
            raise SeedError(f"{where}: seed_key {key!r} must be lowercase words joined by '-'")
        if key in heads:
            raise SeedError(f"{where}: duplicate seed_key {key!r}")
        ingredient, amount, unit = _substitution_amount(row, where, ingredients, units)
        heads[key] = (where, {
            "ingredient": ingredient, "amount": amount, "unit": unit,
            "two_way": parse_bool(row["two_way"], where),
            "note": " ".join(row["note"].split()) or None,
        })

    parts: dict[str, list[SubstitutionPart]] = {key: [] for key in heads}
    for where, row in read_csv(parts_path, SUBSTITUTION_PART_COLUMNS):
        key = row["substitution"]
        if key not in heads:
            raise SeedError(f"{where}: unknown substitution {key!r}")
        ingredient, amount, unit = _substitution_amount(row, where, ingredients, units)
        if ingredient == heads[key][1]["ingredient"]:
            raise SeedError(f"{where}: {ingredient!r} is the ingredient {key!r} replaces")
        if any(p.ingredient == ingredient for p in parts[key]):
            raise SeedError(f"{where}: {key!r} already has a part for {ingredient!r}")
        parts[key].append(SubstitutionPart(ingredient, amount, unit))

    substitutions: dict[str, Substitution] = {}
    for key, (where, head) in heads.items():
        if not parts[key]:
            raise SeedError(f"{where}: {key!r} has no parts in {parts_path.name}")
        if head["two_way"] and len(parts[key]) > 1:
            raise SeedError(f"{where}: {key!r} works both ways but has {len(parts[key])} parts (two-way needs one)")
        substitutions[key] = Substitution(
            seed_key=key, parts=tuple(sorted(parts[key], key=lambda p: p.ingredient)), **head,
        )
    return substitutions


def load_seed_version(path: Path) -> int:
    if not path.is_file():
        raise SeedError(f"{path}: missing")
    text = path.read_text(encoding="utf-8").strip()
    if not text.isdigit() or int(text) <= 0:
        raise SeedError(f"{path.name}: must hold a positive whole number, got {text!r}")
    return int(text)


# --------------------------------------------------------------------------
# USDA FoodKeeper (untrusted download)
# --------------------------------------------------------------------------

# FoodKeeper metric -> days per unit. "Hours" is handled separately.
FK_METRIC_DAYS = {"day": 1, "days": 1, "week": 7, "weeks": 7, "month": 30, "months": 30, "year": 365, "years": 365}
FK_STORAGE = (("PANTRY", "Pantry"), ("FRIDGE", "Refrigerate"), ("FREEZER", "Freeze"))
FK_OPENED = (("FRIDGE", "Refrigerate_After_Opening"), ("PANTRY", "Pantry_After_Opening"))


def load_foodkeeper(path: Path) -> dict[int, dict[str, object]]:
    """Product ID -> flat product record, from the FoodKeeper JSON export.

    The export holds {"sheets": [{"name": "Product", "data": [row, ...]}, ...]}
    where each row is a list of single-key objects, e.g. [{"ID": 1}, {"Name": "Butter"}, ...].
    """
    try:
        with path.open(encoding="utf-8") as f:
            doc = json.load(f)
    except FileNotFoundError:
        raise SeedError(f"{path}: missing") from None
    except (json.JSONDecodeError, UnicodeDecodeError, RecursionError) as e:
        raise SeedError(f"{path.name}: not valid JSON ({type(e).__name__}: {e})") from None
    sheets = doc.get("sheets") if isinstance(doc, dict) else None
    if not isinstance(sheets, list):
        raise SeedError(f"{path.name}: expected an object with a 'sheets' list")
    product_sheets = [s for s in sheets if isinstance(s, dict) and s.get("name") == "Product"]
    if len(product_sheets) != 1 or not isinstance(product_sheets[0].get("data"), list):
        raise SeedError(f"{path.name}: expected exactly one 'Product' sheet with a 'data' list")
    products: dict[int, dict[str, object]] = {}
    for n, raw in enumerate(product_sheets[0]["data"]):
        where = f"{path.name} Product row {n}"
        if not isinstance(raw, list) or not all(isinstance(c, dict) for c in raw):
            raise SeedError(f"{where}: expected a list of objects")
        record: dict[str, object] = {}
        for cell in raw:
            record.update(cell)
        pid = _fk_id(record.get("ID"))
        if pid is None:
            raise SeedError(f"{where}: missing integer ID")
        if pid in products:
            raise SeedError(f"{where}: duplicate ID {pid}")
        products[pid] = record
    return products


def _fk_id(value: object) -> int | None:
    """A product ID; the export writes whole numbers as floats (1.0)."""
    if isinstance(value, bool):
        return None
    if isinstance(value, int):
        return value
    if isinstance(value, float) and math.isfinite(value) and value.is_integer():
        return int(value)
    return None


def _fk_number(value: object, where: str) -> float | None:
    if value is None or value == "":
        return None
    if isinstance(value, bool) or not isinstance(value, (int, float)) or not math.isfinite(value):
        raise SeedError(f"{where}: expected a number, got {value!r}")
    return float(value)


def _fk_has_period(record: dict[str, object], prefix: str) -> bool:
    return any(record.get(f"{prefix}_{end}") not in (None, "") for end in ("Min", "Max"))


def foodkeeper_days(record: dict[str, object], prefix: str, where: str) -> int | None:
    """Days for one FoodKeeper period (e.g. prefix "Refrigerate"), lower bound.

    Periods shorter than a day ("2 hours") count as not stored there.
    """
    low = _fk_number(record.get(f"{prefix}_Min"), f"{where} {prefix}_Min")
    high = _fk_number(record.get(f"{prefix}_Max"), f"{where} {prefix}_Max")
    value = low if low is not None else high
    if value is None:
        return None
    metric = record.get(f"{prefix}_Metric")
    metric = metric.strip().lower() if isinstance(metric, str) else ""
    if metric in ("hour", "hours"):
        days = value / 24
    elif metric in FK_METRIC_DAYS:
        days = value * FK_METRIC_DAYS[metric]
    else:
        raise SeedError(f"{where}: unknown {prefix}_Metric {record.get(f'{prefix}_Metric')!r}")
    if not (math.isfinite(days) and days <= MAX_DAYS):
        raise SeedError(f"{where}: {prefix} period {value} {metric} is out of range")
    days = math.floor(days)
    return days if days > 0 else None


@dataclass(frozen=True)
class ShelfLife:
    days: dict[str, int | None]  # PANTRY/FRIDGE/FREEZER
    opened_days: int | None
    opened_location: str | None
    source: str


def resolve_shelf_life(
    ingredient: IngredientSource,
    foodkeeper: dict[int, dict[str, object]],
    health_canada: dict[str, dict[str, int | None]],
    estimates: dict[str, dict[str, int]] | None = None,
) -> ShelfLife:
    """FoodKeeper gives the base values; Health Canada overrides fridge/freezer;
    estimates fill locations neither source has a number for."""
    estimate = (estimates or {}).get(ingredient.seed_key, {})
    days: dict[str, int | None] = {loc: None for loc in LOCATIONS}
    opened_days = opened_location = None
    if ingredient.foodkeeper_id is not None:
        record = foodkeeper.get(ingredient.foodkeeper_id)
        if record is None:
            raise SeedError(f"{ingredient.where}: FoodKeeper has no product {ingredient.foodkeeper_id}")
        where = f"FoodKeeper product {ingredient.foodkeeper_id}"
        for location, prefix in FK_STORAGE:
            # Plain periods are from purchase; DOP_ ("date of purchase") variants
            # are used only when the plain period is absent. A plain period
            # under a day still means "not stored there".
            if _fk_has_period(record, prefix):
                days[location] = foodkeeper_days(record, prefix, where)
            else:
                days[location] = foodkeeper_days(record, f"DOP_{prefix}", where)
        for location, prefix in FK_OPENED:
            value = foodkeeper_days(record, prefix, where)
            if value is not None:
                opened_days, opened_location = value, location
                break
    elif ingredient.seed_key not in health_canada and not estimate:
        raise SeedError(
            f"{ingredient.where}: {ingredient.seed_key!r} needs a foodkeeper_id, a Health Canada row or an estimate"
        )

    source = SOURCE_FOODKEEPER
    if ingredient.seed_key in health_canada:
        days.update(health_canada[ingredient.seed_key])
        source = SOURCE_HEALTH_CANADA
    for location, value in estimate.items():
        if days[location] is not None:
            raise SeedError(
                f"shelf-life-estimates.csv: {ingredient.seed_key!r} already has a {location} shelf life "
                f"({days[location]} days) from its sources; estimates only fill gaps"
            )
        if location in health_canada.get(ingredient.seed_key, {}):
            raise SeedError(
                f"shelf-life-estimates.csv: Health Canada says not to keep {ingredient.seed_key!r} in {location}"
            )
        days[location] = value
        source = SOURCE_ESTIMATE

    if ingredient.never_expires:
        if estimate:
            raise SeedError(f"shelf-life-estimates.csv: {ingredient.seed_key!r} never expires; drop its estimates")
        days = {loc: None for loc in LOCATIONS}
        opened_days = opened_location = None
    elif days[ingredient.usual_location] is None:
        raise SeedError(
            f"{ingredient.where}: {ingredient.seed_key!r} is usually kept in "
            f"{ingredient.usual_location} but has no shelf life there"
        )
    return ShelfLife(days, opened_days, opened_location, source)


# --------------------------------------------------------------------------
# Canadian Nutrient File (untrusted download)
# --------------------------------------------------------------------------


@dataclass(frozen=True)
class CnfFood:
    code: int
    name: str
    nutrients: dict[str, float | None]  # column -> per 100 g
    serving_grams: float | None = None  # typical serving (see pick_cnf_serving)
    serving_label: str | None = None  # its CNF measure, e.g. "30g" or "1 large"


def _read_cnf_csv(path: Path, columns: tuple[str, ...]):
    if not path.is_file():
        raise SeedError(f"{path}: missing")
    try:
        with path.open(encoding=CNF_ENCODING, newline="") as f:
            reader = csv.DictReader(f)
            missing = [c for c in columns if c not in (reader.fieldnames or ())]
            if missing:
                raise SeedError(f"{path.name}: missing columns {', '.join(missing)}")
            for row in reader:
                yield f"{path.name}:{reader.line_num}", row
    except (UnicodeDecodeError, csv.Error) as e:
        raise SeedError(f"{path.name}: can't read CSV ({e})") from None


def _cnf_int(text: str | None, where: str) -> int:
    try:
        return int((text or "").strip())
    except ValueError:
        raise SeedError(f"{where}: expected a whole number, got {text!r}") from None


def load_cnf(directory: Path) -> dict[int, CnfFood]:
    """Food code -> food with the 12 Nutrition Facts nutrients per 100 g and its typical serving."""
    units: dict[int, str] = {}
    for where, row in _read_cnf_csv(directory / CNF_NUTRIENT_NAME_FILE, ("NutrientID", "NutrientUnit")):
        units[_cnf_int(row["NutrientID"], where)] = (row["NutrientUnit"] or "").strip().lower()
    for column, ids, unit in CNF_NUTRIENTS:
        for nid in ids:
            if nid not in units:
                raise SeedError(f"{CNF_NUTRIENT_NAME_FILE}: nutrient {nid} ({column}) missing")
            if units[nid] != unit:
                raise SeedError(f"{CNF_NUTRIENT_NAME_FILE}: nutrient {nid} ({column}) is in {units[nid]!r}, expected {unit!r}")

    foods: dict[int, tuple[int, str]] = {}  # FoodID -> (FoodCode, name)
    codes: set[int] = set()
    for where, row in _read_cnf_csv(directory / CNF_FOOD_FILE, ("FoodID", "FoodCode", "FoodDescription")):
        food_id = _cnf_int(row["FoodID"], where)
        code = _cnf_int(row["FoodCode"], where)
        name = " ".join((row["FoodDescription"] or "").split())
        if not name:
            raise SeedError(f"{where}: empty FoodDescription")
        if food_id in foods or code in codes:
            raise SeedError(f"{where}: duplicate FoodID {food_id} / FoodCode {code}")
        foods[food_id] = (code, name)
        codes.add(code)

    amounts: dict[int, dict[int, Decimal]] = {}
    for where, row in _read_cnf_csv(directory / CNF_NUTRIENT_AMOUNT_FILE, ("FoodID", "NutrientID", "NutrientValue")):
        nid = _cnf_int(row["NutrientID"], where)
        if nid not in CNF_NUTRIENT_IDS:
            continue
        food_id = _cnf_int(row["FoodID"], where)
        if food_id not in foods:
            raise SeedError(f"{where}: unknown FoodID {food_id}")
        try:
            value = Decimal((row["NutrientValue"] or "").strip())
        except InvalidOperation:
            raise SeedError(f"{where}: can't read NutrientValue {row['NutrientValue']!r}") from None
        if not (value.is_finite() and 0 <= value <= MAX_NUTRIENT_PER_100G):
            raise SeedError(f"{where}: NutrientValue must be between 0 and {MAX_NUTRIENT_PER_100G}, got {value}")
        per_food = amounts.setdefault(food_id, {})
        if nid in per_food:
            raise SeedError(f"{where}: duplicate nutrient {nid} for FoodID {food_id}")
        per_food[nid] = value

    servings = load_cnf_servings(directory, set(foods))
    result: dict[int, CnfFood] = {}
    for food_id, (code, name) in foods.items():
        values = amounts.get(food_id, {})
        nutrients: dict[str, float | None] = {}
        for column, ids, _ in CNF_NUTRIENTS:
            if ids[0] not in values:
                nutrients[column] = None
            else:
                nutrients[column] = float(sum(values.get(i, Decimal(0)) for i in ids))
        serving = servings.get(food_id)
        result[code] = CnfFood(
            code, name, nutrients,
            serving_grams=serving[0] if serving else None,
            serving_label=serving[1] if serving else None,
        )
    return result


def pick_cnf_serving(measures: list[tuple[int, str, Decimal]]) -> tuple[float, str] | None:
    """The typical serving from one food's named measures (MeasureID, description, factor).

    In order: the reference amount (a bare-gram measure; the highest
    MeasureID if there are several, as that is the newer one), else the
    lowest-MeasureID bare-ml measure other than 100ml, else the lowest
    MeasureID. Grams are rounded to 0.1 g.
    """
    if not measures:
        return None
    ordered = sorted(measures)
    grams = [m for m in ordered if CNF_GRAM_MEASURE_RE.match(m[1])]
    mls = [m for m in ordered if CNF_ML_MEASURE_RE.match(m[1]) and m[1] != "100ml"]
    _, label, factor = grams[-1] if grams else mls[0] if mls else ordered[0]
    return float(round(factor * 100, 1)), label


def load_cnf_servings(directory: Path, food_ids: set[int]) -> dict[int, tuple[float, str]]:
    """FoodID -> (grams, label) of its typical serving; foods with no named measure are left out."""
    names: dict[int, str] = {}
    for where, row in _read_cnf_csv(directory / CNF_MEASURE_NAME_FILE, ("MeasureID", "MeasureDescription")):
        measure_id = _cnf_int(row["MeasureID"], where)
        if measure_id in names:
            raise SeedError(f"{where}: duplicate MeasureID {measure_id}")
        label = " ".join((row["MeasureDescription"] or "").split())
        if label:
            names[measure_id] = label

    measures: dict[int, list[tuple[int, str, Decimal]]] = {}
    seen: set[tuple[int, int]] = set()
    for where, row in _read_cnf_csv(
        directory / CNF_CONVERSION_FACTOR_FILE, ("FoodID", "MeasureID", "ConversionFactorValue"),
    ):
        food_id = _cnf_int(row["FoodID"], where)
        measure_id = _cnf_int(row["MeasureID"], where)
        if food_id not in food_ids:
            raise SeedError(f"{where}: unknown FoodID {food_id}")
        if (food_id, measure_id) in seen:
            raise SeedError(f"{where}: duplicate measure {measure_id} for FoodID {food_id}")
        seen.add((food_id, measure_id))
        try:
            factor = Decimal((row["ConversionFactorValue"] or "").strip())
        except InvalidOperation:
            raise SeedError(f"{where}: can't read ConversionFactorValue {row['ConversionFactorValue']!r}") from None
        if not (factor.is_finite() and 0 < factor <= MAX_CNF_CONVERSION_FACTOR):
            raise SeedError(
                f"{where}: ConversionFactorValue must be above 0 and at most {MAX_CNF_CONVERSION_FACTOR}, got {factor}"
            )
        if measure_id not in names:
            continue  # CNF lists a few factors for measures it has no name for
        measures.setdefault(food_id, []).append((measure_id, names[measure_id], factor))

    servings: dict[int, tuple[float, str]] = {}
    for food_id, food_measures in measures.items():
        serving = pick_cnf_serving(food_measures)
        if serving is not None:
            servings[food_id] = serving
    return servings


# --------------------------------------------------------------------------
# Build
# --------------------------------------------------------------------------


@dataclass(frozen=True)
class Seed:
    version: int
    categories: dict[str, Category]
    ingredients: dict[str, IngredientSource]
    shelf_lives: dict[str, ShelfLife]
    aliases: dict[str, str]
    units: dict[tuple[str, str], float]
    cnf_links: dict[str, CnfLink]
    label_nutrition: dict[str, LabelNutrition]
    cnf_foods: dict[int, CnfFood]
    cuisines: list[str]
    substitutions: dict[str, Substitution]


def has_gram_path(ingredient: IngredientSource, units: dict[tuple[str, str], float]) -> bool:
    """Whether an amount of `ingredient` converts to grams: a GRAM base, or an own g/kg/oz/lb unit."""
    if ingredient.base_unit == "GRAM":
        return True
    return any(
        key == ingredient.seed_key and GLOBAL_UNITS.get(unit, (None,))[0] == "GRAM"
        for (key, unit) in units
    )


def check_gram_paths(
    ingredients: dict[str, IngredientSource],
    units: dict[tuple[str, str], float],
    cnf_links: dict[str, CnfLink],
    label_nutrition: dict[str, LabelNutrition],
) -> None:
    """Every ingredient with nutrition must convert to grams; nutrition is per 100 g and has no 1 g/ml fallback."""
    with_nutrition = {key for key, link in cnf_links.items() if link.food_code is not None} | set(label_nutrition)
    missing = sorted(key for key in with_nutrition if not has_gram_path(ingredients[key], units))
    if missing:
        raise SeedError(
            f"units.csv: no gram conversion for {', '.join(missing)} "
            "(it has nutrition, so it needs base unit GRAM or a g/kg/oz/lb row)"
        )


def load_seed(seed_dir: Path) -> Seed:
    categories = load_categories(seed_dir / "categories.csv")
    ingredients = load_ingredients(seed_dir / "ingredients.csv", categories)
    health_canada = load_health_canada(seed_dir / "health-canada.csv", ingredients)
    estimates = load_estimates(seed_dir / "shelf-life-estimates.csv", ingredients)
    foodkeeper = load_foodkeeper(seed_dir / "external" / "foodkeeper.json")
    shelf_lives = {
        key: resolve_shelf_life(ingredient, foodkeeper, health_canada, estimates)
        for key, ingredient in ingredients.items()
    }
    cnf_links = load_cnf_links(seed_dir / "cnf-links.csv", ingredients)
    cnf_foods = load_cnf(seed_dir / "external" / "cnf")
    for key, link in cnf_links.items():
        if link.food_code is not None and link.food_code not in cnf_foods:
            raise SeedError(f"cnf-links.csv: {key!r} links CNF food code {link.food_code}, which isn't in the CNF files")
    label_nutrition = load_label_nutrition(seed_dir / "label-nutrition.csv", ingredients, cnf_links)
    units = load_units(seed_dir / "units.csv", ingredients)
    check_gram_paths(ingredients, units, cnf_links, label_nutrition)
    return Seed(
        version=load_seed_version(seed_dir / "VERSION"),
        categories=categories,
        ingredients=ingredients,
        shelf_lives=shelf_lives,
        aliases=load_aliases(seed_dir / "aliases.csv", ingredients),
        units=units,
        cnf_links=cnf_links,
        label_nutrition=label_nutrition,
        cnf_foods=cnf_foods,
        cuisines=load_cuisines(seed_dir / "cuisines.csv"),
        substitutions=load_substitutions(
            seed_dir / "substitutions.csv", seed_dir / "substitution_parts.csv", ingredients, units,
        ),
    )


NUTRIENT_COLUMNS = tuple(column for column, _, _ in CNF_NUTRIENTS)


def write_database(seed: Seed, path: Path) -> None:
    """Write the seed to a new SQLite file at `path` (must not exist)."""
    con = sqlite3.connect(path, isolation_level=None)
    try:
        con.execute("PRAGMA page_size = 4096")
        con.execute("PRAGMA encoding = 'UTF-8'")
        con.execute("PRAGMA journal_mode = DELETE")
        con.execute("PRAGMA foreign_keys = ON")
        con.executescript(SCHEMA_SQL.read_text(encoding="utf-8"))
        con.execute("BEGIN")

        category_ids: dict[str, int] = {}
        for cid, cat in enumerate(sorted(seed.categories.values(), key=lambda c: c.sort_order), start=1):
            category_ids[cat.name] = cid
            con.execute(
                "INSERT INTO category (id, name, sort_order, default_tracking_mode, default_base_unit, "
                "default_location, default_pantry_days, default_fridge_days, default_freezer_days) "
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                (cid, cat.name, cat.sort_order, cat.default_tracking_mode, cat.default_base_unit,
                 cat.default_location, cat.default_pantry_days, cat.default_fridge_days, cat.default_freezer_days),
            )

        # Ids follow seed_key order so they don't depend on row order in the CSV.
        ingredient_ids: dict[str, int] = {}
        for iid, key in enumerate(sorted(seed.ingredients), start=1):
            ingredient_ids[key] = iid
            ing = seed.ingredients[key]
            life = seed.shelf_lives[key]
            con.execute(
                "INSERT INTO ingredient (id, name, category_id, tracking_mode, base_unit, each_unit_name, "
                "usual_location, pantry_days, fridge_days, freezer_days, opened_days, opened_location, "
                "never_expires, shelf_life_source, protein, keep_stocked_min, seed_key, user_modified) "
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NULL, ?, 0)",
                (iid, ing.name, category_ids[ing.category], ing.tracking_mode, ing.base_unit,
                 ing.each_unit_name, ing.usual_location, life.days["PANTRY"], life.days["FRIDGE"],
                 life.days["FREEZER"], life.opened_days, life.opened_location, int(ing.never_expires),
                 life.source, ing.protein, key),
            )

        for alias in sorted(seed.aliases):
            con.execute(
                "INSERT INTO ingredient_alias (ingredient_id, alias, is_seeded) VALUES (?, ?, 1)",
                (ingredient_ids[seed.aliases[alias]], alias),
            )

        for key, unit in sorted(seed.units):
            con.execute(
                "INSERT INTO ingredient_unit (ingredient_id, unit, factor, is_seeded) VALUES (?, ?, ?, 1)",
                (ingredient_ids[key], unit, seed.units[(key, unit)]),
            )

        for key in sorted(seed.cnf_links, key=ingredient_ids.__getitem__):
            link = seed.cnf_links[key]
            if link.food_code is None:
                label = seed.label_nutrition.get(key)
                if label is None:
                    continue  # intentionally unlinked: no nutrition row
                con.execute(
                    f"INSERT INTO ingredient_nutrition (ingredient_id, cnf_food_code, cnf_food_name, serving_grams, "
                    f"{', '.join(NUTRIENT_COLUMNS)}, source) "
                    f"VALUES (?, NULL, ?, ?, {', '.join('?' * len(NUTRIENT_COLUMNS))}, ?)",
                    (ingredient_ids[key], label.label, label.serving_grams,
                     *(label.nutrients[c] for c in NUTRIENT_COLUMNS), NUTRITION_SOURCE_SEED_LABEL),
                )
                continue
            food = seed.cnf_foods[link.food_code]
            con.execute(
                f"INSERT INTO ingredient_nutrition (ingredient_id, cnf_food_code, cnf_food_name, serving_grams, "
                f"{', '.join(NUTRIENT_COLUMNS)}, source) "
                f"VALUES (?, ?, ?, ?, {', '.join('?' * len(NUTRIENT_COLUMNS))}, ?)",
                (ingredient_ids[key], food.code, food.name,
                 link.serving_grams if link.serving_grams is not None else food.serving_grams,
                 *(food.nutrients[c] for c in NUTRIENT_COLUMNS), NUTRITION_SOURCE_SEED),
            )

        for cuisine_id, name in enumerate(seed.cuisines, start=1):
            con.execute("INSERT INTO cuisine (id, name, is_seeded) VALUES (?, ?, 1)", (cuisine_id, name))

        # Ids follow seed_key order, like ingredients; parts follow their ingredient's seed_key.
        part_id = 0
        for sid, key in enumerate(sorted(seed.substitutions), start=1):
            sub = seed.substitutions[key]
            con.execute(
                "INSERT INTO substitution (id, ingredient_id, original_amount, original_unit, two_way, note, "
                "source, seed_key, hidden) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0)",
                (sid, ingredient_ids[sub.ingredient], sub.amount, sub.unit, int(sub.two_way), sub.note,
                 SUBSTITUTION_SOURCE_SEED, key),
            )
            for part in sub.parts:
                part_id += 1
                con.execute(
                    "INSERT INTO substitution_part (id, substitution_id, ingredient_id, amount, unit) "
                    "VALUES (?, ?, ?, ?, ?)",
                    (part_id, sid, ingredient_ids[part.ingredient], part.amount, part.unit),
                )

        aliases_by_key: dict[str, list[str]] = {}
        for alias, key in seed.aliases.items():
            aliases_by_key.setdefault(key, []).append(alias)
        for key, iid in sorted(ingredient_ids.items(), key=lambda kv: kv[1]):
            con.execute(
                "INSERT INTO ingredient_fts (rowid, name, aliases) VALUES (?, ?, ?)",
                (iid, seed.ingredients[key].name, ", ".join(sorted(aliases_by_key.get(key, [])))),
            )

        con.execute("INSERT INTO seed_version (version) VALUES (?)", (seed.version,))

        for code in sorted(seed.cnf_foods):
            food = seed.cnf_foods[code]
            con.execute(
                f"INSERT INTO cnf_food (food_code, name, {', '.join(NUTRIENT_COLUMNS)}, serving_grams, serving_label) "
                f"VALUES (?, ?, {', '.join('?' * len(NUTRIENT_COLUMNS))}, ?, ?)",
                (food.code, food.name, *(food.nutrients[c] for c in NUTRIENT_COLUMNS),
                 food.serving_grams, food.serving_label),
            )

        con.execute("COMMIT")
        con.execute("INSERT INTO ingredient_fts (ingredient_fts) VALUES ('optimize')")
        problems = con.execute("PRAGMA foreign_key_check").fetchall()
        if problems:
            raise SeedError(f"foreign key problems in the built database: {problems}")
        con.execute("VACUUM")
    finally:
        con.close()

    with path.open("r+b") as f:
        f.seek(HEADER_VERSION_OFFSET)
        f.write(struct.pack(">I", HEADER_VERSION_VALUE))


def build_bytes(seed_dir: Path) -> bytes:
    """Build the seed database and return its bytes."""
    seed = load_seed(seed_dir)
    with tempfile.TemporaryDirectory() as tmp:
        db = Path(tmp) / "sous-seed.db"
        write_database(seed, db)
        return db.read_bytes()


def database_contents(data: bytes) -> list[tuple]:
    """Everything stored in a database, independent of its page layout.

    Different SQLite versions can lay the same content out differently on
    disk, so --check falls back to comparing this when the bytes differ.
    """
    with tempfile.TemporaryDirectory() as tmp:
        path = Path(tmp) / "db"
        path.write_bytes(data)
        con = sqlite3.connect(f"file:{path}?mode=ro", uri=True)
        try:
            contents: list[tuple] = [
                ("pragma", name, con.execute(f"PRAGMA {name}").fetchone()[0])
                for name in ("user_version", "page_size", "encoding")
            ]
            schema = con.execute(
                "SELECT type, name, tbl_name, sql FROM sqlite_master ORDER BY type, name"
            ).fetchall()
            contents += [("schema", *row) for row in schema]
            virtual = [n for k, n, _, sql in schema if k == "table" and (sql or "").upper().startswith("CREATE VIRTUAL")]
            for kind, name, _, _ in schema:
                if kind != "table" or any(name.startswith(f"{v}_") for v in virtual):
                    continue  # compare FTS tables by their rows, not their on-disk segments
                quoted = name.replace('"', '""')
                rows = con.execute(f'SELECT rowid, * FROM "{quoted}" ORDER BY rowid').fetchall()
                contents += [("row", name, *row) for row in rows]
            return contents
        finally:
            con.close()


def is_up_to_date(committed: Path, data: bytes) -> bool:
    if not committed.is_file():
        return False
    current = committed.read_bytes()
    return current == data or database_contents(current) == database_contents(data)


def print_links(seed_dir: Path) -> None:
    """Show what every hand-keyed external id resolves to, for proofreading."""
    seed = load_seed(seed_dir)
    foodkeeper = load_foodkeeper(seed_dir / "external" / "foodkeeper.json")
    print("seed_key\tname\tfoodkeeper\tcnf")
    for key in sorted(seed.ingredients):
        ing = seed.ingredients[key]
        fk = "-"
        if ing.foodkeeper_id is not None:
            record = foodkeeper[ing.foodkeeper_id]
            fk = f"{ing.foodkeeper_id}: " + ", ".join(
                str(record[f]) for f in ("Name", "Name_subtitle") if record.get(f))
        link = seed.cnf_links[key]
        if link.food_code is not None:
            cnf = f"{link.food_code}: {seed.cnf_foods[link.food_code].name}"
        elif key in seed.label_nutrition:
            cnf = f"(label) {seed.label_nutrition[key].label}"
        else:
            cnf = "(unlinked)"
        print(f"{key}\t{ing.name}\t{fk}\t{cnf}")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--seed-dir", type=Path, default=DEFAULT_SEED_DIR, help="seed source directory")
    parser.add_argument("--out", type=Path, default=DEFAULT_OUT, help="database file to write")
    parser.add_argument("--check", action="store_true", help="don't write; exit 1 if --out is out of date")
    parser.add_argument("--links", action="store_true",
                        help="list each ingredient with the FoodKeeper product and CNF food it is linked to")
    args = parser.parse_args(argv)

    if args.links:
        try:
            print_links(args.seed_dir)
        except SeedError as e:
            print(f"seed error: {e}", file=sys.stderr)
            return 2
        return 0

    try:
        data = build_bytes(args.seed_dir)
    except SeedError as e:
        print(f"seed error: {e}", file=sys.stderr)
        return 2

    if args.check:
        if not is_up_to_date(args.out, data):
            print(f"{args.out} is out of date: run python3 tools/build_seed.py and commit the result", file=sys.stderr)
            return 1
        print(f"{args.out} is up to date")
        return 0

    args.out.parent.mkdir(parents=True, exist_ok=True)
    tmp_out = args.out.with_name(args.out.name + ".tmp")
    tmp_out.write_bytes(data)
    tmp_out.replace(args.out)
    print(f"wrote {args.out} ({len(data)} bytes)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
