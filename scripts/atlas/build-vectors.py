#!/usr/bin/env python3
"""Rebuild the lines, areas and points of the offline world map (files/atlas/vector).

Usage: build-vectors.py <sources> <out>
Sources, checksums, terms and the byte format: docs/architecture/OFFLINE_ATLAS.md. Needs numpy, shapely and pyogrio.
Never runs in builds or CI.
"""
import collections
import csv
import hashlib
import uuid
import io
import json
import math
import pathlib
import sys
import zipfile
from concurrent.futures import ProcessPoolExecutor

import numpy as np
import pyogrio
import shapely

SRC = pathlib.Path(sys.argv[1])
OUT = pathlib.Path(sys.argv[2])
WATER_SETS = pathlib.Path(__file__).resolve().parents[1] / "data/water-sets.json"
WATER_TONES = WATER_SETS.with_name("water-tones.json")
EXTENT = 16384  # steps along one side of a tile
LANGUAGES = ("de", "en", "es", "fr", "it", "pl", "pt")
# Lakes that are one place with their UNESCO property have its id (unesco-primary.tsv). The id from the slug stays next to it, unused.
UNESCO_TWINS = {"lake-baikal": "754", "west-lake": "1334"}
# Parts of one catalogue river that the source draws under another name.
UPPER_COURSES = {
    "nile": ("Q4814791",), "yangtze": ("Q1038418", "Q7821148"), "congo": ("Q836812",), "brahmaputra": ("Q2599627", "Q45403"),
    "pilcomayo": ("Q21806688",), "paraguay-river": ("Q21847787",), "mar-chiquita": ("Q21837060",), "lake-eyre": ("Q21890573", "Q21890578"),
    "robert-bourassa": ("Q22617464",), "ust-khantai": ("Q233071",), "hongze-lake": ("Q31845950",), "ust-ilimsk": ("Q1973182",), "pearl-river": ("Q216941",),
}
GENERIC = set("plain plains basin mountains range plateau desert islands island sea ocean bay gulf coast peninsula hills shield valley sound strait channel "
              "cape highlands lowland lowlands uplands archipelago escarpment steppe swamp marsh of the north south east west northern southern eastern western great".split())
LAND, LAKE, ICE, TOWN, RIVER, BORDER, REGION, ROAD, RAIL, REEF = range(1, 11)
CITY, AIRPORT, RUNWAY, PEAK = range(20, 24)


def read(name):
    meta, _, geometry, columns = pyogrio.raw.read(f"/vsizip/{SRC / name}.zip", encoding="utf8")
    return shapely.make_valid(shapely.from_wkb(geometry)), {k.lower(): v for k, v in zip(meta["fields"], columns)}


def project(geometry):
    """Longitude and latitude to the unit square of Web Mercator, y downwards."""
    def to(c):
        lat = np.radians(np.clip(c[:, 1], -85.0511, 85.0511))
        return np.c_[(c[:, 0] + 180) / 360, 0.5 - np.arcsinh(np.tan(lat)) / (2 * math.pi)]
    return shapely.transform(geometry, to)


class Writer:
    def __init__(self):
        self.data = bytearray()

    def number(self, value):
        while value > 127:
            self.data.append(value & 127 | 128)
            value >>= 7
        self.data.append(value)

    def step(self, value):
        self.number((value << 1) ^ (value >> 63))

    def text(self, value):
        raw = value.encode()
        self.number(len(raw))
        self.data += raw

    def shape(self, points):
        self.number(len(points))
        x = y = 0
        for a, b in points.tolist():
            self.step(a - x)
            self.step(b - y)
            x, y = a, b


