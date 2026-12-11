#!/usr/bin/env python3
"""Copy the Canadian Nutrient File CSVs the seed build needs, trimmed down.

The full CNF download is ~30 MB, mostly NUTRIENT AMOUNT.csv with ~150
nutrients per food. The seed only uses the 12 Nutrition Facts nutrients and
the household measures (for typical servings), so this keeps FOOD NAME.csv,
NUTRIENT NAME.csv and NUTRIENT AMOUNT.csv with just those nutrient rows, and
CONVERSION FACTOR.csv and MEASURE NAME.csv with just the kept foods' measures. The output keeps the original columns and encoding,
so build_seed.py reads it the same way as the full download.

Usage:
    python3 -I tools/trim_cnf.py <unzipped CNF dir> seed/external/cnf
    python3 -I tools/trim_cnf.py <unzipped CNF dir> seed/external/cnf --food-codes 2394,841

--food-codes keeps only those foods (for small test datasets).
"""

from __future__ import annotations

import argparse
import csv
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from build_seed import (  # noqa: E402
    CNF_CONVERSION_FACTOR_FILE,
    CNF_ENCODING,
    CNF_FOOD_FILE,
    CNF_MEASURE_NAME_FILE,
    CNF_NUTRIENT_AMOUNT_FILE,
    CNF_NUTRIENT_IDS,
    CNF_NUTRIENT_NAME_FILE,
)


def _copy(src: Path, dest: Path, keep) -> int:
    kept = 0
    with src.open(encoding=CNF_ENCODING, newline="") as fin, dest.open("w", encoding=CNF_ENCODING, newline="") as fout:
        reader = csv.reader(fin)
        writer = csv.writer(fout, lineterminator="\r\n")
        header = next(reader)
        writer.writerow(header)
        for row in reader:
            if keep(dict(zip(header, row))):
                writer.writerow(row)
                kept += 1
    return kept


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("source", type=Path, help="directory with the unzipped CNF CSVs")
    parser.add_argument("dest", type=Path, help="directory to write the trimmed CSVs to")
    parser.add_argument("--food-codes", help="comma-separated CNF food codes to keep (default: all)")
    args = parser.parse_args(argv)

    codes = {int(c) for c in args.food_codes.split(",")} if args.food_codes else None
    args.dest.mkdir(parents=True, exist_ok=True)

    food_ids: set[str] = set()

    def keep_food(row: dict[str, str]) -> bool:
        if codes is None or int(row["FoodCode"]) in codes:
            food_ids.add(row["FoodID"])
            return True
        return False

    wanted = {str(i) for i in CNF_NUTRIENT_IDS}
    foods = _copy(args.source / CNF_FOOD_FILE, args.dest / CNF_FOOD_FILE, keep_food)
    if codes is not None and foods != len(codes):
        print(f"warning: kept {foods} foods but {len(codes)} codes were requested", file=sys.stderr)
    _copy(args.source / CNF_NUTRIENT_NAME_FILE, args.dest / CNF_NUTRIENT_NAME_FILE,
          lambda r: r["NutrientID"] in wanted)
    amounts = _copy(args.source / CNF_NUTRIENT_AMOUNT_FILE, args.dest / CNF_NUTRIENT_AMOUNT_FILE,
                    lambda r: r["NutrientID"] in wanted and r["FoodID"] in food_ids)
    measure_ids: set[str] = set()

    def keep_factor(row: dict[str, str]) -> bool:
        if row["FoodID"] in food_ids:
            measure_ids.add(row["MeasureID"])
            return True
        return False

    factors = _copy(args.source / CNF_CONVERSION_FACTOR_FILE, args.dest / CNF_CONVERSION_FACTOR_FILE, keep_factor)
    measures = _copy(args.source / CNF_MEASURE_NAME_FILE, args.dest / CNF_MEASURE_NAME_FILE,
                     lambda r: r["MeasureID"] in measure_ids)
    print(f"kept {foods} foods, {amounts} nutrient amounts, {factors} conversion factors, {measures} measures")
    return 0


if __name__ == "__main__":
    sys.exit(main())
