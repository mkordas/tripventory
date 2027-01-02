#!/usr/bin/env python3
"""Rebuilds files/map/world_territories.bin (TVM2) with borders that neighbours share.

Source: Natural Earth 1:10m (public domain), https://naturalearth.s3.amazonaws.com/10m_cultural/
ne_10m_admin_0_{countries,countries_iso,countries_pol,map_subunits,map_units,disputed_areas}.zip
Needs shapely and pyshp. Never runs in a build or CI.

The territory keys come from a pinned, reviewed baseline. Match stable Natural Earth ISO/admin/source identifiers first; spatial overlap selects only the best representation of that same identity. Never infer ownership from proximity.
Source arcs with shared vertices are simplified once in both adjacent rings before the existing per-ring TVM2 quantization.
This reduces simplification gaps; it does not invent an owner for indeterminate source areas.

Usage: build-territories.py <directory with the zips> <reviewed baseline.bin> [world_territories.bin]
"""
import collections
import hashlib
import io
import math
import pathlib
import struct
import sys
import zipfile

import shapefile
from shapely import make_valid
from shapely.geometry import Polygon, shape
from shapely.ops import unary_union
from shapely.strtree import STRtree

ROOT = pathlib.Path(__file__).resolve().parents[2]
TARGET = ROOT / "composeApp/src/commonMain/composeResources/files/map/world_territories.bin"
LAYERS = ("countries", "countries_iso", "countries_pol", "disputed_areas", "map_subunits", "map_units")
SOURCE_SHA256 = {
    "countries": "ce1ac7036499a0edd641fbc093cd209a98f96a49d2eca8480aaacad35138a7f6",
    "countries_iso": "9a097f5c5fe0cd2e0f1f120a507f9f8e421c6ff7e20a2e4c8621311081b55453",
    "countries_pol": "eef38fb79a91f9d26e1645f761dfafe9550ec217c73ac443f824581d42f5f197",
    "disputed_areas": "a250c1cf8ab68898399928a1fa1d5c242eb4de6335cb51a7f7a7f12a9f3c8438",
    "map_subunits": "c2fd677e0ef254d7d6d37c92f9779a0ff69c2ab66f503dbe2a6f0cf4bbd8a199",
    "map_units": "45bebe2aaf8bf42b9daf4428594925bcb11eabd32fe9dc6e0acf681438053eb5",
}
BASELINE_SHA256 = "4fe2febc40cefc0798f7c55a6b23728308cdb6cf0aca0df09fc68a3e7f0c6261"
# Stable Natural Earth identifiers for the 21 app-defined, non-ISO keys. The three
# Caribbean Netherlands children share a source feature and select only their old
# constituent polygons; the parent can retain the complete source feature.
SPECIAL = {
    "ABKHAZIA": "B35", "SOUTH_OSSETIA": "B37", "TRANSNISTRIA": "B36",
    "KOSOVO": "KOS", "NORTHERN_CYPRUS": "CYN", "SOMALILAND": "SOL",
    "ENGLAND": "ENG", "SCOTLAND": "SCT", "WALES": "WLS", "NORTHERN_IRELAND": "NIR",
    "BONAIRE": "BES", "SINT_EUSTATIUS": "BES", "SABA": "BES",
    "GUERNSEY_ISLAND": "GGG", "ALDERNEY": "GGA", "SARK": "GGS",
    "SAINT_HELENA_ISLAND": "SHS", "ASCENSION_ISLAND": "BAC", "TRISTAN_DA_CUNHA": "SHT",
    "SVALBARD": "NSV", "JAN_MAYEN": "NJM",
}
RELATED = (
    {"GBR", "ENGLAND", "SCOTLAND", "WALES", "NORTHERN_IRELAND"},
    {"BES", "BONAIRE", "SINT_EUSTATIUS", "SABA"},
    {"GGY", "GUERNSEY_ISLAND", "ALDERNEY", "SARK"},
    {"SHN", "SAINT_HELENA_ISLAND", "ASCENSION_ISLAND", "TRISTAN_DA_CUNHA"},
    {"SJM", "SVALBARD", "JAN_MAYEN"},
)
PARENT_VIEWS = {"GBR", "BES", "GGY", "SHN", "SJM"}
PARTITIONED = {"BONAIRE", "SINT_EUSTATIUS", "SABA"}
# These are explicitly indeterminate in the source and were not country-owned in
# the prior binary. Do not silently attribute them to adjacent states.
UNATTRIBUTED = {"Southern Patagonian Ice Field", "Siachen Glacier", "Bir Tawil"}
# Degrees of latitude, about 2 km; smaller outlines get 1/30 of their span.
TOLERANCE = 0.018
# Islands the current file lacks are added from this span in degrees.
MIN_ISLAND = 0.2
# Below docs/architecture/STATIC_DATA_STORAGE.md's 512 KiB.
MAX_BYTES = 512 * 1024


