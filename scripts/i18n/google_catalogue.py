#!/usr/bin/env python3
"""Build-time Google Cloud Translation v3 adapter. Only fetch can access the network."""
import argparse
import datetime
import http.client
import json
import os
from pathlib import Path
import re
import shutil
import sqlite3
import sys
import tempfile
from contextlib import closing

import catalogue_i18n as cat

DEFAULT_CACHE = Path.home() / ".cache/tripventory/catalogue.sqlite3"
BATCH_LIMIT = 5000
MONTH_LIMIT = 500_000
Error = cat.CatalogueI18nError


def translate(project, locale, texts):
    token = os.environ.get("GOOGLE_OAUTH_ACCESS_TOKEN", "")
    if not token or not re.fullmatch(r"[a-z][a-z0-9-]{4,28}[a-z0-9]", project):
        raise Error("Set GOOGLE_OAUTH_ACCESS_TOKEN and a valid GOOGLE_CLOUD_PROJECT")
    parent = f"projects/{project}/locations/global"
    payload = json.dumps(dict(contents=texts, sourceLanguageCode="en", targetLanguageCode=locale,
                              mimeType="text/plain", model=f"{parent}/models/general/nmt"))
    with closing(http.client.HTTPSConnection("translate.googleapis.com", timeout=30)) as conn:
        conn.request("POST", f"/v3/{parent}:translateText", payload, {
            "Authorization": f"Bearer {token}", "Content-Type": "application/json",
            "X-Goog-User-Project": project,
        })
        response = conn.getresponse()
        if response.status != 200:
            raise Error(f"Google Translation HTTP {response.status}. No automatic retry.")
        data = json.load(response)
    try:
        return [item["translatedText"] for item in data["translations"]]
    except (TypeError, KeyError) as exc:
        raise Error("Malformed translation response") from exc


def open_cache(path):
    path.parent.mkdir(parents=True, exist_ok=True)
    db = sqlite3.connect(path)
    db.execute("CREATE TABLE IF NOT EXISTS translations (id TEXT PRIMARY KEY, value TEXT NOT NULL)")
    db.execute("CREATE TABLE IF NOT EXISTS spend (project TEXT, month TEXT, chars INTEGER, PRIMARY KEY(project,month))")
    return db


def reserve(db, project, size):
    # Commit before sending. Even a timeout can count against the provider quota.
    month = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m")
    with db:
        db.execute("INSERT OR IGNORE INTO spend VALUES(?,?,0)", (project, month))
        result = db.execute("UPDATE spend SET chars=chars+? WHERE project=? AND month=? AND chars+?<=?",
                            (size, project, month, size, MONTH_LIMIT))
        if not result.rowcount:
            raise Error("Monthly local character limit reached")


def batches(missing):
    group = []
    size = 0
    for identity, (locale, source) in sorted(missing.items(), key=lambda item: item[1][0]):
        if group and (locale != group[0][1] or size + len(source) > BATCH_LIMIT or len(group) >= 100):
            yield group
            group, size = [], 0
        group.append((identity, locale, source))
        size += len(source)
    if group:
        yield group


def prepare(unit, db, policy):
    state = cat.load_state(unit)
    targets = {loc: cat.read_locale_map(unit, loc) for loc in cat.TARGET_LOCALES}
    pending, missing, review = {}, {}, []
    english = cat.read_locale_map(unit, "en")
    # Seed this checkout from verified tracked translations before planning new keys.
    with db:
        for (key, loc), row in state.items():
            if row["method"] != "GOOGLE" or key not in english or not cat.machine_allowed(policy, key, loc):
                continue
            old = targets[loc].get(key, "")
            digest = cat.sha256_text(english[key])
            identity = cat.cache_id(policy, loc, digest)
            if (old.strip() and row.get("source_sha256") == digest and row.get("cache_id") == identity
                    and row.get("target_sha256") == cat.sha256_text(old)):
                db.execute("INSERT OR IGNORE INTO translations VALUES (?,?)", (identity, old))
    for key, source in sorted(english.items()):
        digest = cat.sha256_text(source)
        for loc, values in targets.items():
            pair = key, loc
            row = state.get(pair, {})
            old = values.get(key, "")
            machine = row.get("method") == "GOOGLE"
            allowed = cat.machine_allowed(policy, key, loc)
            if machine and (not allowed or (old and cat.sha256_text(old) != row.get("target_sha256"))):
                review.append(pair)
                continue
            identity = cat.cache_id(policy, loc, digest)
            if old.strip() and row.get("source_sha256") == digest and (not machine or identity == row.get("cache_id")):
                continue
            if (not allowed or (not machine and (row or old)) or not source.strip()
                    or len(source) > BATCH_LIMIT or any(c in source for c in "{}<>\r\n\t")):
                review.append(pair)
                continue
            # Reuse identical public copy across keys and shards within one editorial context.
            hit = db.execute("SELECT value FROM translations WHERE id=?", (identity,)).fetchone()
            if hit is None:
                missing[identity] = (loc, source)
            pending[pair] = (digest, identity)
    return pending, missing, review


