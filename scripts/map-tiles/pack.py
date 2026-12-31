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
import base64
import hashlib
import re
import json
import math
import multiprocessing
import pathlib
import struct
import subprocess
import sys
import tempfile
import zlib

import render

ROOT = pathlib.Path(__file__).resolve().parents[2]
OUTLINES = ROOT / "composeApp/src/commonMain/composeResources/files/map/world_territories.bin"
MIN_ZOOM, MAX_ZOOM = 3, 13
MAX_TILE, MAX_HEAD = 2 * 1024 * 1024, 2 * 1024 * 1024
MAX_EDITION_BYTES = 16_000_000_000
MAX_SHARD_BYTES = MAX_EDITION_BYTES // 8
BUCKET = re.compile(r"[a-z0-9][a-z0-9._-]{1,61}[a-z0-9]")
KEY = re.compile(r"[A-Z][A-Z_]{1,39}")
EDITION = re.compile(r"20[0-9]{6}")
SHA = re.compile(r"[a-f0-9]{64}")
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


def build_pack(key, all_rings, build, out, pool, edition=None):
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
    levels = [[z, len(plan[z]), sum(len(images[z, x, y]) for x, y in plan[z])] for z in sorted(plan)]
    write_country(out,key,edition or build,runs,tiles,levels,base,names)
    print(f"{key}: whole country to zoom {base}, {len(names)} cities, {len(tiles)} tiles, {sum(map(len, tiles)) / 1e6:.1f} MB", flush=True)


def supported_keys():
    return sorted(set(outlines()) - SUBUNITS - WITHOUT_MAP)


def _identities(key, edition):
    if not KEY.fullmatch(key) or not EDITION.fullmatch(edition):
        raise ValueError("Invalid country or source edition")


def _png(tile):
    """Bounded, non-interlaced 512px PNG, as produced by Mapnik's png8 renderer."""
    if not 57 <= len(tile) <= MAX_TILE or tile[:8] != b"\x89PNG\r\n\x1a\n":
        return False
    depths = {0: (1, 2, 4, 8, 16), 2: (8, 16), 3: (1, 2, 4, 8), 4: (8, 16), 6: (8, 16)}
    channels = {0: 1, 2: 3, 3: 1, 4: 2, 6: 4}
    at, palette, transparency, started, ended = 8, None, False, False, False
    compressed = bytearray()
    while at + 12 <= len(tile):
        size = struct.unpack_from(">I", tile, at)[0]
        stop = at + 12 + size
        kind = tile[at+4:at+8]
        if stop > len(tile) or not re.fullmatch(rb"[A-Za-z]{2}[A-Z][A-Za-z]", kind):
            return False
        data = memoryview(tile)[at+8:stop-4]
        if zlib.crc32(memoryview(tile)[at+4:stop-4]) != struct.unpack_from(">I", tile, stop-4)[0]:
            return False
        if at == 8:
            if kind != b"IHDR" or size != 13:
                return False
            w, h, depth, colour, compression, filtering, interlace = struct.unpack(">IIBBBBB", data)
            if (w, h) != (512, 512) or depth not in depths.get(colour, ()) or compression or filtering or interlace:
                return False
        elif kind == b"IHDR":
            return False
        elif kind == b"PLTE":
            if started or palette is not None or colour in (0, 4) or not 3 <= size <= 768 or size % 3:
                return False
            palette = size // 3
            if colour == 3 and palette > 1 << depth:
                return False
        elif kind == b"tRNS":
            if started or transparency or not ((colour == 0 and size == 2) or (colour == 2 and size == 6)
                    or (colour == 3 and palette is not None and 1 <= size <= palette)):
                return False
            transparency = True
        elif kind == b"IDAT":
            if ended or colour == 3 and palette is None:
                return False
            started = True
            compressed.extend(data)
        elif kind == b"IEND":
            if size or stop != len(tile) or not compressed:
                return False
            # Verify the bounded pixel stream before pinning the bytes consumed by native/browser image decoders.
            stride = (512 * channels[colour] * depth + 7) // 8 + 1
            expected = 512 * stride
            try:
                decoder = zlib.decompressobj()
                pixels = decoder.decompress(compressed, expected + 1)
            except zlib.error:
                return False
            return (len(pixels) == expected and decoder.eof and not decoder.unused_data
                    and not decoder.unconsumed_tail and all(value <= 4 for value in pixels[::stride]))
        else:
            if not (kind[0] & 32) or kind in (b"acTL", b"fcTL", b"fdAT"):
                return False  # unknown critical chunk, or animation not part of a static map
            if started:
                ended = True
        at = stop
    return False