def read_outlines(data):
    assert data[:4] == b"TVM2"
    at, outlines = 6, collections.OrderedDict()
    for _ in range(struct.unpack(">H", data[4:6])[0]):
        size = data[at]
        key = data[at + 1:at + 1 + size].decode()
        at += 1 + size
        west, east, south, north, count = struct.unpack(">ffffH", data[at:at + 18])
        values = struct.unpack(f">{2 * count}H", data[at + 18:at + 18 + 4 * count])
        at += 18 + 4 * count
        outlines.setdefault(key, []).append([
            (west + x / 65535 * (east - west), south + y / 65535 * (north - south))
            for x, y in zip(values[::2], values[1::2])])
    if at != len(data):
        raise ValueError("Unexpected trailing outline bytes")
    return outlines


def read_layer(directory, layer):
    """(polygon, ring, record id, name, stable source attributes) for every part."""
    source = directory / f"ne_10m_admin_0_{layer}.zip"
    if hashlib.sha256(source.read_bytes()).hexdigest() != SOURCE_SHA256[layer]:
        raise ValueError(f"Unreviewed source edition: {layer}")
    with zipfile.ZipFile(source) as archive:
        def part(end):
            return io.BytesIO(archive.read(next(n for n in archive.namelist() if n.endswith(end))))
        reader = shapefile.Reader(shp=part(".shp"), dbf=part(".dbf"), shx=part(".shx"), encoding="utf-8")
        for record, item in enumerate(reader.iterShapeRecords()):
            geometry = shape(item.shape.__geo_interface__)
            for polygon in getattr(geometry, "geoms", [geometry]):
                record_data = item.record.as_dict()
                yield (polygon if polygon.is_valid else make_valid(polygon)), list(polygon.exterior.coords)[:-1], record, record_data["NAME"], record_data


def span(ring):
    xs, ys = zip(*ring)
    return max(max(xs) - min(xs), max(ys) - min(ys))


def belongs(key, attrs):
    if attrs["NAME"] in UNATTRIBUTED:
        return False
    if key in SPECIAL:
        code = SPECIAL[key]
        if key in PARTITIONED:
            return attrs["ISO_A3"] == code
        return code in (attrs["ADM0_A3"], attrs["GU_A3"], attrs["SU_A3"], attrs["BRK_A3"])
    # Do not use proximity or sovereign grouping to assign foreign polygons.
    # An assigned ISO code wins over an administrative parent in source layers.
    return (attrs["ISO_A3"] if attrs["ISO_A3"] != "-99" else attrs["ADM0_A3"]) == key


