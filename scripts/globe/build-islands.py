#!/usr/bin/env python3
"""Builds files/globe/islands.bin, the coasts of small islands for close pictures of the globe.

Source: Natural Earth 1:10m land (public domain),
https://naturalearth.s3.amazonaws.com/10m_physical/ne_10m_land.zip

Format, little endian: "TVI1", uint16 rings; per ring uint16 points, int32 longitude and latitude of the first point in 1e-4
degrees, then the difference to the previous point for each further one as two zigzag varints.

Usage: build-islands.py ne_10m_land.zip islands.bin
"""
import struct
import sys
import zipfile

MAX_SPAN = 1.5  # degrees; larger land comes from the territory outlines
MAX_LATITUDE = 66.0
MIN_SPAN = 0.006
TOLERANCE = 0.0012


def rings(shp):
    at = 100
    while at < len(shp):
        length = struct.unpack(">i", shp[at + 4:at + 8])[0] * 2
        record = shp[at + 8:at + 8 + length]
        at += 8 + length
        if struct.unpack("<i", record[:4])[0] != 5:
            continue
        parts, points = struct.unpack("<2i", record[36:44])
        starts = struct.unpack(f"<{parts}i", record[44:44 + 4 * parts]) + (points,)
        flat = struct.unpack(f"<{2 * points}d", record[44 + 4 * parts:44 + 4 * parts + 16 * points])
        for a, b in zip(starts, starts[1:]):
            yield [(flat[2 * i], flat[2 * i + 1]) for i in range(a, b - 1)]


def simplified(line):
    keep = {0, len(line) - 1}
    stack = [(0, len(line) - 1)]
    while stack:
        a, b = stack.pop()
        (ax, ay), (bx, by) = line[a], line[b]
        dx, dy = bx - ax, by - ay
        size = dx * dx + dy * dy
        worst, index = 0.0, -1
        for i in range(a + 1, b):
            px, py = line[i][0] - ax, line[i][1] - ay
            t = 0 if size == 0 else max(0, min(1, (px * dx + py * dy) / size))
            d = ((px - t * dx) ** 2 + (py - t * dy) ** 2) ** 0.5
            if d > worst:
                worst, index = d, i
        if worst > TOLERANCE:
            keep.add(index)
            stack += [(a, index), (index, b)]
    return [line[i] for i in sorted(keep)]


def varint(value):
    value = value * 2 if value >= 0 else -value * 2 - 1
    out = bytearray()
    while value > 127:
        out.append(value & 127 | 128)
        value >>= 7
    out.append(value)
    return out


def main(source, target):
    with zipfile.ZipFile(source) as archive:
        shp = archive.read("ne_10m_land.shp")
    out = []
    for ring in rings(shp):
        xs, ys = zip(*ring)
        span = max(max(xs) - min(xs), max(ys) - min(ys))
        if not MIN_SPAN <= span <= MAX_SPAN or max(map(abs, ys)) > MAX_LATITUDE:
            continue
        points = []
        for x, y in simplified(ring):
            p = (round(x * 1e4), round(y * 1e4))
            if not points or points[-1] != p:
                points.append(p)
        if len(points) < 4:
            continue
        data = bytearray(struct.pack("<H2i", len(points), *points[0]))
        for (ax, ay), (bx, by) in zip(points, points[1:]):
            data += varint(bx - ax) + varint(by - ay)
        out.append(bytes(data))
    with open(target, "wb") as file:
        file.write(b"TVI1" + struct.pack("<H", len(out)) + b"".join(out))
    print(f"{len(out)} islands, {sum(map(len, out)) + 6} bytes")


if __name__ == "__main__":
    main(*sys.argv[1:])
