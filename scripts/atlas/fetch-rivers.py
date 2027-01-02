"""Reads courses and discharge out of RiverATLAS v1.0 (CC BY 4.0) without storing its 2.4 GB.

Usage: python3 -I scripts/atlas/fetch-rivers.py <folder>
Writes <folder>/rivers-<region>.npz with the reaches that drain at least 100 km2. Runs by hand only, never in a build or CI.
"""
import io
import pathlib
import struct
import sys
import time
import urllib.request
import zipfile
import zlib
from concurrent.futures import ProcessPoolExecutor

import numpy as np

SOURCE = "https://ndownloader.figshare.com/files/20087486"
REGIONS = ("af", "ar", "as", "au", "eu", "gr", "na", "sa_north", "sa_south", "si")
COLUMNS = {"HYRIV_ID": "i8", "NEXT_DOWN": "i8", "DIST_UP_KM": "f8", "UPLAND_SKM": "f8", "dis_m3_pyr": "f8"}
LEAST_KM2 = 100


def get(start, end):
    request = urllib.request.Request(SOURCE, headers={"User-Agent": "tripmap-build/1.0", "Range": f"bytes={start}-{end}"})
    return urllib.request.urlopen(request, timeout=60)


class Remote(io.RawIOBase):
    """Just enough of a file for the directory of the archive."""

    def __init__(self):
        self.at, self.size = 0, int(get(0, 0).headers["Content-Range"].split("/")[1])

    def seekable(self):
        return True

    def readable(self):
        return True

    def tell(self):
        return self.at

    def seek(self, offset, whence=0):
        self.at = offset + (0, self.at, self.size)[whence]
        return self.at

    def readinto(self, buffer):
        if self.at >= self.size or not len(buffer):
            return 0
        data = get(self.at, min(self.size, self.at + len(buffer)) - 1).read()
        buffer[:len(data)] = data
        self.at += len(data)
        return len(data)


def member(offset, packed):
    """Unpacked bytes of one file of the archive, piece by piece. A broken transfer continues where it stopped."""
    head = get(offset, offset + 29).read()
    at = offset + 30 + sum(struct.unpack("<HH", head[26:30]))
    end, unpack, tries = at + packed, zlib.decompressobj(-15), 0
    while at < end:
        try:
            with get(at, end - 1) as answer:
                while block := answer.read(1 << 20):
                    at += len(block)
                    yield unpack.decompress(block)
        except OSError:
            tries += 1
            if tries > 8:
                raise
            time.sleep(2 * tries)
    yield unpack.flush()


def region(task):
    name, table, shapes, out = task
    parts, rest, layout = [], b"", None
    for block in member(*table):
        rest += block
        if layout is None:
            head, width = struct.unpack("<HH", rest[8:12])
            if len(rest) < head:
                continue
            fields, at = {}, 1
            for i in range(32, head - 1, 32):
                fields[rest[i:i + 11].split(b"\0")[0].decode()] = (at, rest[i + 16])
                at += rest[i + 16]
            assert at == width, (at, width)
            layout = np.dtype({"names": list(COLUMNS), "formats": [f"S{fields[c][1]}" for c in COLUMNS], "offsets": [fields[c][0] for c in COLUMNS], "itemsize": width})
            rest = rest[head:]
        whole = len(rest) // layout.itemsize
        rows = np.frombuffer(rest, layout, whole)
        parts.append(np.stack([rows[c].astype("f8") for c in COLUMNS], axis=1))
        rest = rest[whole * layout.itemsize:]
    rows = np.concatenate(parts)
    data = b"".join(member(*shapes))
    points, starts, kept, at, index = [], [0], [], 100, 0
    while at < len(data):
        size = struct.unpack(">i", data[at + 4:at + 8])[0] * 2
        if rows[index, 3] >= LEAST_KM2:
            pieces, count = struct.unpack("<ii", data[at + 44:at + 52])
            line = np.frombuffer(data, "<f8", count * 2, at + 52 + 4 * pieces).reshape(-1, 2)
            points.append(line.astype("f4"))
            starts.append(starts[-1] + len(line))
            kept.append(index)
        at, index = at + 8 + size, index + 1
    assert index <= len(rows), (index, len(rows))
    np.savez(f"{out}/rivers-{name}.npz", rows=rows[kept], starts=np.array(starts), points=np.concatenate(points))
    return name, index, len(kept)


def main():
    out = pathlib.Path(sys.argv[1])
    out.mkdir(parents=True, exist_ok=True)
    files = {i.filename.split("RiverATLAS_v10_")[-1]: (i.header_offset, i.compress_size) for i in zipfile.ZipFile(io.BufferedReader(Remote(), 1 << 16)).infolist()}
    tasks = [(r, files[f"{r}.dbf"], files[f"{r}.shp"], str(out)) for r in REGIONS if not (out / f"rivers-{r}.npz").exists()]
    with ProcessPoolExecutor(4) as pool:
        for done in pool.map(region, tasks):
            print(*done, flush=True)


if __name__ == "__main__":
    main()
