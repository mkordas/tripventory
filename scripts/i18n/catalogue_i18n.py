#!/usr/bin/env python3
"""Incremental catalogue localization: plan, apply and validate seven-locale property packs."""
from __future__ import annotations

import argparse
import csv
import datetime
import hashlib
import json
import re
import sys
from dataclasses import dataclass
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
REGISTRY = Path(__file__).resolve().parent / "catalogues.tsv"
GLOSSARY = ROOT / "docs/i18n/glossary.tsv"
LOCALES = ("en", "pl", "de", "es", "fr", "it", "pt")
TARGET_LOCALES = LOCALES[1:]
STATE_COLUMNS = ("key", "locale", "source_sha256", "method", "checked_on")
STATE_FILE = "translation-state.tsv"
STATE_PART_BYTES = 480_000
SAME_AS_SOURCE_FILE = "same-as-source.tsv"
CYRILLIC = re.compile(r"[\u0400-\u04FF]")
CJK = re.compile(r"[\u3040-\u30ff\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff]")
PLACEHOLDER = re.compile(r"\{[^{}]+\}")


class CatalogueI18nError(Exception):
    pass


def sha256_text(text: str) -> str:
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


POLICY = "translation-policy.json"
ENGINE = "google-v3-general-nmt-en-plain-v1"


def load_policy(unit: Path):
    path = unit / POLICY
    if not path.exists():
        return None
    try:
        policy = json.loads(path.read_text(encoding="utf-8"))
        if not isinstance(policy, dict) or set(policy) != {"context", "editorial", "public_prefixes", "attribution_ready"}:
            raise ValueError()
        locales, prefixes = policy["editorial"], policy["public_prefixes"]
        if not (isinstance(locales, list) and "en" in locales and set(locales) <= set(LOCALES)
                and isinstance(prefixes, list) and prefixes
                and all(re.fullmatch(r"[a-zA-Z0-9._-]+", prefix) for prefix in prefixes)
                and re.fullmatch(r"[a-z0-9.-]+", policy["context"])
                and isinstance(policy["attribution_ready"], bool)):
            raise ValueError()
        return policy
    except (ValueError, TypeError) as exc:
        raise CatalogueI18nError(f"{path}: invalid public catalogue translation policy") from exc


def machine_allowed(policy, key, locale):
    return bool(policy and locale in TARGET_LOCALES and locale not in policy["editorial"]
                and key.startswith(tuple(policy["public_prefixes"])))


def cache_id(policy, locale, digest):
    return sha256_text(json.dumps([ENGINE, policy["context"], locale, digest]))


def parse_strict_properties(text: str) -> dict[str, str]:
    result: dict[str, str] = {}
    clean = text.removeprefix("\uFEFF")
    lines = clean.splitlines()
    for index, raw_line in enumerate(lines, 1):
        trimmed = raw_line.lstrip()
        if not trimmed or trimmed[0] in "#!":
            continue
        sep = _find_separator(trimmed)
        if sep <= 0:
            raise CatalogueI18nError(f"Invalid properties entry at line {index}: {raw_line!r}")
        key = _unescape(trimmed[:sep].strip())
        if not key:
            raise CatalogueI18nError(f"Blank properties key at line {index}")
        value = _unescape(trimmed[sep + 1 :].lstrip())
        if key in result:
            raise CatalogueI18nError(f"Duplicate properties key {key!r} at line {index}")
        result[key] = value
    return result


def _find_separator(line: str) -> int:
    escaped = False
    for i, char in enumerate(line):
        if escaped:
            escaped = False
            continue
        if char == "\\":
            escaped = True
        elif char in "=:":
            return i
    return -1


