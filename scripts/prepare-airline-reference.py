#!/usr/bin/env python3
"""Project reviewed identities and display approvals into a compact offline catalogue."""
import argparse
import pathlib
import runpy

P = runpy.run_path(str(pathlib.Path(__file__).with_name("prepare-airline-brand-rasters.py")))
META = P["META"]
CAT = P["RESOURCES"] / "files/catalogue"
INDEX = CAT / "airline-reference.tsv"
HEADER = tuple("slug\tname\tiata\ticao\tfounded\tceased\tbrand_since\tmark_sha\tvalid_from\tvalid_through".split("\t"))
IDENTITY_HEADER = HEADER[:8]


def projection(raster_rows=None):
    identities = [*P["read_table"](META / "airline-brand-identities.tsv", IDENTITY_HEADER),
                  *P["read_table"](META / P["EXTRA_IDENTITIES"], IDENTITY_HEADER)]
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
        rows.append(dict(**identity, valid_from=start, valid_through=end))
    return P["table"](HEADER, rows)


def write():
    INDEX.write_bytes(projection())


def check():
    if INDEX.read_bytes() != projection():
        raise ValueError("Offline airline reference differs; regenerate with prepare-airline-reference.py")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    check() if args.check else write()
