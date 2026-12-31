#!/usr/bin/env python3
"""Build one offline map file per country from an OpenStreetMap build. See README.md.

  python3 pack.py --build 20261231 --out packs POL PRT        two countries
  python3 pack.py --build 20261231 --out packs --shard 0/8    an eighth of the world
  python3 pack.py --index packs --base-url https://... > offline_countries.json

A pack holds the whole country as deep as BASE_TILES allows, then its largest cities down to street level until
MAX_TILES. File: b"TVP1", header length (u32, big endian), JSON header {"runs": [[z, y, x0, x1], ...], "sizes": [...]},
then the PNG tiles in run order. The app reads the header first and then only the parts it still misses.
"""
import argparse
import json
import math
import multiprocessing
import pathlib
import struct
import subprocess
import sys
import tempfile

import render

ROOT = pathlib.Path(__file__).resolve().parents[2]
OUTLINES = ROOT / "composeApp/src/commonMain/composeResources/files/map/world_territories.bin"
MIN_ZOOM, MAX_ZOOM = 3, 13
BASE_TILES, MAX_TILES = 1000, 1600  # the app stores at most MAX_OFFLINE_REGION_TILES per country
# The app shows these under their parent country; see WorldMapData.SUBUNIT_KEYS.
SUBUNITS = {"ENGLAND", "SCOTLAND", "WALES", "NORTHERN_IRELAND", "BONAIRE", "SINT_EUSTATIUS", "SABA", "GUERNSEY_ISLAND",
            "ALDERNEY", "SARK", "SAINT_HELENA_ISLAND", "ASCENSION_ISLAND", "TRISTAN_DA_CUNHA", "SVALBARD", "JAN_MAYEN"}
WITHOUT_MAP = {"ATA"}  # Mercator tiles cannot show Antarctica usefully
CITY_RADIUS_KM = ((3_000_000, 15), (500_000, 9), (100_000, 6), (0, 4))


def outlines():
    """Country key -> rings of (lon, lat), from the same file the app draws and taps."""
    data = OUTLINES.read_bytes()
    assert data[:4] == b"TVM2"
    count, at, rings = struct.unpack(">H", data[4:6])[0], 6, {}
    for _ in range(count):
        end = at + 1 + data[at]
        key = data[at + 1:end].decode()
        west, east, south, north, points = struct.unpack(">4fH", data[end:end + 18])
        at = end + 18
        raw = struct.unpack(f">{2 * points}H", data[at:at + 4 * points])
        at += 4 * points
        rings.setdefault(key, []).append([(west + x / 65535 * (east - west), south + y / 65535 * (north - south))
                                          for x, y in zip(raw[::2], raw[1::2])])
    return rings


