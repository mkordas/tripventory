"""Plan public English requests offline or fulfil them on a protected release checkout."""
import argparse
from contextlib import closing
from datetime import date
import os
from pathlib import Path
import re
import shutil
import tempfile
from urllib.parse import urlsplit

import catalogue_i18n as cat
import google_catalogue as google

Error = cat.CatalogueI18nError
AIRPORT = "airport-knowledge-i18n"
QUEUE = cat.ROOT / "docs/i18n/requests"


def regular_path(path):
    if path.resolve() != path.absolute():
        raise Error("Symlinks are not allowed in publication paths")


def airport_rows(unit, request):
    path = unit.parent.parent / "airport-knowledge" / (unit.name + ".tsv")
    regular_path(path)
    header, *rows = path.read_text(encoding="utf-8").splitlines()
    if header != "iata\tfact\tvalue\tsource\tverified_on":
        raise Error("Unexpected airport shard header")
    airports = {row.split("\t")[0] for row in rows}
    existing = {tuple(row.split("\t")[:2]): row for row in rows}
    if len(existing) != len(rows):
        raise Error("Duplicate shipped airport fact")
    title, *items = request.read_text(encoding="utf-8").splitlines()
    if title != "iata\tfact\ten\tsource\tverified_on":
        raise Error("Expected iata, fact, en, source, verified_on")
    english = {}
    for item in items:
        iata, fact, description, source, verified = item.split("\t")
        url = urlsplit(source)
        if (iata not in airports or fact not in {"ARCHITECTURE", "SIGNATURE_AMENITY"}
                or url.scheme != "https" or not url.hostname or url.username is not None
                or date.fromisoformat(verified).isoformat() != verified or date.fromisoformat(verified) > date.today()):
            raise Error("Invalid airport, highlight, source or verification date")
        key = f"airport.{fact.lower()}.{iata.lower()}"
        pair = iata, fact
        if key in english or (pair in existing and existing[pair].split("\t")[2] != key):
            raise Error("Duplicate or conflicting airport fact")
        english[key] = description
        existing[pair] = "\t".join((iata, fact, key, source, verified))
    return english, (path, "\n".join([header, *sorted(existing.values()), ""]))


def requests(registry, queue):
    # Derive destinations exclusively from registered units, never from input paths.
    regular_path(queue)
    files = {p for p in queue.rglob("*") if not p.is_dir()}
    if any(p.is_symlink() for p in queue.rglob("*")):
        raise Error("Symlinks are not allowed in translation requests")
    for root in registry:
        for unit in root.units():
            airport = root.path.name == AIRPORT
            folder = queue / root.path.name
            if root.layout == "sharded":
                folder /= unit.name
            request = folder / ("facts.tsv" if airport else "en.properties")
            if request not in files:
                continue
            files.remove(request)
            regular_path(unit)
            if any(p.is_symlink() for p in unit.rglob("*")):
                raise Error("Symlink in catalogue unit")
            errors = cat.check_unit(unit, root.cap, cat.load_glossary())
            if errors:
                raise Error(errors[0])
            policy = cat.load_policy(unit)
            if not policy:
                raise Error(f"Missing translation policy for {unit}")
            copy, facts = airport_rows(unit, request) if airport else (cat.read_locale_map(folder, "en"), None)
            if not copy:
                raise Error("Empty translation request")
            # Polish authored with the request is editorial copy; it is never sent to the translator.
            polish = {}
            sibling = folder / "pl.properties"
            if not airport and "pl" in policy["editorial"] and sibling in files:
                files.remove(sibling)
                polish = cat.read_locale_map(folder, "pl")
                if set(polish) != set(copy):
                    raise Error(f"English and Polish keys differ in {folder}")
            for key, text in [*copy.items(), *polish.items()]:
                if (not re.fullmatch(r"[a-zA-Z0-9._-]+", key)
                        or not key.startswith(tuple(policy["public_prefixes"]))
                        or not text.strip() or len(text) > cat.field_cap(key, root.cap)
                        or re.search(r"[{}<>@\x00-\x1f]|https?://", text, re.I)):
                    raise Error(f"Invalid public description in {request}")
            yield unit, root.cap, request, copy, facts, polish, policy
    if files:
        raise Error("Unregistered request path or unsupported file")


def record_editorial(stage, table, polish):
    english = cat.read_locale_map(stage, "en")
    cat._write_tsv(table, ["key", "locale", "value", "method", "source_sha256"], [
        {"key": key, "locale": "pl", "value": value, "method": "AGENT",
         "source_sha256": cat.sha256_text(english[key])}
        for key, value in sorted(polish.items())
    ])
    cat.apply_translations(stage, table)


def process(registry, queue, db, limit=0, project="", provider=google.translate):
    with tempfile.TemporaryDirectory() as tmp:
        jobs = []
        misses = {}
        for unit, cap, request, copy, facts, polish, policy in requests(registry, queue):
            stage = Path(tmp) / str(len(jobs)) / unit.name
            shutil.copytree(unit, stage)
            english = cat.read_locale_map(stage, "en")
            english.update(copy)
            (stage / "en.properties").write_text("".join(
                f"{k}={cat._escape_properties_value(v)}\n" for k, v in sorted(english.items())
            ), encoding="utf-8")
            if cat.read_locale_map(stage, "en") != english:
                raise Error("English property round trip changed text")
            if polish:
                record_editorial(stage, Path(tmp) / f"{len(jobs)}.tsv", polish)
            pending, missing, review = google.prepare(stage, db, policy)
            print(f"{request}: pending={len(pending)} editorial={len(review)}")
            if any(key not in copy for key, _ in pending):
                raise Error("Translation outside the reviewed queue")
            if review:
                raise Error(f"Editorial review required for {review[:5]}")
            misses.update(missing)
            jobs.append((unit, cap, stage, request, facts, polish, policy))
        chars = sum(len(source) for _, source in misses.values())
        print(f"unique_misses={len(misses)} characters={chars}")
        if not limit:
            return chars
        if limit < chars:
            raise Error("Release character budget exceeded")
        ready = []
        for unit, cap, stage, request, facts, polish, policy in jobs:
            google.run("fetch", stage, cap, db, limit, project, provider)
            if not policy["attribution_ready"]:
                print(f"Cached only, attribution pending for {unit.name}")
                continue
            google.run("apply", stage, cap, db)
            ready.append((unit, stage, request, facts, polish))
        # Only touch the release checkout after all eligible units passed validation.
        for unit, stage, request, facts, polish in ready:
            for path in cat.state_part_paths(unit):
                if not (stage / path.name).exists():
                    path.unlink()
            for path in [*cat.state_part_paths(stage), *(stage / f"{loc}.properties" for loc in cat.LOCALES)]:
                shutil.copyfile(path, unit / path.name)
            if facts:
                facts[0].write_text(facts[1], encoding="utf-8")
            if polish:
                request.with_name("pl.properties").unlink()
            request.unlink()
        return chars


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--publish", type=int, metavar="MAX_CHARS")
    args = parser.parse_args()
    if args.publish is not None and args.publish <= 0:
        parser.error("Set a positive release limit")
    with closing(google.open_cache(google.DEFAULT_CACHE)) as db:
        process(cat.load_registry(), QUEUE, db, args.publish or 0, os.getenv("GOOGLE_CLOUD_PROJECT", ""))