def pieces(geometry):
    """Rings of polygons and lines of everything else, as coordinate arrays."""
    parts = shapely.get_parts(geometry)
    kinds = shapely.get_type_id(parts)
    while (kinds > 3).any():
        parts = shapely.get_parts(parts)
        kinds = shapely.get_type_id(parts)
    for part, kind in zip(parts, kinds):
        if kind == 3:
            yield from (shapely.get_coordinates(r) for r in (part.exterior, *part.interiors))
        elif kind == 1:
            yield shapely.get_coordinates(part)


def merged(geometry):
    lines = [shapely.linestrings(p) for p in pieces(geometry) if len(p) > 1]
    return np.atleast_1d(shapely.line_merge(shapely.multilinestrings(lines))) if lines else geometry[:0]


def whole(points, size, offset=(0, 0)):
    q = np.rint((points - offset) * size).astype(np.int64)
    return q[np.r_[True, (np.diff(q, axis=0) != 0).any(1)]]


def tones():
    """Colour code of a river or lake by catalogue slug, Wikidata identity and source name. Zero is plain blue."""
    places, code = json.loads(WATER_SETS.read_text())["places"], {}
    for number, row in enumerate(json.loads(WATER_TONES.read_text())["tones"], 1):
        for slug in row["places"]:
            for key in (slug, places[slug].get("wikidata"), *UPPER_COURSES.get(slug, ())):
                if key:
                    code[key] = number
        code.update({key: number for key in row["others"] + row["names"]})
    return code


def courses():
    """Rivers of build-rivers.py, cut where their width changes."""
    with np.load(SRC / "rivers.npz") as z:
        r = {k: z[k] for k in z.files}
    return shapely.linestrings(r["points"], indices=np.repeat(np.arange(len(r["rank"])), np.diff(r["starts"]))), r


def sources():
    """Every layer as (code, class, geometry in the unit square)."""
    layers, tone = [], tones()

    def coloured(rank, ids, names, other=0):
        """The class of a water holds its rank in the lower half of the byte and its colour in the upper half."""
        listed = np.array([tone.get(clean(i), 0) or (0 if clean(i) else tone.get(clean(n), 0)) for i, n in zip(ids, names)])
        return rank + 16 * np.where(listed > 0, listed, np.maximum(other, 0))

    def add(code, geometry, classes):
        layers.append((code, np.asarray(classes, dtype=int), project(geometry)))

    land, _ = read("ne_10m_land")
    add(LAND, land, np.zeros(len(land)))
    for name in ("ne_10m_lakes", "ne_10m_lakes_europe", "ne_10m_lakes_north_america"):
        g, f = read(name)
        add(LAKE, g, coloured(np.clip(f["scalerank"].astype(float), 0, 12).astype(int), f.get("wikidataid", [""] * len(g)), f["name"]))
    for code, name in ((ICE, "ne_10m_glaciated_areas"), (TOWN, "ne_10m_urban_areas")):
        g, f = read(name)
        add(code, g, np.zeros(len(g)))
    geometry, r = courses()
    keep = r["rank"] < 100  # no river is drawn through a lake
    # The width goes above the byte of the class and is written after it.
    add(RIVER, geometry[keep], (coloured(r["rank"], r["identity"], r["name"], r["colour"]) + 256 * r["code"])[keep])
    g, f = read("ne_10m_admin_0_boundary_lines_land")
    agreed = np.array([str(c).startswith("International boundary") for c in f["featurecla"]])
    add(BORDER, g, np.where(agreed, 0, 1))
    g, f = read("ne_10m_admin_1_states_provinces_lines")
    add(REGION, g, np.zeros(len(g)))
    g, f = read("ne_10m_roads")
    first, second = np.isin(f["type"], ["Major Highway", "Beltway", "Bypass"]), np.isin(f["type"], ["Secondary Highway"])
    keep = f["featurecla"] != "Ferry"
    add(ROAD, g[keep], np.where(first, 0, np.where(second, 1, 2))[keep])
    g, f = read("ne_10m_railroads")
    add(RAIL, g, np.zeros(len(g)))
    g, f = read("ne_10m_reefs")
    add(REEF, g, np.zeros(len(g)))
    return layers