def project(lon, lat, z):
    n = 1 << z
    lat = max(-85.05, min(85.05, lat))
    return (lon + 180) / 360 * n, (1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * n


def inside(rings, lon, lat):
    hit = False
    for ring in rings:
        for (ax, ay), (bx, by) in zip(ring, ring[1:] + ring[:1]):
            if (ay > lat) != (by > lat) and lon < (bx - ax) * (lat - ay) / (by - ay) + ax:
                hit = not hit
    return hit


def country_tiles(rings, z):
    """Tiles that touch the outline or lie inside it."""
    last, tiles, crossings = (1 << z) - 1, set(), {}

    def cell(value):
        return min(last, max(0, math.floor(value)))
    for ring in rings:
        points = [project(lon, lat, z) for lon, lat in ring]
        for (ax, ay), (bx, by) in zip(points, points[1:] + points[:1]):
            for row in range(cell(min(ay, by)), cell(max(ay, by)) + 1):
                def x_at(y):
                    return ax + (bx - ax) * min(1, max(0, (y - ay) / (by - ay)))
                ends = (ax, bx) if ay == by else (x_at(row), x_at(row + 1))
                tiles.update((x, row) for x in range(cell(min(ends)), cell(max(ends)) + 1))
                if (ay > row + 0.5) != (by > row + 0.5):
                    crossings.setdefault(row, []).append(x_at(row + 0.5))
    for row, xs in crossings.items():
        xs.sort()
        for left, right in zip(xs[::2], xs[1::2]):
            tiles.update((x, row) for x in range(math.ceil(left), math.floor(right)))
    return tiles


def base_plan(rings):
    """Whole levels while they fit, so a small country gets more detail than a large one."""
    plan = {}
    for z in range(MIN_ZOOM, MAX_ZOOM + 1):
        level = country_tiles(rings, z)
        if sum(map(len, plan.values())) + len(level) > BASE_TILES:
            break
        plan[z] = level
    return plan


def city_plan(plan, cities):
    """Adds each city from the base level down to MAX_ZOOM, largest first. Returns the names that fit whole."""
    base, total, names = max(plan), sum(map(len, plan.values())), []
    for name, population, lon, lat in cities if base < MAX_ZOOM else []:
        radius = next(km for least, km in CITY_RADIUS_KM if population >= least) / (111.32 * math.cos(math.radians(lat)))
        added = {}
        for z in range(base + 1, MAX_ZOOM + 1):
            x, y = project(lon, lat, z)
            reach, last = radius / 360 * (1 << z), (1 << z) - 1
            window = {(tx, ty) for tx in range(math.floor(x - reach), math.floor(x + reach) + 1)
                      for ty in range(math.floor(y - reach), math.floor(y + reach) + 1) if 0 <= tx <= last and 0 <= ty <= last}
            added[z] = window - plan.get(z, set())
        size = sum(map(len, added.values()))
        if total + size > MAX_TILES:
            break
        for z, window in added.items():
            plan.setdefault(z, set()).update(window)
        total += size
        names.append(name)
    return names


def runs_of(plan):
    """[[z, y, x0, x1], ...]: coarsest level first, then rows, then columns."""
    runs = []
    for z in sorted(plan):
        for x, y in sorted(plan[z], key=lambda tile: (tile[1], tile[0])):
            if runs and runs[-1][:2] == [z, y] and runs[-1][3] == x - 1:
                runs[-1][3] = x
            else:
                runs.append([z, y, x, x])
    return runs


def extract(build, plan, zooms, target):
    """Copies only the tiles needed from the public build."""
    deepest = max(zooms)

    def corner(x, y):
        n = 1 << deepest
        return [x / n * 360 - 180, math.degrees(math.atan(math.sinh(math.pi * (1 - 2 * y / n))))]
    e = 0.02  # stay inside the tile, so its neighbours are not copied as well
    boxes = []
    for _, y, x0, x1 in runs_of({deepest: plan[deepest]}):
        west, south, east, north = x0 + e, y + 1 - e, x1 + 1 - e, y + e
        boxes.append([[corner(west, south), corner(east, south), corner(east, north), corner(west, north), corner(west, south)]])
    region = target.with_suffix(".geojson")
    region.write_text(json.dumps({"type": "MultiPolygon", "coordinates": boxes}))
    source = build if "/" in build else f"https://build.protomaps.com/{build}.pmtiles"
    for attempt in range(3):
        done = subprocess.run(["go-pmtiles", "extract", source, str(target), f"--region={region}", f"--maxzoom={deepest}"],
                              capture_output=True, text=True)
        if done.returncode == 0:
            return
    raise RuntimeError(done.stderr[-2000:])


def cities_of(archive, zoom, rings, others):
    """(name, population, lon, lat) of the country's towns, largest first."""
    import mapnik
    source = mapnik.Datasource(type="tiles", file=str(archive), layer="places")
    query = mapnik.Query(source.envelope(), (1, 1), 559_082_264.028 / (1 << zoom))  # the scale that reads this zoom
    for field in ("name", "kind", "population"):
        query.add_property_name(field)
    found = {}
    for feature in source.features(query):
        population = feature["population"] or 0
        if feature["kind"] != "locality" or not feature["name"] or population < 5_000:
            continue
        at = feature.envelope().center()
        lon = at.x / render.WORLD * 180
        lat = math.degrees(math.atan(math.sinh(at.y / render.WORLD * math.pi)))
        # The outlines are simplified: a harbour may lie just outside its own country, but then in no other one.
        if inside(rings, lon, lat) or not any(inside(other, lon, lat) for other in others):
            found.setdefault((feature["name"], round(lon), round(lat)), (feature["name"], int(population), lon, lat))
    return sorted(found.values(), key=lambda city: (-city[1], city[0]))


def near(rings, all_rings, key):
    """Outlines of the countries around this one."""
    def box(shape):
        xs, ys = [p[0] for r in shape for p in r], [p[1] for r in shape for p in r]
        return min(xs), min(ys), max(xs), max(ys)
    west, south, east, north = box(rings)
    return [shape for other, shape in all_rings.items() if other != key and other not in SUBUNITS
            for w, s, e, n in [box(shape)] if w <= east and e >= west and s <= north and n >= south]


def build_pack(key, all_rings, build, out, pool):
    rings = all_rings[key]
    plan = base_plan(rings)
    base = max(plan)
    with tempfile.TemporaryDirectory() as work:
        whole, deep = pathlib.Path(work, "base.pmtiles"), pathlib.Path(work, "cities.pmtiles")
        extract(build, plan, range(MIN_ZOOM, base + 1), whole)
        names = city_plan(plan, cities_of(whole, base, rings, near(rings, all_rings, key)))
        if names:
            extract(build, plan, range(base + 1, MAX_ZOOM + 1), deep)
        blocks = {}
        for z, tiles in plan.items():
            for x, y in tiles:
                corner = (z, x - x % render.META, y - y % render.META)
                blocks.setdefault(corner, []).append((x, y))
        images = {}
        jobs = [(str(whole if z <= base else deep), z, bx, by, wanted) for (z, bx, by), wanted in blocks.items()]
        for drawn in pool.imap_unordered(render.render_block, jobs):
            images.update(drawn)
    runs = runs_of(plan)
    tiles = [images[z, x, y] for z, y, x0, x1 in runs for x in range(x0, x1 + 1)]
    head = json.dumps({"runs": runs, "sizes": [len(tile) for tile in tiles]}, separators=(",", ":")).encode()
    head = b"TVP1" + struct.pack(">I", len(head)) + head
    out.joinpath(f"{key}.pack").write_bytes(head + b"".join(tiles))
    levels = [[z, len(plan[z]), sum(len(images[z, x, y]) for x, y in plan[z])] for z in sorted(plan)]
    # Written last: its presence means the pack is complete.
    out.joinpath(f"{key}.json").write_text(json.dumps(
        {"head": len(head), "levels": levels, "base": base, "cities": names[:3], "cityCount": len(names)}, ensure_ascii=False))
    print(f"{key}: whole country to zoom {base}, {len(names)} cities, {len(tiles)} tiles, {sum(map(len, tiles)) / 1e6:.1f} MB", flush=True)


def index(folder, base_url):
    packs = {path.stem: json.loads(path.read_text()) for path in sorted(folder.glob("*.json"))}
    return json.dumps({"baseUrl": base_url, "countries": packs}, ensure_ascii=False, separators=(",", ":"))


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("keys", nargs="*")
    parser.add_argument("--build", help="date of a Protomaps build (yyyymmdd) or the path of a local archive")
    parser.add_argument("--out", type=pathlib.Path)
    parser.add_argument("--shard", help="i/n: every n-th country, starting at i")
    parser.add_argument("--index", type=pathlib.Path, help="print the index the app bundles for a folder of packs")
    parser.add_argument("--base-url")
    args = parser.parse_args()
    if args.index:
        print(index(args.index, args.base_url))
        return
    if not args.build or not args.out or bool(args.keys) == bool(args.shard):
        parser.error("give --build, --out and either country keys or --shard")
    all_rings = outlines()
    keys = args.keys
    if args.shard:
        first, step = map(int, args.shard.split("/"))
        keys = sorted(set(all_rings) - SUBUNITS - WITHOUT_MAP)[first::step]
    args.out.mkdir(parents=True, exist_ok=True)
    failed = []
    with multiprocessing.Pool() as pool:
        for key in keys:
            if args.out.joinpath(f"{key}.json").exists():
                continue  # finished in an earlier, interrupted run
            try:
                build_pack(key, all_rings, args.build, args.out, pool)
            except Exception as error:
                failed.append(key)
                print(f"{key}: FAILED {error}", file=sys.stderr, flush=True)
    if failed:
        sys.exit(f"Not built: {' '.join(failed)}")


if __name__ == "__main__":
    main()
