#!/usr/bin/env python3
"""Validate docs/data/boards.csv against the schema in docs/AI_INSTRUCTIONS.md."""
import csv, re, sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CSV = ROOT / "data" / "boards.csv"
FIELDS = ["id", "name", "manufacturer", "category", "mcu", "voltage", "description", "usage",
          "pinout", "specs", "interfaces", "tags", "photo", "datasheet", "notes", "updated"]

errors = []
with CSV.open(newline="", encoding="utf-8") as f:
    raw = f.read()
if raw.startswith("﻿"):
    errors.append("file starts with a BOM")
rows = list(csv.reader(raw.lstrip("﻿").splitlines(keepends=True)))
if not rows or rows[0] != FIELDS:
    errors.append(f"header must be exactly: {','.join(FIELDS)}")
seen = set()
for n, row in enumerate(rows[1:], start=2):
    if not any(c.strip() for c in row):
        continue
    if len(row) != len(FIELDS):
        errors.append(f"row starting line ~{n}: {len(row)} columns, expected {len(FIELDS)} (check quoting)")
        continue
    b = dict(zip(FIELDS, row))
    if not re.fullmatch(r"[a-z0-9]+(-[a-z0-9]+)*", b["id"]):
        errors.append(f"id {b['id']!r}: must be lowercase-with-dashes")
    if b["id"] in seen:
        errors.append(f"id {b['id']!r}: duplicate")
    seen.add(b["id"])
    if not b["name"].strip():
        errors.append(f"id {b['id']!r}: name is empty")
    if b["updated"] and not re.fullmatch(r"\d{4}-\d{2}-\d{2}", b["updated"]):
        errors.append(f"id {b['id']!r}: updated must be YYYY-MM-DD")
    p = b["photo"]
    if p and not re.match(r"https?://", p) and not (CSV.parent / p).exists():
        print(f"warning: id {b['id']!r}: photo file {p} not found", file=sys.stderr)

if errors:
    print("\n".join("ERROR: " + e for e in errors))
    sys.exit(1)
print(f"OK — {len(seen)} boards")