DETAIL = {LAND: 2.2, LAKE: 2.2, ICE: 5, TOWN: 5, RIVER: 2.6, BORDER: 2.2, REGION: 4, ROAD: 5, RAIL: 7, REEF: 3}
OVERVIEW = {LAKE: (4, 5), RIVER: (4, 6), BORDER: (3, 1), REGION: (6, 0)}  # tolerance, highest class


def cut(task):
    """Encoded line and area layers of one tile."""
    grid, column, row, layers = task
    box = np.array([column, row, column + 1, row + 1]) / grid
    w = Writer()
    groups = 0
    for code, classes, trees in layers:
        tolerance = DETAIL[code] if grid == 16 else OVERVIEW[code][0]
        unit = 1 / (grid * EXTENT)
        pad = 24 * unit
        area = code in (LAND, LAKE, ICE, TOWN)
        near = shapely.clip_by_rect(trees, *(box + [-pad, -pad, pad, pad])) if len(trees) else trees
        keep = ~shapely.is_empty(near)
        for kind in np.unique(classes[keep]):
            geometry = near[keep & (classes == kind)]
            if not area:
                geometry = merged(geometry)
            geometry = shapely.simplify(geometry, tolerance * unit, preserve_topology=area)
            shapes = []
            for points in pieces(geometry):
                q = whole(points, grid * EXTENT, box[:2])
                if area:
                    q = q[:-1] if len(q) > 1 and (q[0] == q[-1]).all() else q
                    if len(q) < 3 or np.ptp(q[:, 0]) * np.ptp(q[:, 1]) < (30 if code == LAND else 60):
                        continue
                elif len(q) < 2:
                    continue
                shapes.append(q)
            if shapes:
                groups += 1
                w.data += bytes([code, int(kind) % 256])
                if code == RIVER:
                    w.data.append(int(kind) // 256)
                w.number(len(shapes))
                for q in shapes:
                    w.shape(q)
    return grid, column, row, groups, bytes(w.data)


def clean(value):
    value = str(value or "").strip()
    return "" if value in ("None", "nan") else value


def names(w, base, local):
    """The base name, then only those languages that differ from it."""
    mask, extra = 0, []
    for i, language in enumerate(LANGUAGES):
        other = local.get(language, "")
        if other and other != base:
            mask |= 1 << i
            extra.append(other)
    w.text(base)
    w.data.append(mask)
    for other in extra:
        w.text(other)


def cities():
    _, f = read("ne_10m_populated_places")
    known, spots = {}, collections.defaultdict(list)
    for i in range(len(f["name"])):
        local = {l: clean(f[f"name_{l}"][i]) for l in LANGUAGES}
        record = dict(local=local, rank=int(f["scalerank"][i]))
        if f["geonamesid"][i] and f["geonamesid"][i] > 0:
            known[int(f["geonamesid"][i])] = record
        spots[clean(f["nameascii"][i]).lower()].append((float(f["latitude"][i]), float(f["longitude"][i]), record))
    result = []
    with zipfile.ZipFile(SRC / "cities1000.zip") as archive:
        for line in io.TextIOWrapper(archive.open("cities1000.txt"), "utf8"):
            r = line.rstrip("\n").split("\t")
            people, code = int(r[14]), r[7]
            capital = code == "PPLC"
            if code in ("PPLX", "PPLH", "PPLQ", "PPLW") or people < 2000 and not capital or code == "PPL" and any(c.isdigit() for c in r[1]):
                continue
            lat, lon = float(r[4]), float(r[5])
            match = known.get(int(r[0])) or next((m for a, b, m in spots.get(r[2].lower(), ()) if abs(a - lat) < 0.2 and abs(b - lon) < 0.3), None)
            # Weight of the city on the map: people first, and a capital or a well-known small place (Reykjavik, Nuuk) a little more.
            weight = math.log2(max(people, 1000)) * 8
            if match:
                weight = max(weight, 168 - match["rank"] * 8)
            result.append((lon, lat, min(255, round(weight)), int(capital), r[1], match["local"] if match else {}))
    return result


def airfields():
    rows = [r for r in csv.DictReader(open(SRC / "airports.csv", encoding="utf8")) if r["type"] in ("large_airport", "medium_airport", "small_airport")]
    points, kinds = [], {}
    for r in rows:
        scheduled = r["scheduled_service"] in ("yes", "1")
        kind = 0 if scheduled and r["type"] == "large_airport" else 1 if scheduled else 2 if r["type"] != "small_airport" else 3
        kinds[r["ident"]] = kind
        points.append((float(r["longitude_deg"]), float(r["latitude_deg"]), kind, r["iata_code"] if scheduled else ""))
    strips = []
    for r in csv.DictReader(open(SRC / "runways.csv", encoding="utf8")):
        if r["closed"] == "1" or r["airport_ident"] not in kinds:
            continue
        try:
            a, b = (float(r["le_longitude_deg"]), float(r["le_latitude_deg"])), (float(r["he_longitude_deg"]), float(r["he_latitude_deg"]))
        except ValueError:
            continue
        # Two ends further apart than any runway, or at the same spot, are mistakes in the source.
        length = math.hypot((a[0] - b[0]) * math.cos(math.radians(a[1])), a[1] - b[1]) * 111_320
        if 150 < length < 8000:
            strips.append((*a, *b, min(255, round(float(r["width_ft"] or 0) * 0.3048)) or 30))
    return points, strips


def peaks():
    g, f = read("ne_10m_geography_regions_elevation_points")
    result = []
    for i in range(len(g)):
        if f["featurecla"][i] in ("mountain", "spot elevation") and clean(f["name"][i]) and f["elevation"][i] > 0:
            result.append((*shapely.get_coordinates(g[i])[0], int(f["scalerank"][i]), int(f["elevation"][i]), clean(f["name"][i]), {l: clean(f[f"name_{l}"][i]) for l in LANGUAGES}))
    return result


def spots(points):
    """Points sorted into the 16 x 16 tiles with their place in the unit square."""
    tiles = collections.defaultdict(list)
    where = project(shapely.points([(p[0], p[1]) for p in points]))
    for p, (x, y) in zip(points, shapely.get_coordinates(where).tolist()):
        tiles[min(15, int(x * 16)), min(15, int(y * 16))].append((x, y, p))
    return tiles


def labels():
    """Names of seas, ranges, deserts and islands."""
    w, rows = Writer(), []
    kinds = {"ocean": 0, "sea": 1, "gulf": 1, "bay": 1, "strait": 1, "sound": 1, "channel": 1, "range/mtn": 2, "plateau": 2, "foothills": 2, "desert": 3,
             "plain": 3, "basin": 3, "lowland": 3, "tundra": 3, "wetlands": 3, "island": 4, "island group": 4, "peninsula": 4, "pen/cape": 4}
    for name in ("ne_10m_geography_marine_polys", "ne_10m_geography_regions_polys"):
        g, f = read(name)
        for i in range(len(g)):
            kind, rank = kinds.get(clean(f["featurecla"][i]).lower()), int(f["scalerank"][i])
            local = {l: clean(f[f"name_{l}"][i]) for l in LANGUAGES}
            base = local["en"] or clean(f["name"][i]).title()
            # The source fills gaps with the English name. "Baltic Plains" in the middle of a Polish map helps nobody, "Sahara" does.
            # One Czech upland carries the Polish name of a hill in Krakow.
            untranslated = "Krzemionki" in local["pl"] or not all(local.values()) or any(w in GENERIC for w in base.lower().split()) and any(local[l].lower() == base.lower() for l in LANGUAGES if l != "en")
            if kind is None or rank > 6 or not base or untranslated:
                continue
            flat = project(g[i])
            x0, y0, x1, y1 = flat.bounds
            spot = shapely.maximum_inscribed_circle(flat, tolerance=max(x1 - x0, y1 - y0) / 60).coords[0] if x1 - x0 < 0.9 else flat.representative_point().coords[0]
            rows.append((rank, kind, spot, math.sqrt(flat.area), base, local))
    w.number(len(rows))
    for rank, kind, (x, y), size, base, local in sorted(rows, key=lambda r: (r[0], r[4])):
        w.data += bytes([kind, rank, min(255, round(size * 1000))])
        w.number(round(x * 65536))
        w.number(round(y * 65536))
        names(w, base, local)
    return bytes(w.data)


def waters():
    """Course or shore of the rivers and lakes of the collections, to light up the ones the traveller has visited."""
    places = json.loads(WATER_SETS.read_text())["places"]
    lake_points = {s: shapely.Point(float(p["lon"]), float(p["lat"])) for s, p in places.items() if p["kind"] == "LAKE"}
    geometry, ids = [], []
    g, r = courses()
    geometry.append(g)
    ids += [(0, str(v)) for v in r["identity"]]
    for name in ("ne_10m_lakes", "ne_10m_lakes_europe", "ne_10m_lakes_north_america"):
        g, f = read(name)
        geometry.append(g)
        ids += [(1, clean(v)) for v in f.get("wikidataid", [""] * len(g))]
    geometry = np.concatenate(geometry)
    widths = np.r_[r["code"], np.zeros(len(geometry) - len(r["code"]), int)]
    marine, f = read("ne_10m_geography_marine_polys")
    caspian = marine[f["name"] == "Caspian Sea"]
    w, rows, missing, tone = Writer(), [], [], tones()
    for slug, place in places.items():
        lake = int(place["kind"] == "LAKE")
        wanted = {place.get("wikidata"), *UPPER_COURSES.get(slug, ())} - {None, ""}
        mine = np.array([l == lake and i in wanted for l, i in ids])
        if lake:
            # The source gives Lake Maggiore the identity of Lake Como: a shore around another lake's position is not this lake.
            mine &= ~np.any([shapely.intersects(geometry, p) for other, p in lake_points.items() if other != slug], axis=0)
        found = geometry[mine] if slug != "caspian-sea" else caspian
        if not len(found) and lake:
            here = shapely.Point(float(place["lon"]), float(place["lat"]))
            under = np.array([l == 1 for l, _ in ids]) & shapely.dwithin(geometry, here, 0.01)
            found = geometry[under]
        if not len(found):
            # Too small for the source: the app shows a glowing point at the catalogue position, never an invented course.
            missing.append(slug)
            found = shapely.points([(float(place["lon"]), float(place["lat"]))])
        flat = project(found)
        size = 262144
        shapes = []  # width, points
        if slug in missing:
            shapes.append((0, np.rint(shapely.get_coordinates(flat) * size).astype(np.int64)))
        elif lake:
            shapes += [(0, whole(p, size)) for p in pieces(shapely.simplify(flat, 1.3 / size))]
        else:
            for code in np.unique(widths[mine]):
                lines = np.atleast_1d(shapely.line_merge(shapely.union_all(flat[widths[mine] == code])))
                shapes += [(int(code), whole(p, size)) for p in pieces(shapely.simplify(lines, 1.3 / size))]
        shapes = [q for q in shapes if slug in missing or len(q[1]) > 1]
        # The backend casts the bare MD5 for curated places, but sets the version bits of a UUID for UNESCO sites.
        keys = [hashlib.md5(f"TRIPVENTORY_SIGHT:{slug}".encode()).digest()]
        if slug in UNESCO_TWINS:
            keys.append(uuid.UUID(bytes=hashlib.md5(f"UNESCO_WHC:SITE:{UNESCO_TWINS[slug]}".encode()).digest(), version=3).bytes)
        rows.append((lake + 2 * tone.get(slug, 0), keys, shapes))
    w.number(len(rows))
    for look, keys, shapes in rows:
        w.data += bytes([look, len(keys)])
        for key in keys:
            w.data += key
        w.number(len(shapes))
        for code, q in shapes:
            if not look & 1:
                w.data.append(code)
            w.shape(q)
    print("waters", len(rows), "without a course in the source:", *missing)
    return bytes(w.data)


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    layers = sources()
    tasks = []
    for grid in (4, 16):
        for row in range(grid):
            for column in range(grid):
                box = shapely.box(column / grid, row / grid, (column + 1) / grid, (row + 1) / grid).buffer(0.002)
                part = []
                for code, classes, geometry in layers:
                    if grid == 4 and code not in OVERVIEW:
                        continue
                    keep = shapely.intersects(shapely.box(*shapely.bounds(geometry).T), box)
                    if grid == 4:
                        keep &= (classes % 16 if code in (RIVER, LAKE) else classes) <= OVERVIEW[code][1]
                    if keep.any():
                        part.append((code, classes[keep], geometry[keep]))
                tasks.append((grid, column, row, part))
    with ProcessPoolExecutor(3) as pool:
        tiles = {(g, c, r): (n, data) for g, c, r, n, data in pool.map(cut, tasks, chunksize=4)}
    fields, strips = airfields()
    points = {CITY: cities(), AIRPORT: fields, RUNWAY: strips, PEAK: peaks()}
    print({k: len(v) for k, v in points.items()})
    sorted_points = {k: spots(v) for k, v in points.items()}
    sizes, files = collections.Counter(), {}
    for (grid, column, row), (groups, data) in tiles.items():
        if groups:
            files[f"v{grid}-{column}-{row}"] = bytes([groups]) + data
        w, groups = Writer(), 0
        if grid == 16:
            for code, tiled in sorted_points.items():
                rows = tiled.get((column, row))
                if not rows:
                    continue
                groups += 1
                w.data += bytes([code, 0])
                w.number(len(rows))
                before = len(w.data)
                if code == CITY:
                    rows.sort(key=lambda p: (-p[2][3], -p[2][2], p[2][4]))
                for x, y, p in rows:
                    steps = 16 * EXTENT * (8 if code == RUNWAY else 1)  # runways to about 20 m
                    w.number(round((x - column / 16) * steps))
                    w.number(round((y - row / 16) * steps))
                    if code == CITY:
                        w.data += bytes([p[2], p[3]])
                        names(w, p[4], p[5])
                    elif code == AIRPORT:
                        w.data.append(p[2])
                        w.text(p[3])
                    elif code == RUNWAY:
                        ex, ey = shapely.get_coordinates(project(shapely.Point(p[2], p[3])))[0]
                        w.step(round((ex - x) * steps))
                        w.step(round((ey - y) * steps))
                        w.data.append(p[4])
                    else:
                        w.data.append(p[2])
                        w.number(p[3])
                        names(w, p[4], p[5])
                sizes[code] += len(w.data) - before
        if groups:
            files[f"p{grid}-{column}-{row}"] = bytes([groups]) + bytes(w.data)
    for name, data in files.items():
        blob = b"TVA1" + data
        if len(blob) > 500_000:
            raise SystemExit(f"{name}: {len(blob)} bytes")
        (OUT / f"{name}.bin").write_bytes(blob)
        sizes[name.split("-")[0]] += len(blob)
    for name, blob in (("labels", labels()), ("waters", waters())):
        (OUT / f"{name}.bin").write_bytes(b"TVA1" + blob)
        sizes[name] = len(blob) + 4
    print(dict(sizes), "largest", sorted((p.stat().st_size, p.name) for p in OUT.glob("*.bin"))[-4:])


if __name__ == "__main__":
    main()
