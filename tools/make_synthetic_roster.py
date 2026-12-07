#!/usr/bin/env python3
"""Write a synthetic (made-up) roster CSV for testing. Never use real patients.

    python3 tools/make_synthetic_roster.py                      # today, 12 patients
    python3 tools/make_synthetic_roster.py --date 2025-01-06 --count 30 --out examples/

Patient IDs are T0001, T0002, ...; names come from a fixed list of obviously
fictional names. Survey sets are drawn from config/survey-sets.json, so the
file always matches your configuration.
"""
import argparse
import csv
import datetime
import json
import os
import random

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
FIRST = ["Alice", "Ben", "Cara", "Dan", "Eve", "Finn", "Gina", "Hugo", "Iris", "Jon", "Kai", "Lena", "Max", "Nia", "Omar", "Pia"]
CLINICIANS = ["Dr. Kim", "Dr. Lee", "Dr. Park"]


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--date", default=datetime.date.today().isoformat(), help="clinic date, YYYY-MM-DD")
    ap.add_argument("--count", type=int, default=12)
    ap.add_argument("--out", default=".", help="output folder")
    ap.add_argument("--seed", type=int, default=1)
    args = ap.parse_args()

    sets = [s["id"] for s in json.load(open(os.path.join(ROOT, "config", "survey-sets.json"), encoding="utf-8"))["sets"]]
    rnd = random.Random(args.seed)
    path = os.path.join(args.out, f"{args.date}_roster.csv")
    with open(path, "w", newline="", encoding="utf-8") as f:
        w = csv.writer(f)
        w.writerow(["patient_id", "name", "survey_set", "clinic_date", "clinician", "language"])
        for i in range(1, args.count + 1):
            w.writerow([f"T{i:04d}", f"{FIRST[(i - 1) % len(FIRST)]} Test", rnd.choice(sets), args.date,
                        rnd.choice(CLINICIANS), rnd.choice(["en", "ko", ""])])
    print(path)


if __name__ == "__main__":
    main()
