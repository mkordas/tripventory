"""Build a TV-1234 directory from authorized local GDAL byte-interleaved RGBA.

See docs/implementation/status/TV-1235.md for the georeference sidecar,
mask convention and exact command. No provider, network or app dependency.
"""
import argparse
from datetime import datetime, timezone
from hashlib import sha256
import json
import math
from pathlib import Path
import re
import struct
import tempfile
import zlib

INPUT_LIMIT = 128 * 1024 * 1024
TILE_LIMIT = 512
SIDE = 256
HALF_WORLD = math.pi * 6378137
LAT_LIMIT = math.degrees(math.atan(math.sinh(math.pi)))


def require(condition, message):
    if not condition:
        raise ValueError(message)


def read(path, limit):
    require(path.is_file() and path.stat().st_size <= limit, "expected local file within byte cap")
    with path.open("rb") as stream:
        data = stream.read(limit + 1)
    require(len(data) <= limit, "input exceeds byte cap")
    return data


def unique(pairs):
    require(len(dict(pairs)) == len(pairs), "duplicate metadata key")
    return dict(pairs)


def number(value):
    return type(value) in (float, int) and math.isfinite(value)


def host(value):
    return (len(value) <= 253 and re.fullmatch(
        r"(?:[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?\.)+[a-zA-Z]{2,63}", value)
        and not re.search(r"(^|\.)(localhost|local|internal|lan|home\.arpa)$", value, re.I))


def validate(meta):
    fields = {"sourceId", "edition", "authoritativeUrl", "accessedAt", "layer", "credit",
              "networkDestination", "imageryKind", "editionExpiresAt"}
    optional = {"acquisitionInterval", "rateLimit"}
    require(isinstance(meta, dict) and set(meta) - optional == fields | {
        "nativeMetersPerPixel", "attributionRequired", "useGrants"}, "invalid manifest fields")
    for key in fields | (optional & meta.keys()):
        require(isinstance(meta[key], str) and meta[key].strip(), "invalid " + key)
    url = re.fullmatch(r"https://([A-Za-z0-9.-]+)(?:/[A-Za-z0-9_./~-]*)?", meta["authoritativeUrl"])
    require(url and host(url[1]) and host(meta["networkDestination"]), "invalid source URL or host")
    require(meta["imageryKind"] in ("SATELLITE", "AERIAL") and
            type(meta["attributionRequired"]) is bool, "invalid imagery or attribution")
    resolution = meta["nativeMetersPerPixel"]
    require(number(resolution) and resolution > 0, "invalid native resolution")
    for key in ("accessedAt", "editionExpiresAt"):
        require(re.fullmatch(r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z", meta[key]),
                "expected UTC timestamp")
    start, end = [datetime.strptime(meta[key], "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=timezone.utc)
                  for key in ("accessedAt", "editionExpiresAt")]
    require(start <= datetime.now(timezone.utc) < end, "edition unavailable")
    grants = meta["useGrants"]
    require(isinstance(grants, dict) and
            grants.keys() <= {"display", "sampling3d", "memory", "disk", "region", "modifiedVideo"}
            and all(v in ("ALLOWED", "DENIED", "UNKNOWN") for v in grants.values())
            and all(grants.get(k) == "ALLOWED" for k in ("region", "disk", "memory")),
            "local preparation requires explicit region, disk and memory grants")


def bounds(box, crs):
    require(isinstance(box, list) and len(box) == 4 and all(map(number, box)), "invalid bounds")
    w, s, e, n = box
    x, y = (180, 90) if crs == "EPSG:4326" else (HALF_WORLD, HALF_WORLD)
    require(-x <= w < e <= x and -y <= s < n <= y, "invalid or wrapped bounds")
    return box


def project(lat):
    return math.asinh(math.tan(math.radians(lat))) / math.pi


def tiles(aoi, low, high):
    w, s, e, n = aoi
    require(0 <= low <= high <= 22 and -LAT_LIMIT <= s < n <= LAT_LIMIT, "outside XYZ grid")
    result = []
    for z in range(low, high + 1):
        size = 1 << z
        left = max(0, math.floor(size * (1 + w / 180) / 2))
        right = min(size, math.ceil(size * (1 + e / 180) / 2))
        top = max(0, math.floor(size * (1 - project(n)) / 2))
        bottom = min(size, math.ceil(size * (1 - project(s)) / 2))
        require(len(result) + (right-left)*(bottom-top) <= TILE_LIMIT, "tile cap exceeded")
        result.extend((z, x, y) for x in range(left, right) for y in range(top, bottom))
    return result


def chunk(tag, data):
    return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data))