def _unescape(value: str) -> str:
    if "\\" not in value:
        return value
    out: list[str] = []
    i = 0
    while i < len(value):
        char = value[i]
        if char == "\\" and i + 1 < len(value):
            nxt = value[i + 1]
            mapping = {
                "n": "\n",
                "r": "\r",
                "t": "\t",
                "\\": "\\",
                "=": "=",
                ":": ":",
                "#": "#",
                "!": "!",
            }
            if nxt in mapping:
                out.append(mapping[nxt])
                i += 2
            else:
                out.append("\\")
                out.append(nxt)
                i += 2
        else:
            out.append(char)
            i += 1
    return "".join(out)


def word_count(text: str) -> int:
    return len([part for part in re.split(r"\s+", text.strip()) if part])


def field_cap(key: str, catalogue_cap: int) -> int:
    if key.endswith(".name"):
        return 80
    if key.endswith(".description"):
        return 140
    return catalogue_cap


@dataclass(frozen=True)
class CatalogueRoot:
    path: Path
    cap: int
    layout: str  # flat | sharded

    def units(self) -> list[Path]:
        if self.layout == "sharded":
            if not self.path.is_dir():
                return []
            return sorted(p for p in self.path.iterdir() if p.is_dir())
        return [self.path]


def load_registry() -> list[CatalogueRoot]:
    rows = _read_tsv(REGISTRY)
    catalogues: list[CatalogueRoot] = []
    for row in rows:
        rel = row["root"].strip()
        cap = int(row["field_cap"])
        layout = row["layout"].strip().lower()
        if layout not in ("flat", "sharded"):
            raise CatalogueI18nError(f"Unknown layout {layout!r} for {rel}")
        root_path = Path(rel)
        if not root_path.is_absolute():
            root_path = ROOT / rel
        catalogues.append(CatalogueRoot(root_path, cap, layout))
    return catalogues


def _read_tsv(path: Path) -> list[dict[str, str]]:
    text = path.read_text(encoding="utf-8-sig")
    lines = [line for line in text.splitlines() if line.strip() and not line.startswith("#")]
    if not lines:
        return []
    reader = csv.DictReader(lines, delimiter="\t")
    return [{k: (v or "").strip() for k, v in row.items()} for row in reader]


def _write_tsv(path: Path, fieldnames: list[str], rows: list[dict[str, str]]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=fieldnames, delimiter="\t", lineterminator="\n")
        writer.writeheader()
        for row in rows:
            writer.writerow({name: row.get(name, "") for name in fieldnames})


def locale_properties(unit: Path, locale: str) -> Path:
    return unit / f"{locale}.properties"


def read_locale_map(unit: Path, locale: str) -> dict[str, str]:
    path = locale_properties(unit, locale)
    if not path.is_file():
        return {}
    return parse_strict_properties(path.read_text(encoding="utf-8"))


def state_part_paths(unit: Path) -> list[Path]:
    parts = [unit / STATE_FILE, *sorted(unit.glob("translation-state.[0-9][0-9].tsv"))]
    return [path for path in parts if path.is_file()]


def load_state(unit: Path) -> dict[tuple[str, str], dict[str, str]]:
    paths = state_part_paths(unit)
    if not paths:
        return {}
    state: dict[tuple[str, str], dict[str, str]] = {}
    for path in paths:
        for row in _read_tsv(path):
            pair = (row["key"], row["locale"])
            if pair in state:
                raise CatalogueI18nError(f"{path}: duplicate state for {pair}")
            state[pair] = row
    return state