def select(outlines, layers):
    """The source rings of every key."""
    chosen = {}
    for key, rings in outlines.items():
        old = unary_union([make_valid(Polygon(r)) for r in rings])
        near = old.buffer(0.08)
        best = (0, None, [])
        for layer, (parts, tree) in layers.items():
            found = [int(i) for i in tree.query(near)
                     if parts[i][0].area > 0 and parts[i][0].intersection(near).area / parts[i][0].area > 0.6
                     and belongs(key, parts[i][4])]
            if not found:
                continue
            union = unary_union([parts[i][0] for i in found])
            score = union.intersection(old).area / union.union(old).area
            if score > best[0]:
                best = (score, layer, found)
        score, layer, found = best
        if score < 0.7:
            sys.exit(f"No source outline for {key} ({score:.2f})")
        chosen[key] = (layer, found)
    # Islands of the chosen features that no outline had yet go to the nearest key of that feature.
    owners, claimed = collections.defaultdict(set), collections.defaultdict(set)
    for key, (layer, found) in chosen.items():
        for i in found:
            owners[layer, layers[layer][0][i][2]].add(key)
            claimed[layer, key].add(layers[layer][0][i][1][0])
    result = {key: [layers[layer][0][i][1] for i in found] for key, (layer, found) in chosen.items()}
    # A feature of one layer may hold land that another key draws from a different layer.
    covered = [(key, layers[layer][0][i][0]) for key, (layer, found) in chosen.items() for i in found]
    covered_tree = STRtree([p for _, p in covered])
    added = []
    for (layer, record), keys in sorted(owners.items()):
        for polygon, ring, other, _, attrs in layers[layer][0]:
            if other != record or span(ring) < MIN_ISLAND:
                continue
            eligible = [k for k in sorted(keys) if k not in PARTITIONED and belongs(k, attrs)
                        and ring[0] not in claimed[layer, k]]
            if not eligible:
                continue
            key = min(eligible, key=lambda k: min(
                polygon.distance(layers[layer][0][i][0]) for i in chosen[k][1]))
            # Alternate parent/subunit views do not coexist, so child coverage must
            # not suppress the same small island in the parent and vice versa.
            def overlaps_other(other_key):
                return key == other_key or not any({key, other_key} <= group for group in RELATED)
            nearby = [covered[i][1] for i in covered_tree.query(polygon) if overlaps_other(covered[i][0])]
            nearby += [p for k,p in added if overlaps_other(k) and polygon.intersects(p)]
            if nearby and polygon.intersection(unary_union(nearby)).area > 0.5 * polygon.area:
                continue
            result[key].append(ring)
            claimed[layer, key].add(ring[0])
            added.append((key, polygon))
    return result


def simplified(line, tolerance):
    keep = {0, len(line) - 1}
    stack = [(0, len(line) - 1)]
    while stack:
        a, b = stack.pop()
        (ax, ay), (bx, by) = line[a], line[b]
        worst, index = 0.0, -1
        for i in range(a + 1, b):
            east = math.cos(math.radians(line[i][1]))
            dx, dy = (bx - ax) * east, by - ay
            size = dx * dx + dy * dy
            px, py = (line[i][0] - ax) * east, line[i][1] - ay
            t = 0 if size == 0 else max(0, min(1, (px * dx + py * dy) / size))
            d = math.hypot(px - t * dx, py - t * dy)
            if d > worst:
                worst, index = d, i
        if worst > tolerance:
            keep.add(index)
            stack += [(a, index), (index, b)]
    return [line[i] for i in sorted(keep)]