def png(pixels):
    stride = SIDE * 4
    rows = b"".join(b"\0" + pixels[i:i+stride] for i in range(0, len(pixels), stride))
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", SIDE, SIDE, 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(rows, 6)) + chunk(b"IEND", b""))


def sampler(sheet, source, mask, aoi):
    crs = sheet["crs"]
    require(crs in ("EPSG:4326", "EPSG:3857"), "unknown projection")
    west, south, east, north = bounds(sheet["bounds"], crs)
    width, height = sheet["width"], sheet["height"]
    require(all(type(v) is int and v > 0 for v in (width, height)), "invalid dimensions")
    count = width * height
    require(count * (5 if mask else 4) <= INPUT_LIMIT, "input byte cap exceeded")
    nodata = sheet.get("noData")
    if nodata is not None:
        require(isinstance(nodata, list) and len(nodata) == 3 and
                all(type(c) is int and 0 <= c <= 255 for c in nodata), "invalid noData RGB")
        nodata = bytes(nodata)
    data = read(source, count * 4)
    clouds = read(mask, count) if mask else None
    require(len(data) == count * 4 and (clouds is None or len(clouds) == count), "short raster")
    w, s, e, n = aoi

    def render(z, x, y):
        # Inverse-map global pixel centres. Never stretch partial edge tiles.
        scale = (1 << z) * SIDE
        columns = []
        for i in range(SIDE):
            u = 2 * (x * SIDE + i + 0.5) / scale - 1
            lon = u * 180
            sx = lon if crs == "EPSG:4326" else u * HALF_WORLD
            if w <= lon < e and west <= sx < east:
                columns.append((i, min(width-1, int((sx-west) / (east-west) * width))))
        out = bytearray(SIDE * SIDE * 4)
        visible = False
        for j in range(SIDE):
            v = 1 - 2 * (y * SIDE + j + 0.5) / scale
            lat = math.degrees(math.atan(math.sinh(math.pi * v)))
            sy = lat if crs == "EPSG:4326" else v * HALF_WORLD
            if not (s < lat <= n and south < sy <= north):
                continue
            row = min(height-1, int((north-sy) / (north-south) * height))
            for i, col in columns:
                index = row * width + col
                k = index * 4
                if (clouds and clouds[index]) or not data[k+3] or data[k:k+3] == nodata:
                    continue
                offset = 4 * (j * SIDE + i)
                out[offset:offset+4] = data[k:k+4]
                visible = True
        return png(out) if visible else None
    return render


def prepare(source, sidecar, output, aoi, zoom, mask=None):
    config = json.loads(read(sidecar, 65536).decode(), object_pairs_hook=unique)
    require(isinstance(config, dict) and config.keys() == {"sheet", "metadata"}, "invalid sidecar")
    sheet, meta = config["sheet"], config["metadata"]
    require(isinstance(sheet, dict) and sheet.keys() - {"noData"} ==
            {"width", "height", "bounds", "crs"}, "invalid sheet")
    validate(meta)
    bounds(aoi, "EPSG:4326")
    grid = tiles(aoi, *zoom)
    render = sampler(sheet, source, mask, aoi)
    require(not output.exists(), "output already exists")
    objects = []
    with tempfile.TemporaryDirectory(dir=output.parent) as tmp:
        for z, x, y in grid:
            data = render(z, x, y)
            if data is None:
                continue
            name = f"{z}/{x}/{y}.png"
            path = Path(tmp) / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(data)
            objects.append(dict(relativePath=name, byteCount=len(data), sha256=sha256(data).hexdigest()))
        require(objects, "no visible pixels at requested zooms")
        manifest = dict(meta, manifestVersion=1, crs="EPSG:3857", matrixOrder="GoogleMapsCompatible",
                        coverage=dict(zip(("west", "south", "east", "north"), aoi)),
                        objects=sorted(objects, key=lambda obj: obj["relativePath"]))
        encoded = json.dumps(manifest, sort_keys=True, ensure_ascii=False, allow_nan=False, separators=(",", ":")).encode()
        require(len(encoded) <= 512 * 1024, "manifest byte cap exceeded")
        (Path(tmp) / "manifest.json").write_bytes(encoded)
        Path(tmp).rename(output)
    return sha256(encoded).hexdigest()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("sidecar", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--aoi", type=float, nargs=4, required=True, metavar=("WEST", "SOUTH", "EAST", "NORTH"))
    parser.add_argument("--zoom", type=int, nargs=2, required=True, metavar=("MIN", "MAX"))
    parser.add_argument("--mask", type=Path, help="aligned byte cloud mask, nonzero excludes")
    try:
        print(prepare(**vars(parser.parse_args())))
    except (ValueError, OSError, OverflowError, RecursionError) as error:
        parser.error(str(error))