def write_state(unit: Path, rows: list[dict[str, str]]) -> None:
    """Write translation state, splitting across parts to stay under the static-data size guardrail."""
    for row in rows:
        if row.get("method") != "GOOGLE" and (row.get("target_sha256") or row.get("cache_id")):
            raise CatalogueI18nError("Inconsistent machine provenance. Review the original state before writing.")
    columns = STATE_COLUMNS
    if any(row.get("method") == "GOOGLE" for row in rows):
        columns += ("target_sha256", "cache_id")
    unit.mkdir(parents=True, exist_ok=True)
    for stale in unit.glob("translation-state.[0-9][0-9].tsv"):
        stale.unlink()
    ordered = [row for row in rows]
    if not ordered:
        (unit / STATE_FILE).write_text(
            "\t".join(columns) + "\n",
            encoding="utf-8",
        )
        return

    chunks: list[list[dict[str, str]]] = []
    current: list[dict[str, str]] = []
    current_size = len("\t".join(columns)) + 1
    for row in ordered:
        row_size = len("\t".join(row.get(name, "") for name in columns)) + 1
        if current and current_size + row_size > STATE_PART_BYTES:
            chunks.append(current)
            current = []
            current_size = len("\t".join(columns)) + 1
        current.append(row)
        current_size += row_size
    if current:
        chunks.append(current)

    for index, chunk in enumerate(chunks):
        path = unit / STATE_FILE if index == 0 else unit / f"translation-state.{index + 1:02d}.tsv"
        _write_tsv(path, list(columns), chunk)


def load_same_as_source(unit: Path) -> set[str]:
    path = unit / SAME_AS_SOURCE_FILE
    if not path.is_file():
        return set()
    keys: set[str] = set()
    for line in path.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        keys.add(line.split("\t")[0].strip())
    return keys


def load_glossary() -> dict[tuple[str, str], str]:
    if not GLOSSARY.is_file():
        return {}
    rows = _read_tsv(GLOSSARY)
    result: dict[tuple[str, str], str] = {}
    for row in rows:
        term = row["term"]
        locale = row["locale"]
        translation = row["translation"]
        result[(term, locale)] = translation
    return result


def registry_for_unit(unit: Path, catalogues: list[CatalogueRoot]) -> tuple[CatalogueRoot, Path] | None:
    unit = unit.resolve()
    for cat in catalogues:
        cat_path = cat.path.resolve()
        if cat.layout == "flat" and unit == cat_path:
            return cat, unit
        if cat.layout == "sharded" and unit.parent == cat_path:
            return cat, unit
    return None


def resolve_check_units(dirs: list[str], catalogues: list[CatalogueRoot]) -> list[Path]:
    if not dirs:
        units: list[Path] = []
        for cat in catalogues:
            units.extend(cat.units())
        return units
    resolved: list[Path] = []
    for raw in dirs:
        path = Path(raw)
        if not path.is_absolute():
            path = (ROOT / raw).resolve()
        else:
            path = path.resolve()
        if not path.is_dir():
            raise CatalogueI18nError(f"Not a catalogue i18n unit directory: {path}")
        resolved.append(path)
    return resolved


def plan_unit(unit: Path, catalogue_cap: int) -> list[dict[str, str]]:
    english = read_locale_map(unit, "en")
    state = load_state(unit)
    targets = {locale: read_locale_map(unit, locale) for locale in TARGET_LOCALES}
    planned: list[dict[str, str]] = []
    for key, value in sorted(english.items()):
        digest = sha256_text(value)
        for locale in TARGET_LOCALES:
            target = targets[locale]
            row = state.get((key, locale))
            if key not in target or not target[key].strip():
                planned.append({"key": key, "locale": locale, "english": value, "source_sha256": digest})
                continue
            if not row or row.get("source_sha256") != digest:
                planned.append({"key": key, "locale": locale, "english": value, "source_sha256": digest})
    return planned


def bootstrap_unit(unit: Path) -> None:
    if state_part_paths(unit):
        raise CatalogueI18nError(f"{unit}: translation state already exists; use --plan and --apply")
    english = read_locale_map(unit, "en")
    targets = {locale: read_locale_map(unit, locale) for locale in TARGET_LOCALES}
    today = datetime.date.today().isoformat()
    rows: list[dict[str, str]] = []
    same_as_source = load_same_as_source(unit)
    for key, value in sorted(english.items()):
        digest = sha256_text(value)
        for locale in TARGET_LOCALES:
            rows.append(
                {
                    "key": key,
                    "locale": locale,
                    "source_sha256": digest,
                    "method": "LEGACY",
                    "checked_on": today,
                }
            )
            target = targets[locale].get(key, "")
            if target == value and word_count(value) > 3:
                same_as_source.add(key)
    write_state(unit, rows)
    same_path = unit / SAME_AS_SOURCE_FILE
    lines = ["# Keys allowed to match English verbatim in non-English locales."]
    lines.extend(sorted(same_as_source))
    same_path.write_text("\n".join(lines) + "\n", encoding="utf-8")