def simplify_together(rings):
    """Simplifies [rings] so that a stretch two of them share stays identical in both."""
    rings = [[(round(x, 6), round(y, 6)) for x, y in ring] for ring in rings]
    neighbours = collections.defaultdict(set)
    for ring in rings:
        for i, point in enumerate(ring):
            neighbours[point] |= {ring[i - 1], ring[(i + 1) % len(ring)]}
    cut = []
    for ring in rings:
        nodes = [i for i, p in enumerate(ring) if len(neighbours[p]) != 2]
        if len(nodes) < 2:
            # A loop with no junction, or one: start there (or at its first point in order) and halve it.
            start = nodes[0] if nodes else ring.index(min(ring))
            loop = ring[start:] + ring[:start]
            far = max(range(len(loop)), key=lambda i: math.dist(loop[0], loop[i]))
            ring, nodes = loop, [0, far]
        arcs = []
        for a, b in zip(nodes, nodes[1:] + [nodes[0] + len(ring)]):
            arcs.append(tuple((ring + ring)[a:b + 1]))
        cut.append(arcs)
    tolerance = {}
    for ring, arcs in zip(rings, cut):
        allowed = min(TOLERANCE, span(ring) / 30)
        for arc in arcs:
            name = min(arc, arc[::-1])
            tolerance[name] = min(allowed, tolerance.get(name, allowed))
    done = {name: simplified(name, allowed) for name, allowed in tolerance.items()}
    result = []
    for ring, arcs in zip(rings, cut):
        out = []
        for arc in arcs:
            name = min(arc, arc[::-1])
            piece = done[name] if name == arc else done[name][::-1]
            out += piece[:-1]
        result.append(out if len(out) >= 3 else ring)
    return result


def encode(entries):
    out = bytearray(b"TVM2" + struct.pack(">H", len(entries)))
    for key, ring in entries:
        xs, ys = zip(*ring)
        west, east, south, north = struct.unpack(">ffff", struct.pack(">ffff", min(xs), max(xs), min(ys), max(ys)))
        out += struct.pack(">B", len(key)) + key.encode()
        out += struct.pack(">ffffH", west, east, south, north, len(ring))
        for x, y in ring:
            out += struct.pack(">HH", *(max(0, min(65535, round((v - low) / ((high - low) or 1) * 65535)))
                                        for v, low, high in ((x, west, east), (y, south, north))))
    return bytes(out)


def validate_owners(data, baseline_keys):
    outlines = read_outlines(data)
    if set(outlines) != set(baseline_keys) or len(outlines) != 270:
        raise ValueError("Territory keys differ from the approved baseline")
    owners = collections.defaultdict(set)
    for key, rings in outlines.items():
        for ring in rings:
            # Rotated/reversed encodings of the identical outline are one shape.
            minimum = min(ring)
            signature = min(tuple(points[i:] + points[:i])
                            for points in (ring, ring[::-1])
                            for i, point in enumerate(points) if point == minimum)
            owners[signature].add(key)
    invalid = [sorted(keys) for keys in owners.values()
               if len(keys) > 1 and not (len(keys) == 2 and len(keys & PARENT_VIEWS) == 1
                   and any(keys <= group for group in RELATED))]
    if invalid:
        raise ValueError(f"Unrelated or sibling territories share whole source rings: {invalid[:10]}")


def main(directory, baseline, target=TARGET):
    baseline_bytes = pathlib.Path(baseline).read_bytes()
    if hashlib.sha256(baseline_bytes).hexdigest() != BASELINE_SHA256:
        raise ValueError("Baseline is not the reviewed pre-refresh geometry")
    outlines = read_outlines(baseline_bytes)
    layers = {}
    for layer in LAYERS:
        print("read", layer, flush=True)
        parts = list(read_layer(pathlib.Path(directory), layer))
        layers[layer] = (parts, STRtree([p[0] for p in parts]))
    chosen = select(outlines, layers)
    entries = [(key, ring) for key in outlines for ring in chosen[key]]
    print("simplify",len(entries),flush=True)
    rings = simplify_together([ring for _, ring in entries])
    data = encode([(key, ring) for (key, _), ring in zip(entries, rings)])
    print(len(outlines), "keys,", len(rings), "rings,", sum(map(len, rings)), "points,", len(data), "bytes")
    if len(data) > MAX_BYTES:
        sys.exit(f"{len(data)} bytes are more than the limit of {MAX_BYTES}")
    validate_owners(data, outlines)
    pathlib.Path(target).write_bytes(data)


if __name__ == "__main__":
    main(*sys.argv[1:])