def materialize(unit, cap, db, pending):
    # Existing properties + tracked state remain the portable cache on fresh checkouts.
    english = cat.read_locale_map(unit, "en")
    maps = {locale: {k: v for k, v in cat.read_locale_map(unit, locale).items() if k in english}
            for locale in cat.LOCALES}
    state = {pair: row for pair, row in cat.load_state(unit).items() if pair[0] in english}
    for (key, locale), (digest, identity) in pending.items():
        value = db.execute("SELECT value FROM translations WHERE id=?", (identity,)).fetchone()[0]
        maps[locale][key] = value
        state[key, locale] = dict(key=key, locale=locale, source_sha256=digest, method="GOOGLE",
                                  target_sha256=cat.sha256_text(value), cache_id=identity, checked_on=datetime.date.today().isoformat())
    with tempfile.TemporaryDirectory() as tmp:
        stage = Path(tmp) / unit.name
        stage.mkdir()
        for name in (cat.POLICY, cat.SAME_AS_SOURCE_FILE):
            if (unit / name).is_file():
                shutil.copyfile(unit / name, stage / name)
        cat._write_locale_files(stage, maps)
        cat.write_state(stage, [state[pair] for pair in sorted(state)])
        errors = cat.check_unit(stage, cap, cat.load_glossary())
        if errors:
            raise Error("\n".join(errors[:10]))
        for path in stage.glob("*.properties"):
            if cat.read_locale_map(stage, path.stem) != maps[path.stem]:
                raise Error("Property round trip changed text")
            if cat.read_locale_map(unit, path.stem) != maps[path.stem]:
                shutil.copyfile(path, unit / path.name)
        for path in cat.state_part_paths(stage):
            shutil.copyfile(path, unit / path.name)
        for path in cat.state_part_paths(unit):
            if not (stage / path.name).exists():
                path.unlink()


def run(mode, unit, cap, db, limit=0, project="", provider=translate):
    policy = cat.load_policy(unit)
    if not policy or not cat.read_locale_map(unit, "en"):
        raise Error("A public translation policy and nonempty English unit are required")
    pending, missing, review = prepare(unit, db, policy)
    chars = sum(len(source) for _, source in missing.values())
    print(f"planned={len(pending)} unique_misses={len(missing)} characters={chars} editorial={len(review)}")
    for key, locale in review:
        print(f"review\t{key}\t{locale}")
    if mode == "plan":
        return
    if mode == "fetch":
        if missing and provider is translate and (not os.getenv("GOOGLE_OAUTH_ACCESS_TOKEN")
                                                  or not re.fullmatch(r"[a-z][a-z0-9-]{4,28}[a-z0-9]", project)):
            raise Error("Set GOOGLE_OAUTH_ACCESS_TOKEN and a valid GOOGLE_CLOUD_PROJECT")
        if limit <= 0 or chars > limit:
            raise Error("Supply --max-chars covering this plan before fetching")
        for group in batches(missing):
            texts = [item[2] for item in group]
            reserve(db, project, sum(map(len, texts)))
            results = provider(project, group[0][1], texts)
            if len(results) != len(group) or any(
                not isinstance(v, str) or not v.strip() or any(c in v for c in "<>\r\n\t\x00") for v in results
            ):
                raise Error("Incomplete or unsafe Google response")
            with db:
                db.executemany("INSERT OR IGNORE INTO translations VALUES (?,?)",
                               [(item[0], value) for item, value in zip(group, results, strict=True)])
        return
    if missing or review:
        raise Error("Resolve editorial rows with --apply and fetch missing translations first")
    if not policy["attribution_ready"]:
        raise Error("Google attribution must be integrated and reviewed before applying")
    materialize(unit, cap, db, pending)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=["plan", "fetch", "apply"])
    parser.add_argument("unit", type=Path)
    parser.add_argument("--cache", type=Path, default=DEFAULT_CACHE)
    parser.add_argument("--max-chars", type=int, default=0)
    args = parser.parse_args()
    try:
        match = cat.registry_for_unit(args.unit, cat.load_registry())
        if not match:
            raise Error("Select a registered catalogue unit")
        root, unit = match
        with closing(open_cache(args.cache)) as db:
            run(args.mode, unit, root.cap, db, args.max_chars, os.getenv("GOOGLE_CLOUD_PROJECT", ""))
    except (Error, OSError, sqlite3.Error, ValueError, http.client.HTTPException) as exc:
        print(str(exc) if isinstance(exc, Error) else type(exc).__name__, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
