#!/usr/bin/env python3
"""Quick sanity check of config/ without Gradle: JSON parses, codes are unique,
survey sets name existing surveys. The full validation (scales, scores,
constraints, licence rules) runs in the unit tests: ./gradlew :core:testDebugUnitTest
"""
import glob
import json
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
errors, codes = [], {}
for path in sorted(glob.glob(os.path.join(ROOT, "config", "surveys", "*.json"))):
    name = os.path.basename(path)
    try:
        d = json.load(open(path, encoding="utf-8"))
    except json.JSONDecodeError as e:
        errors.append(f"{name}: not valid JSON ({e})")
        continue
    code = d.get("code")
    if not code:
        errors.append(f"{name}: missing 'code'")
    elif code in codes:
        errors.append(f"{name}: code '{code}' already used by {codes[code]}")
    else:
        codes[code] = name
    if name != f"{code}.json":
        errors.append(f"{name}: file name should be {code}.json")
sets = json.load(open(os.path.join(ROOT, "config", "survey-sets.json"), encoding="utf-8"))["sets"]
for s in sets:
    for c in s.get("surveys", []):
        if c not in codes:
            errors.append(f"survey-sets.json: set '{s.get('id')}' names unknown survey '{c}'")
json.load(open(os.path.join(ROOT, "config", "clinic.json"), encoding="utf-8"))
print("\n".join(errors) or f"OK: {len(codes)} surveys, {len(sets)} sets")
sys.exit(1 if errors else 0)
