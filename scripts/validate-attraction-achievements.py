#!/usr/bin/env python3
"""Validate the approved attraction-achievement catalogue (TSV + seven locale property files)."""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CATALOGUE = ROOT / "backend/src/main/resources/catalogue"
SLUG = re.compile(r"[a-z0-9]+(?:-[a-z0-9]+)*")
LOCALES = ("en", "pl", "de", "es", "fr", "it", "pt")
TIERS = ("COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC")


def parse_properties(text):
    result = {}
    for line in text.splitlines():
        if not line.strip() or line.lstrip()[0] in "#!":
            continue
        key, sep, value = line.partition("=")
        if not sep or not key.strip():
            raise ValueError(f"Invalid properties line: {line!r}")
        if key.strip() in result:
            raise ValueError(f"Duplicate properties key: {key.strip()}")
        result[key.strip()] = value.strip()
    return result


def validate(rows, parents, copy):
    """rows: [(parent, slug, tier)], parents: known attraction slugs, copy: {locale: {key: text}}."""
    if not rows:
        raise ValueError("Expected a nonempty achievements list")
    seen = set()
    for parent, slug, tier in rows:
        if tier not in TIERS:
            raise ValueError(f"Invalid tier {tier!r} for {(parent, slug)}")
        if parent not in parents:
            raise ValueError(f"Unknown parent: {parent}")
        if not SLUG.fullmatch(slug):
            raise ValueError(f"Invalid achievement slug: {slug}")
        if (parent, slug) in seen:
            raise ValueError(f"Duplicate achievement: {(parent, slug)}")
        seen.add((parent, slug))
        for locale in LOCALES:
            for field in ("title", "criterion"):
                if not copy.get(locale, {}).get(f"{parent}.{slug}.{field}", "").strip():
                    raise ValueError(f"Missing {locale} {field}: {(parent, slug)}")
    expected = {f"{p}.{s}.{f}" for p, s in seen for f in ("title", "criterion")}
    for locale in LOCALES:
        extra = set(copy.get(locale, {})) - expected
        if extra:
            raise ValueError(f"Unknown {locale} keys: {sorted(extra)}")
    return len(seen)


def main():
    parents = set()
    for path in (CATALOGUE / "sets").glob("*.tsv"):
        lines = path.read_text(encoding="utf-8").splitlines()
        if lines and lines[0].split("\t")[0] == "slug":
            parents.update(line.split("\t")[0] for line in lines[1:] if line.strip())
    lines = (CATALOGUE / "attraction-achievements.tsv").read_text(encoding="utf-8").splitlines()
    if lines[0] != "parent_slug\tachievement_slug\ttier":
        raise ValueError("Unexpected achievements.tsv header")
    rows = [tuple(line.split("\t")) for line in lines[1:] if line.strip()]
    copy = {lang: parse_properties((CATALOGUE / "attraction-achievements-i18n" / f"{lang}.properties").read_text(encoding="utf-8"))
            for lang in LOCALES}
    print(f"Validated {validate(rows, parents, copy)} approved achievements in {len(LOCALES)} locales")


if __name__ == "__main__":
    main()