def apply_translations(unit: Path, translations_path: Path, method_default: str = "AGENT") -> None:
    rows = _read_tsv(translations_path)
    english = read_locale_map(unit, "en")
    state = load_state(unit)
    today = datetime.date.today().isoformat()
    locale_maps = {locale: read_locale_map(unit, locale) for locale in LOCALES}
    locale_maps["en"] = dict(english)

    seen = set()
    for row in rows:
        key = row.get("key", "").strip()
        locale = row.get("locale", "").strip()
        value = row.get("value", "")
        method = row.get("method", method_default).strip() or method_default
        if not key or locale not in TARGET_LOCALES:
            raise CatalogueI18nError(f"Invalid translation row: {row}")
        if key not in english:
            raise CatalogueI18nError(f"Unknown key {key!r} (not in English source)")
        planned_hash = row.get("source_sha256") or ""
        if planned_hash != sha256_text(english[key]):
            raise CatalogueI18nError(f"{key} [{locale}]: missing or stale source_sha256; regenerate the --plan")
        if method not in ("AGENT", "HUMAN"):
            raise CatalogueI18nError(f"{key} [{locale}]: --apply method must be AGENT or HUMAN")
        pair = (key, locale)
        if pair in seen:
            raise CatalogueI18nError(f"{key} [{locale}]: duplicate translation in --apply")
        seen.add(pair)
        previous = state.get(pair, {})
        if previous.get("method") == "GOOGLE" and previous.get("target_sha256") == sha256_text(value):
            raise CatalogueI18nError(f"{key} [{locale}]: unchanged Google translation must keep its attribution")
        locale_maps[locale][key] = value
        state[(key, locale)] = {
            "key": key,
            "locale": locale,
            "source_sha256": planned_hash,
            "method": method,
            "checked_on": today,
        }

    active = set(english)
    for locale in LOCALES:
        for stale in sorted(set(locale_maps[locale]) - active):
            locale_maps[locale].pop(stale, None)
    for pair in list(state):
        if pair[0] not in active:
            del state[pair]

    _write_locale_files(unit, locale_maps)
    state_rows = [state[pair] for pair in sorted(state)]
    write_state(unit, state_rows)


def _write_locale_files(unit: Path, locale_maps: dict[str, dict[str, str]]) -> None:
    english_keys = sorted(locale_maps["en"])
    for locale in LOCALES:
        path = locale_properties(unit, locale)
        lines = [f"# {unit.name} catalogue copy ({locale}); Utf8Properties.parseStrict"]
        for key in english_keys:
            if locale == "en":
                value = locale_maps["en"][key]
            else:
                value = locale_maps[locale].get(key, "")
            lines.append(f"{key}={_escape_properties_value(value)}")
        path.write_text("\n".join(lines) + "\n", encoding="utf-8")


def _escape_properties_value(value: str) -> str:
    if not any(char in value for char in ("\n", "\r", "\t", "\\", "=", ":", "#", "!")):
        return value
    return (
        value.replace("\\", "\\\\")
        .replace("\n", "\\n")
        .replace("\r", "\\r")
        .replace("\t", "\\t")
        .replace("=", "\\=")
    )