def write_country(out, key, edition, runs, tiles, levels, base, names):
    """One immutable TVP1 .pack: header pins every tile; index pins header and full object."""
    _identities(key,edition)
    keys = [(z,x,y) for z,y,x0,x1 in runs for x in range(x0,x1+1)]
    if not 0 < len(keys) <= MAX_TILES or len(keys)!=len(tiles) or keys!=sorted(set(keys),key=lambda k:(k[0],k[2],k[1])):
        raise ValueError("Invalid country tile order")
    if any(not MIN_ZOOM<=z<=MAX_ZOOM or not 0<=x<(1<<z) or not 0<=y<(1<<z) for z,x,y in keys):
        raise ValueError("Invalid country tile coordinates")
    if not all(_png(tile) for tile in tiles):
        raise ValueError("Invalid country PNG")
    computed=[[z,sum(k[0]==z for k in keys),sum(len(t) for k,t in zip(keys,tiles) if k[0]==z)] for z in sorted({k[0] for k in keys})]
    if levels!=computed:
        raise ValueError("Level metadata mismatch")
    payload=json.dumps({"key":key,"edition":edition,"runs":runs,"sizes":[len(t) for t in tiles],
                        "hashes":[hashlib.sha256(t).hexdigest() for t in tiles]},separators=(",",":")).encode()
    header=b"TVP1"+struct.pack(">I",len(payload))+payload
    if len(header)>MAX_HEAD:
        raise ValueError("Country header exceeds cap")
    path=out/f"{key}.pack"
    if (out/f"{key}.json").exists():
        raise FileExistsError("Country already built")
    sha, md5=hashlib.sha256(),hashlib.md5(usedforsecurity=False)
    with path.open("wb") as file:
        for part in (header,*tiles):
            file.write(part); sha.update(part); md5.update(part)
    entry={"head":len(header),"headSha256":hashlib.sha256(header).hexdigest(),"packBytes":path.stat().st_size,
           "packSha256":sha.hexdigest(),"md5":base64.b64encode(md5.digest()).decode(),
           "edition":edition,"levels":levels,"base":base,"cities":names[:3],"cityCount":len(names)}
    (out/f"{key}.json").write_text(json.dumps(entry,ensure_ascii=False))


def validate_pack(path, key, entry):
    """Recheck exact immutable bytes and each declared PNG; stream by tile."""
    _identities(key,entry["edition"])
    if path.stat().st_size!=entry["packBytes"]:
        raise ValueError("Pack length mismatch")
    sha, md5=hashlib.sha256(),hashlib.md5(usedforsecurity=False)
    with path.open("rb") as f:
        head=f.read(entry["head"]); sha.update(head); md5.update(head)
        if len(head)!=entry["head"] or head[:4]!=b"TVP1" or int.from_bytes(head[4:8],"big")!=len(head)-8 or hashlib.sha256(head).hexdigest()!=entry["headSha256"]:
            raise ValueError("Header digest/length mismatch")
        obj=json.loads(head[8:])
        if obj["key"]!=key or obj["edition"]!=entry["edition"]:
            raise ValueError("Header identity mismatch")
        keys=[(z,x,y) for z,y,x0,x1 in obj["runs"] for x in range(x0,x1+1)]
        if not 0<len(keys)<=MAX_TILES or keys!=sorted(set(keys),key=lambda k:(k[0],k[2],k[1])) or len(keys)!=len(obj["sizes"]) or len(keys)!=len(obj["hashes"]):
            raise ValueError("Tile count/order mismatch")
        if any(not MIN_ZOOM<=z<=MAX_ZOOM or not 0<=x<(1<<z) or not 0<=y<(1<<z) for z,x,y in keys):
            raise ValueError("Invalid tile coordinates")
        for size,digest in zip(obj["sizes"],obj["hashes"]):
            if not 24<=size<=MAX_TILE:
                raise ValueError("Tile size cap")
            tile=f.read(size); sha.update(tile); md5.update(tile)
            if len(tile)!=size or not _png(tile) or hashlib.sha256(tile).hexdigest()!=digest:
                raise ValueError("Tile digest mismatch")
        if f.read(1) or sha.hexdigest()!=entry["packSha256"] or base64.b64encode(md5.digest()).decode()!=entry["md5"]:
            raise ValueError("Pack digest mismatch")
    computed=[[z,sum(k[0]==z for k in keys),sum(size for k,size in zip(keys,obj["sizes"]) if k[0]==z)] for z in sorted({k[0] for k in keys})]
    if computed!=entry["levels"]:
        raise ValueError("Pack levels mismatch")


