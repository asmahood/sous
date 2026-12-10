"""Compare the seed's catalog tables with Room's exported schema.

Room exports its schema to app/schemas/<database class>/<version>.json.
Until that file exists this test is skipped. Once it does, every table that
is both in tools/seed_schema.sql and a Room entity (newest version) must
match: column names, types, NOT NULL, primary key, default values, foreign
keys and indexes. Column order doesn't matter.
"""

import json
import sqlite3

import pytest

import build_seed as bs

SCHEMAS_DIR = bs.REPO_ROOT / "app" / "schemas"


def room_schema_file():
    """The newest exported schema version, or None."""
    exports = [p for p in SCHEMAS_DIR.glob("*/*.json") if p.stem.isdigit()] if SCHEMAS_DIR.is_dir() else []
    return max(exports, key=lambda p: int(p.stem)) if exports else None


def room_database(path=None) -> sqlite3.Connection:
    path = path or room_schema_file()
    if path is None:
        pytest.skip("no Room schema export under app/schemas/ yet")
    doc = json.loads(path.read_text(encoding="utf-8"))
    con = sqlite3.connect(":memory:")
    for entity in doc["database"]["entities"]:
        con.execute(entity["createSql"].replace("${TABLE_NAME}", entity["tableName"]))
        for index in entity.get("indices", []):
            con.execute(index["createSql"].replace("${TABLE_NAME}", entity["tableName"]))
    return con


def seed_database() -> sqlite3.Connection:
    con = sqlite3.connect(":memory:")
    con.executescript(bs.SCHEMA_SQL.read_text(encoding="utf-8"))
    return con


def tables(con):
    return {
        name for (name,) in con.execute(
            "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' "
            "AND name NOT LIKE '%_segments' AND name NOT LIKE '%_segdir' AND name NOT LIKE '%_docsize' "
            "AND name NOT LIKE '%_stat' AND name NOT LIKE '%_content'"
        )
    }


def describe(con, table):
    columns = {
        name: (type_.upper(), notnull, default, pk)
        for _, name, type_, notnull, default, pk in con.execute(f"PRAGMA table_info(`{table}`)")
    }
    foreign_keys = {
        (row[2], row[3], row[4], row[5], row[6])
        for row in con.execute(f"PRAGMA foreign_key_list(`{table}`)")
    }
    indexes = set()
    for _, name, unique, origin, _ in con.execute(f"PRAGMA index_list(`{table}`)"):
        if origin != "c":
            continue  # automatic indexes for PRIMARY KEY / UNIQUE constraints
        cols = tuple(r[2] for r in con.execute(f"PRAGMA index_info(`{name}`)"))
        indexes.add((name, unique, cols))
    return columns, foreign_keys, indexes


def assert_catalog_matches(room):
    seed = seed_database()
    shared = sorted(tables(room) & tables(seed))
    expected_catalog = {
        "category", "ingredient", "ingredient_alias", "ingredient_unit",
        "ingredient_nutrition", "cuisine", "ingredient_fts", "substitution", "substitution_part",
    }
    missing = expected_catalog - set(shared)
    assert not missing, f"Room schema has no entity for {sorted(missing)}"
    for table in shared:
        assert describe(seed, table) == describe(room, table), f"table {table} differs from the Room entity"


def test_catalog_tables_match_room_schema():
    assert_catalog_matches(room_database())


# -- the comparison itself, against a fake Room export ---------------------------

def fake_export(tmp_path, edit=lambda sql: sql):
    """A Room-style export built from seed_schema.sql, optionally edited."""
    con = seed_database()
    entities = []
    for (table,) in con.execute("SELECT name FROM sqlite_master WHERE type = 'table' AND sql IS NOT NULL "
                                "AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'ingredient_fts_%'"):
        sql = con.execute("SELECT sql FROM sqlite_master WHERE name = ?", (table,)).fetchone()[0]
        indices = [
            {"createSql": s.replace(f"`{table}`", "`${TABLE_NAME}`")}
            for (s,) in con.execute(
                "SELECT sql FROM sqlite_master WHERE type = 'index' AND tbl_name = ? AND sql IS NOT NULL", (table,))
        ]
        create = sql.replace(f"`{table}`", "`${TABLE_NAME}`", 1)
        entities.append({"tableName": table, "createSql": edit(create), "indices": indices})
    path = tmp_path / "com.example.SousDatabase" / "1.json"
    path.parent.mkdir()
    path.write_text(json.dumps({"database": {"version": 1, "entities": entities}}))
    return path


def test_comparison_accepts_identical_schema(tmp_path):
    assert_catalog_matches(room_database(fake_export(tmp_path)))


def test_comparison_catches_nullability_drift(tmp_path):
    path = fake_export(tmp_path, lambda sql: sql.replace("`each_unit_name` TEXT,", "`each_unit_name` TEXT NOT NULL,"))
    with pytest.raises(AssertionError, match="ingredient"):
        assert_catalog_matches(room_database(path))
