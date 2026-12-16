#!/usr/bin/env python3
"""Independent CI row hashes for the fixture sheet's non-interlaced RGBA8 PNG."""
import hashlib
import pathlib
import struct
import sys
import zlib


def paeth(a, b, c):
    p = a + b - c
    pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
    if pa <= pb and pa <= pc:
        return a
    return b if pb <= pc else c


def png_scanlines(path, expected_height):
    data = pathlib.Path(path).read_bytes()
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError("Invalid PNG signature")
    pos = 8
    width = height = 0
    compressed = bytearray()
    ended = False
    while pos < len(data):
        if pos + 12 > len(data):
            raise ValueError("Truncated PNG chunk")
        size, kind = struct.unpack_from(">I4s", data, pos)
        end = pos + 12 + size
        if end > len(data):
            raise ValueError("Truncated PNG payload")
        chunk = data[pos + 8:end - 4]
        if zlib.crc32(kind + chunk) != struct.unpack_from(">I", data, end - 4)[0]:
            raise ValueError("Invalid PNG CRC")
        if pos == 8 and kind != b"IHDR":
            raise ValueError("Missing PNG header")
        if kind == b"IHDR":
            if pos != 8 or size != 13:
                raise ValueError("Invalid PNG header")
            width, height, depth, color, compression, filtering, interlace = struct.unpack(">IIBBBBB", chunk)
            if not (0 < width <= 8192 and height == expected_height and height <= 8192
                    and (depth, color, compression, filtering, interlace) == (8, 6, 0, 0, 0)):
                raise ValueError("Expected fixture sheet RGBA8 PNG with exact row count")
        elif kind == b"IDAT":
            compressed.extend(chunk)
        elif kind == b"IEND":
            if size or end != len(data):
                raise ValueError("Invalid PNG end")
            ended = True
            break
        elif kind[0] & 32 == 0:
            raise ValueError("Unsupported critical PNG chunk")
        pos = end
    if not ended or not width or not compressed:
        raise ValueError("Incomplete PNG")
    stride = width * 4
    expected = height * (stride + 1)
    decoder = zlib.decompressobj()
    raw = decoder.decompress(compressed, expected + 1)
    if len(raw) != expected or not decoder.eof or decoder.unused_data or decoder.unconsumed_tail:
        raise ValueError("Unexpected decompressed PNG length")
    previous = bytearray(stride)
    for y in range(height):
        start = y * (stride + 1)
        mode = raw[start]
        row = bytearray(raw[start + 1:start + 1 + stride])
        if mode not in range(5):
            raise ValueError("Unsupported PNG filter")
        for x in range(stride) if mode else ():
            a = row[x - 4] if x >= 4 else 0
            b = previous[x]
            c = previous[x - 4] if x >= 4 else 0
            predictor = (a if mode == 1 else b if mode == 2 else
                         (a + b) // 2 if mode == 3 else paeth(a, b, c))
            row[x] = (row[x] + predictor) & 255
        yield bytes(row)
        previous = row


def row_hashes(png, registry):
    rows = [line.split("\t") for line in pathlib.Path(registry).read_text(encoding="utf-8").splitlines()
            if line.strip() and not line.startswith("#")]
    if not rows or rows[0][0] != "art_key":
        raise ValueError("Invalid fixture registry header")
    keys = [row[0] for row in rows[1:]]
    if any(not key for key in keys) or len(set(keys)) != len(keys):
        raise ValueError("Invalid fixture keys")
    hashes = [hashlib.sha256() for _ in keys]
    for y, row in enumerate(png_scanlines(png, 68 + max(1, len(keys)) * 148)):
        if y >= 56:
            index, offset = divmod(y - 56, 148)
            if index < len(keys) and offset < 140:
                hashes[index].update(row)
    return {key: digest.hexdigest() for key, digest in zip(keys, hashes)}


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit("Usage: fixture_sheet_rows.py <png> <registry>")
    for key, digest in row_hashes(sys.argv[1], sys.argv[2]).items():
        print(f"{key}\t{digest}")