def check_unit(unit: Path, catalogue_cap: int, glossary: dict[tuple[str, str], str]) -> list[str]:
    errors: list[str] = []
    english = read_locale_map(unit, "en")
    state = load_state(unit)
    same_as_source = load_same_as_source(unit)
    maps = {locale: read_locale_map(unit, locale) for locale in LOCALES}

    policy = load_policy(unit)
    en_keys = set(english)
    for locale in LOCALES:
        keys = set(maps[locale])
        if keys != en_keys:
            missing = sorted(en_keys - keys)
            extra = sorted(keys - en_keys)
            if missing:
                errors.append(f"{unit}: {locale} missing keys: {missing[:5]}{'...' if len(missing) > 5 else ''}")
            if extra:
                errors.append(f"{unit}: {locale} extra keys: {extra[:5]}{'...' if len(extra) > 5 else ''}")

    for locale in LOCALES:
        for key in sorted(en_keys):
            value = maps[locale].get(key, "")
            if not value.strip():
                errors.append(f"{unit}: empty value for {key} [{locale}]")

    for locale, values in maps.items():
        try:
            path = locale_properties(unit, locale)
            if path.is_file():
                parse_strict_properties(path.read_text(encoding="utf-8"))
        except CatalogueI18nError as exc:
            errors.append(f"{unit}: parse error [{locale}]: {exc}")

    for key in sorted(en_keys):
        en_value = english[key]
        cap = field_cap(key, catalogue_cap)
        placeholders = PLACEHOLDER.findall(en_value)
        for locale in TARGET_LOCALES:
            if key not in maps[locale]:
                continue
            target = maps[locale][key]
            legacy = state.get((key, locale), {}).get("method") == "LEGACY"
            if legacy:
                continue
            if placeholders != PLACEHOLDER.findall(target):
                errors.append(f"{unit}: placeholder mismatch for {key} [{locale}]")
            if len(target) > cap:
                errors.append(f"{unit}: length cap {cap} exceeded for {key} [{locale}]")
            if len(en_value) > 20:
                ratio = len(target) / max(len(en_value), 1)
                if ratio < 0.5 or ratio > 2.0:
                    errors.append(f"{unit}: length ratio {ratio:.2f} out of range for {key} [{locale}]")
            if target == en_value and word_count(en_value) > 3 and key not in same_as_source:
                errors.append(f"{unit}: untranslated text for {key} [{locale}]")
            if _locale_script_violation(locale, target):
                errors.append(f"{unit}: wrong script for {key} [{locale}]")
            _check_glossary(errors, unit, key, locale, en_value, target, glossary)

    for (key, locale), row in state.items():
        if key not in english:
            errors.append(f"{unit}: stale state for removed key {key} [{locale}]")
            continue
        method = row.get("method")
        if method not in {"GOOGLE", "LEGACY", "AGENT", "HUMAN"}:
            errors.append(f"{unit}: unknown translation method for {key} [{locale}]")
        if method != "GOOGLE" and (row.get("target_sha256") or row.get("cache_id")):
            errors.append(f"{unit}: inconsistent machine provenance for {key} [{locale}]")
        if method == "GOOGLE":
            if not machine_allowed(policy, key, locale) or not policy["attribution_ready"]:
                errors.append(f"{unit}: unapproved Google output for {key} [{locale}]")
            elif row.get("cache_id") != cache_id(policy, locale, row.get("source_sha256")):
                errors.append(f"{unit}: stale translation context for {key} [{locale}]")
            elif row.get("target_sha256") != sha256_text(maps[locale].get(key, "")):
                errors.append(f"{unit}: edited machine text for {key} [{locale}], use --apply")
        if row.get("source_sha256") != sha256_text(english[key]):
            errors.append(f"{unit}: stale hash for {key} [{locale}]")

    for key in sorted(en_keys):
        for locale in TARGET_LOCALES:
            if (key, locale) not in state:
                errors.append(f"{unit}: missing translation state for {key} [{locale}]")

    return errors


