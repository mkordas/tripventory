#!/usr/bin/env python3
"""Builds files/globe/coasts.bin: coasts and land borders for pictures from just above the ground.

Source: Natural Earth 1:10m (public domain), https://naturalearth.s3.amazonaws.com/
10m_physical/ne_10m_land.zip and 10m_cultural/ne_10m_admin_0_boundary_lines_land.zip

Format, little endian: "TVC2", then three lists: small islands, larger land cut into squares of TILE degrees, borders. A list is a
uint16 count and a uint16 number of units in one degree; an entry is the number of points and then longitude and latitude of each
point as the difference to the previous one, all as varints (differences zigzag). The first point differs from 0, 0. Corners of a square lie exactly on its sides.

Usage: build-coasts.py ne_10m_land.zip ne_10m_admin_0_boundary_lines_land.zip coasts.bin
"""
import math
import struct
import sys
import zipfile

ISLAND_SPAN = 1.5
MIN_SPAN = 0.008
SOUTH, NORTH = -60, 76
TILE = 4
# In degrees of latitude, so the same distance on the ground everywhere; three times as much beyond FAR degrees north or south.
ISLAND_TOLERANCE = 0.003
LAND_TOLERANCE = 0.007
BORDER_TOLERANCE = 0.007
FAR = 60
ISLAND_UNITS = 2000
LAND_UNITS = 1000
# One bundled file, see docs/architecture/STATIC_DATA_STORAGE.md.
MAX_BYTES = 512 * 1024


def shapes(source):
    """Rings (closing point removed) or lines of a shapefile."""
    with zipfile.ZipFile(source) as archive:
        shp = archive.read(next(n for n in archive.namelist() if n.endswith(".shp")))
    at = 100
    while at < len(shp):
        length = struct.unpack(">i", shp[at + 4:at + 8])[0] * 2
        record = shp[at + 8:at + 8 + length]
        at += 8 + length
        kind = struct.unpack("<i", record[:4])[0]
        if kind not in (3, 5):
            continue
        parts, points = struct.unpack("<2i", record[36:44])
        starts = struct.unpack(f"<{parts}i", record[44:44 + 4 * parts]) + (points,)
        flat = struct.unpack(f"<{2 * points}d", record[44 + 4 * parts:44 + 4 * parts + 16 * points])
        for a, b in zip(starts, starts[1:]):
            yield [(flat[2 * i], flat[2 * i + 1]) for i in range(a, b - (kind == 5))]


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
            d = ((px - t * dx) ** 2 + (py - t * dy) ** 2) ** 0.5 / (3 if abs(line[i][1]) > FAR else 1)
            if d > worst:
                worst, index = d, i
        if worst > tolerance:
            keep.add(index)
            stack += [(a, index), (index, b)]
    return [line[i] for i in sorted(keep)]


def cut(ring, axis, limit, sign):
    """The part of [ring] on one side of a parallel or meridian (Sutherland-Hodgman)."""
    out = []
    for a, b in zip(ring[-1:] + ring[:-1], ring):
        inside_a, inside_b = (a[axis] - limit) * sign >= 0, (b[axis] - limit) * sign >= 0
        if inside_a != inside_b:
            t = (limit - a[axis]) / (b[axis] - a[axis])
            other = a[1 - axis] + (b[1 - axis] - a[1 - axis]) * t
            out.append((limit, other) if axis == 0 else (other, limit))
        if inside_b:
            out.append(b)
    return out


def squares(ring):
    xs, ys = zip(*ring)
    for column in range(math.floor(min(xs) / TILE), math.ceil(max(xs) / TILE)):
        strip = cut(cut(ring, 0, column * TILE, 1), 0, (column + 1) * TILE, -1)
        if len(strip) < 3:
            continue
        low, high = min(p[1] for p in strip), max(p[1] for p in strip)
        for row in range(max(SOUTH // TILE, math.floor(low / TILE)), min(NORTH // TILE, math.ceil(high / TILE))):
            tile = cut(cut(strip, 1, row * TILE, 1), 1, (row + 1) * TILE, -1)
            if len(tile) >= 3:
                yield tile


def joined(pieces):
    """Pieces that meet in a point which no third one touches become one line."""
    at = {}
    for i, piece in enumerate(pieces):
        for end in (piece[0], piece[-1]):
            at.setdefault(end, []).append(i)
    used = set()
    for i, piece in enumerate(pieces):
        if i in used:
            continue
        used.add(i)
        line = piece
        for _ in range(2):
            while len(at[line[-1]]) == 2:
                other = next((k for k in at[line[-1]] if k not in used), None)
                if other is None:
                    break
                used.add(other)
                more = pieces[other]
                line = line + (more if more[0] == line[-1] else more[::-1])[1:]
            line = line[::-1]
        yield line


def varint(value):
    out = bytearray()
    while value > 127:
        out.append(value & 127 | 128)
        value >>= 7
    out.append(value)
    return out


def zigzag(value):
    return varint(value * 2 if value >= 0 else -value * 2 - 1)


def encoded(line, closed, units):
    points = []
    for x, y in line:
        p = (round(x * units), round(y * units))
        if not points or points[-1] != p:
            points.append(p)
    if closed and len(points) > 1 and points[0] == points[-1]:
        points.pop()
    if len(points) < (3 if closed else 2):
        return None
    data = varint(len(points))
    for (ax, ay), (bx, by) in zip([(0, 0)] + points, points):
        data += zigzag(bx - ax) + zigzag(by - ay)
    return bytes(data)


def main(land, borders, target):
    islands, squared = [], []
    for ring in shapes(land):
        xs, ys = zip(*ring)
        span = max(max(xs) - min(xs), max(ys) - min(ys))
        if span < MIN_SPAN or max(ys) < SOUTH or min(ys) > NORTH:
            continue
        if span <= ISLAND_SPAN:
            islands.append(encoded(simplified(ring, ISLAND_TOLERANCE), True, ISLAND_UNITS))
        else:
            # Simplified before the cut, so both sides of a cut agree.
            squared += [encoded(tile, True, LAND_UNITS) for tile in squares(simplified(ring, LAND_TOLERANCE))]
    lines = [encoded(simplified(line, BORDER_TOLERANCE), False, LAND_UNITS) for line in joined(list(shapes(borders)))]
    out = bytearray(b"TVC2")
    for units, entries in ((ISLAND_UNITS, islands), (LAND_UNITS, squared), (LAND_UNITS, lines)):
        entries = [entry for entry in entries if entry]
        out += struct.pack("<2H", len(entries), units) + b"".join(entries)
        print(len(entries), sum(map(len, entries)))
    if len(out) > MAX_BYTES:
        sys.exit(f"{len(out)} bytes are more than the limit of {MAX_BYTES}")
    with open(target, "wb") as file:
        file.write(out)
    print(len(out), "bytes")


if __name__ == "__main__":
    main(*sys.argv[1:])