def index(folder, base_url=None, approved_bucket=None, expected=None, require_packs=False, shard_budget=False, require_publication=False):
    packs={p.stem:json.loads(p.read_text()) for p in sorted(folder.glob("*.json"))}
    if not packs or expected is not None and set(packs)!=set(expected):
        raise ValueError("Missing or unexpected countries")
    editions={entry["edition"] for entry in packs.values()}
    if len(editions)!=1:
        raise ValueError("Mixed source editions")
    edition=editions.pop()
    for key,entry in packs.items():
        _identities(key,edition)
        if not 9<=entry["head"]<=MAX_HEAD or not SHA.fullmatch(entry["headSha256"]) or not SHA.fullmatch(entry["packSha256"]):
            raise ValueError("Invalid pack digest metadata")
        levels=entry["levels"]
        if not levels or [z for z,_,_ in levels]!=list(range(3,levels[-1][0]+1)) or any(not 3<=z<=13 or not 0<n<=MAX_TILES or not 0<b<=n*MAX_TILE for z,n,b in levels) or sum(n for _,n,_ in levels)>MAX_TILES:
            raise ValueError("Invalid pack level metadata")
        if entry["packBytes"]!=entry["head"]+sum(b for _,_,b in levels):
            raise ValueError("Invalid pack length metadata")
        if len(base64.b64decode(entry["md5"],validate=True))!=16:
            raise ValueError("Invalid MD5 metadata")
        if require_packs:
            validate_pack(folder/f"{key}.pack",key,entry)
        if require_publication and entry.get("published") is not True:
            raise ValueError("Public verification receipt missing")
    if require_packs and {p.stem for p in folder.glob("*.pack")}!=set(packs):
        raise ValueError("Unexpected pack")
    total=sum(e["packBytes"] for e in packs.values())
    if total>(MAX_SHARD_BYTES if shard_budget else MAX_EDITION_BYTES):
        raise ValueError("Storage cap exceeded; do not publish")
    if base_url is not None and (not approved_bucket or not BUCKET.fullmatch(approved_bucket)
            or base_url!=f"https://storage.googleapis.com/{approved_bucket}/countries/{edition}"):
        raise ValueError("Unapproved or noncanonical GCS bucket")
    if require_publication and (base_url is None or expected is None):
        raise ValueError("Activation needs exact approved bucket and full expected set")
    # Keep dry-run output deliberately unpinned; a publication receipt cannot leak into clients.
    return json.dumps({"baseUrl":base_url,"approvedBucket":approved_bucket,"countries":{
        k:{name:value for name,value in entry.items() if name not in ("md5","published")} for k,entry in packs.items()
    }},ensure_ascii=False,separators=(",",":"))


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("keys", nargs="*")
    parser.add_argument("--build", help="date of a Protomaps build (yyyymmdd) or the path of a local archive")
    parser.add_argument("--out", type=pathlib.Path)
    parser.add_argument("--shard", help="i/n: every n-th country, starting at i")
    parser.add_argument("--index", type=pathlib.Path, help="print the index the app bundles for a folder of packs")
    parser.add_argument("--base-url")
    parser.add_argument("--approved-bucket")
    parser.add_argument("--edition")
    parser.add_argument("--require-packs", action="store_true")
    parser.add_argument("--shard-budget", action="store_true")
    parser.add_argument("--require-publication", action="store_true")
    parser.add_argument("--whole-world", action="store_true")
    parser.add_argument("--expected", nargs="+")
    args = parser.parse_args()
    if args.index:
        if args.base_url and not args.require_publication:
            parser.error("production index requires verified public objects")
        if args.require_publication and not args.whole_world:
            parser.error("activation index requires the complete supported world")
        expected=supported_keys() if args.whole_world else args.expected
        if args.shard:
            first,step=map(int,args.shard.split("/"))
            expected=supported_keys()[first::step]
        print(index(args.index,args.base_url,args.approved_bucket,expected,args.require_packs,args.shard_budget,args.require_publication))
        return
    if not args.build or not args.out or bool(args.keys) == bool(args.shard):
        parser.error("give --build, --out and either country keys or --shard")
    if not EDITION.fullmatch(args.edition or args.build):
        parser.error("give source edition yyyymmdd for a local archive")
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
                build_pack(key, all_rings, args.build, args.out, pool, args.edition)
            except Exception as error:
                failed.append(key)
                print(f"{key}: FAILED {error}", file=sys.stderr, flush=True)
    if failed:
        sys.exit(f"Not built: {' '.join(failed)}")


if __name__ == "__main__":
    main()
