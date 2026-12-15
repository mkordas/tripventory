#!/usr/bin/env python3
"""Project reviewed identities and display approvals into a compact offline catalogue."""
import argparse
import pathlib
import re
import runpy

P = runpy.run_path(str(pathlib.Path(__file__).with_name("prepare-airline-brand-rasters.py")))
META = P["META"]
CAT = P["RESOURCES"] / "files/catalogue"
INDEX = CAT / "airline-reference.tsv"
HEADER = tuple("slug\tname\tiata\ticao\tfounded\tceased\tbrand_since\tmark_sha\tvalid_from\tvalid_through\tlegacy_codes\tmarket_member".split("\t"))
NAME_HEADER = tuple("kind\tcode\ticao\tname\tfrom\tthrough_or_target".split("\t"))
NAME_INDEX = CAT / "airline-name-exceptions.tsv"
IDENTITY_HEADER = HEADER[:8]


def identity_rows():
    return [*P["read_table"](META / "airline-brand-identities.tsv", IDENTITY_HEADER),
            *P["read_table"](META / P["EXTRA_IDENTITIES"], IDENTITY_HEADER)]


def name_inputs(identities):
    flags = {r["slug"]: {"I": False, "C": False, "M": False} for r in identities}
    legacy = {}
    for filename in ("airlines.properties", "airline-icao-names.properties"):
        for line in (META / filename).read_text(encoding="utf-8").splitlines():
            if not line.strip() or line.startswith("#"):
                continue
            code, label = line.split("=", 1)
            if code in legacy or not re.fullmatch(r"[A-Z0-9]{2}|[A-Z]{3}", code) or not label or any(c in label for c in "\t\r\n"):
                raise ValueError("Invalid legacy carrier name: " + code)
            legacy[code] = label
    exceptions = []
    def add(kind, code, icao, name, start="", target=""):
        exceptions.append(dict(zip(NAME_HEADER, (kind, code, icao, name, start, target))))
    for code, label in sorted(legacy.items()):
        matched = [r for r in identities if code in (r["iata"], r["icao"]) and label == r["name"]]
        if len(matched) == 1:
            r = matched[0]
            flags[r["slug"]]["I" if code == r["iata"] else "C"] = True
        else:
            add("L", code, "", label)
    for m in P["market_rows"]():
        matched = [r for r in identities if not m["shared_target"] and
                   (r["iata"], r["icao"], r["name"], r["founded"]) ==
                   (m["iata"], m["icao"], m["name"], m["active_from"])]
        if len(matched) == 1:
            flags[matched[0]["slug"]]["M"] = True
        else:
            add("M", m["iata"], m["icao"], m["name"], m["active_from"], m["shared_target"])
    history = P["read_table"](META / "airline-recent-history.tsv",
                               ("iata", "icao", "name", "country", "from_year", "through", "source"))
    for h in history:
        if not re.fullmatch(r"[A-Z]{2}", h["country"]) or not h["source"].startswith("https://"):
            raise ValueError("Missing historical evidence: " + h["icao"])
        add("H", h["iata"], h["icao"], h["name"], h["from_year"], h["through"])
    return flags, exceptions


def name_projection():
    return P["table"](NAME_HEADER, name_inputs(identity_rows())[1])


def projection(raster_rows=None):
    identities = identity_rows()
    flags, _ = name_inputs(identities)
    if raster_rows is None:
        raster_rows = P["read_table"](META / P["RASTER_INDEX"], P["RASTER_HEADER"])
    rasters = {r["slug"]: r for r in raster_rows}
    epochs = {r["slug"]: r["from"] for r in P["read_table"](META / "airline-brand-epochs.tsv", ("slug", "from", "evidence"))}
    excluded = set((META / "airline-non-passenger-slugs.txt").read_text(encoding="utf-8").splitlines())
    slugs = {r["slug"] for r in identities}
    if len(slugs) != len(identities) or len(rasters) != len(raster_rows) or rasters.keys() != slugs or not (epochs.keys() | excluded) <= slugs:
        raise ValueError("Inconsistent airline reference inputs")
    rows = []
    for identity in identities:
        slug = identity["slug"]
        raster = rasters[slug]
        if raster["mark_sha"] != identity["mark_sha"]:
            raise ValueError("Mismatched approved artwork: " + slug)
        start = "" if slug in excluded else max(raster["valid_from"], epochs.get(slug, ""))
        end = raster["valid_through"] if start else ""
        if start and end and start > end:
            raise ValueError("Invalid reviewed artwork interval: " + slug)
        f = flags[slug]
        rows.append(dict(**identity, valid_from=start, valid_through=end,
                         legacy_codes=("I" if f["I"] else "") + ("C" if f["C"] else ""),
                         market_member="1" if f["M"] else ""))
    return P["table"](HEADER, rows)


def write():
    INDEX.write_bytes(projection())
    NAME_INDEX.write_bytes(name_projection())


def check():
    if INDEX.read_bytes() != projection() or NAME_INDEX.read_bytes() != name_projection():
        raise ValueError("Offline airline reference differs; regenerate with prepare-airline-reference.py")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    check() if args.check else write()
