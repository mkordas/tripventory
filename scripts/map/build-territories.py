#!/usr/bin/env python3
"""Rebuilds files/map/world_territories.bin (TVM2) with borders that neighbours share.

Source: Natural Earth 1:10m (public domain), https://naturalearth.s3.amazonaws.com/10m_cultural/
ne_10m_admin_0_{countries,countries_iso,countries_pol,map_subunits,map_units,disputed_areas}.zip
Needs shapely and pyshp. Never runs in a build or CI.

The territory keys and what each covers come from the current file: a key gets the source polygons lying on its outline.
Every border is cut at the points where outlines meet and each piece is simplified once, so both neighbours keep the
same points and no slivers or holes open between them.

Usage: build-territories.py <directory with the zips> [world_territories.bin]
"""
import collections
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
# Keys too small for overlap to tell them from their neighbour.
NAMES = {"SXM": "Sint Maarten", "MAF": "St-Martin", "MAC": "Macao", "VGB": "British Virgin Is."}
# Land that Natural Earth gives to no country would show as a hole. Both claimants draw it, which takes neither side.
SHARED = {"Southern Patagonian Ice Field": ("ARG", "CHL"), "Siachen Glacier": ("IND", "PAK"),
          "Bir Tawil": ("EGY", "SDN")}
# Degrees of latitude, about 2 km; smaller outlines get 1/30 of their span.
TOLERANCE = 0.018
# Islands the current file lacks are added from this span in degrees.
MIN_ISLAND = 0.2
# Below docs/architecture/STATIC_DATA_STORAGE.md's 512 KiB.
MAX_BYTES = 512 * 1024


def read_outlines(path):
    data = path.read_bytes()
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
    return outlines


def read_layer(directory, layer):
    """(polygon, record id, name) of every part of every feature."""
    with zipfile.ZipFile(directory / f"ne_10m_admin_0_{layer}.zip") as archive:
        def part(end):
            return io.BytesIO(archive.read(next(n for n in archive.namelist() if n.endswith(end))))
        reader = shapefile.Reader(shp=part(".shp"), dbf=part(".dbf"), shx=part(".shx"), encoding="utf-8")
        for record, item in enumerate(reader.iterShapeRecords()):
            geometry = shape(item.shape.__geo_interface__)
            for polygon in getattr(geometry, "geoms", [geometry]):
                yield make_valid(polygon), list(polygon.exterior.coords)[:-1], record, item.record.as_dict()["NAME"]


def span(ring):
    xs, ys = zip(*ring)
    return max(max(xs) - min(xs), max(ys) - min(ys))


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
                     and parts[i][3] not in SHARED
                     and (key not in NAMES or parts[i][3] == NAMES[key])]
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
            claimed[layer].add(layers[layer][0][i][1][0])
    result = {key: [layers[layer][0][i][1] for i in found] for key, (layer, found) in chosen.items()}
    # A feature of one layer may hold land that another key draws from a different layer.
    covered = unary_union([layers[layer][0][i][0] for layer, found in chosen.values() for i in found])
    for (layer, record), keys in sorted(owners.items()):
        for polygon, ring, other, _ in layers[layer][0]:
            if other != record or ring[0] in claimed[layer] or span(ring) < MIN_ISLAND:
                continue
            if polygon.intersection(covered).area > 0.5 * polygon.area:
                continue
            key = min(sorted(keys), key=lambda k: min(
                polygon.distance(layers[layer][0][i][0]) for i in chosen[k][1]))
            result[key].append(ring)
            claimed[layer].add(ring[0])
    for _, ring, _, name in layers["countries"][0]:
        for key in SHARED.get(name, ()):
            result[key].append(ring)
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


def main(directory, target=TARGET):
    outlines = read_outlines(TARGET)
    layers = {}
    for layer in LAYERS:
        parts = list(read_layer(pathlib.Path(directory), layer))
        layers[layer] = (parts, STRtree([p[0] for p in parts]))
    chosen = select(outlines, layers)
    entries = [(key, ring) for key in outlines for ring in chosen[key]]
    rings = simplify_together([ring for _, ring in entries])
    data = encode([(key, ring) for (key, _), ring in zip(entries, rings)])
    print(len(outlines), "keys,", len(rings), "rings,", sum(map(len, rings)), "points,", len(data), "bytes")
    if len(data) > MAX_BYTES:
        sys.exit(f"{len(data)} bytes are more than the limit of {MAX_BYTES}")
    pathlib.Path(target).write_bytes(data)


if __name__ == "__main__":
    main(*sys.argv[1:])