def _locale_script_violation(locale: str, text: str) -> bool:
    if locale in TARGET_LOCALES and CYRILLIC.search(text):
        return True
    if locale in ("pl", "de", "es", "fr", "it", "pt") and CJK.search(text):
        return True
    return False


def _check_glossary(
    errors: list[str],
    unit: Path,
    key: str,
    locale: str,
    english: str,
    target: str,
    glossary: dict[tuple[str, str], str],
) -> None:
    for (term, term_locale), translation in glossary.items():
        if term_locale != locale or term not in english:
            continue
        if translation == "=":
            if term not in target:
                errors.append(f"{unit}: glossary proper name {term!r} missing in {key} [{locale}]")
        elif term in target and translation not in target:
            errors.append(f"{unit}: glossary term {term!r} not translated in {key} [{locale}]")


def cmd_plan(unit_dir: Path) -> int:
    catalogues = load_registry()
    matched = registry_for_unit(unit_dir.resolve(), catalogues)
    if matched is None:
        raise CatalogueI18nError(f"Unit {unit_dir} is not in {REGISTRY}")
    cat, unit = matched
    rows = plan_unit(unit, cat.cap)
    writer = csv.writer(sys.stdout, delimiter="\t", lineterminator="\n")
    writer.writerow(("key", "locale", "english", "source_sha256"))
    for row in rows:
        writer.writerow((row["key"], row["locale"], row["english"], row["source_sha256"]))
    return 0


def cmd_apply(unit_dir: Path, translations: Path) -> int:
    catalogues = load_registry()
    matched = registry_for_unit(unit_dir.resolve(), catalogues)
    if matched is None:
        raise CatalogueI18nError(f"Unit {unit_dir} is not in {REGISTRY}")
    _, unit = matched
    apply_translations(unit, translations)
    return 0


def cmd_bootstrap(units: list[Path]) -> int:
    catalogues = load_registry()
    for unit in units:
        matched = registry_for_unit(unit.resolve(), catalogues)
        if matched is None:
            raise CatalogueI18nError(f"Unit {unit} is not in {REGISTRY}")
        bootstrap_unit(unit)
    return 0


def cmd_check(dirs: list[str]) -> int:
    catalogues = load_registry()
    glossary = load_glossary()
    units = resolve_check_units(dirs, catalogues)
    errors: list[str] = []
    for unit in units:
        matched = registry_for_unit(unit, catalogues)
        if matched is None:
            errors.append(f"Unit {unit} is not registered in {REGISTRY}")
            continue
        cat, _ = matched
        errors.extend(check_unit(unit, cat.cap, glossary))
    if errors:
        for message in errors:
            print(message, file=sys.stderr)
        return 1
    print(f"catalogue_i18n: OK ({len(units)} units)")
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--plan", type=Path, metavar="DIR")
    parser.add_argument("--apply", nargs=2, metavar=("DIR", "TSV"))
    parser.add_argument("--check", nargs="*", metavar="DIR")
    parser.add_argument("--bootstrap", nargs="*", metavar="DIR")
    args = parser.parse_args(argv)
    selected = sum(
        1
        for flag in (args.plan, args.apply, args.check, args.bootstrap)
        if flag is not None
    )
    if selected != 1:
        parser.error("Specify exactly one of --plan, --apply, --check or --bootstrap")
    try:
        if args.plan is not None:
            return cmd_plan(args.plan)
        if args.apply is not None:
            return cmd_apply(Path(args.apply[0]), Path(args.apply[1]))
        if args.bootstrap is not None:
            catalogues = load_registry()
            if args.bootstrap:
                units = resolve_check_units([str(p) for p in args.bootstrap], catalogues)
            else:
                units: list[Path] = []
                for cat in catalogues:
                    units.extend(cat.units())
            return cmd_bootstrap(units)
        catalogues = load_registry()
        return cmd_check([str(p) for p in args.check])
    except CatalogueI18nError as exc:
        print(exc, file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
