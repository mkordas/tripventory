#!/usr/bin/env python3
"""Rebuild the painted relief of the offline world map (files/atlas/relief).

Usage: build-relief.py <sources> <out> [grid ...]
Sources, checksums and terms: docs/architecture/OFFLINE_ATLAS.md. Needs numpy, scipy, Pillow, shapely and pyogrio.
Never runs in builds or CI.

Everything is painted here, once, for the dark theme, the only one the app has: moonlit relief, a deep sea floor and the
golden lights of the cities. Three families of Web Mercator tiles:
  m<grid>  land and sea together, grids 1, 2, 4 and 8, for views where one picture pixel covers at most about one screen pixel
  s4       sea alone, painted on under the land, because depth is smooth and stays good when enlarged
  l16      land alone, painted on under the sea; the app cuts it along the vector coast, so the coast is sharp at every zoom
"""
import io
import math
import pathlib
import sys
from concurrent.futures import ProcessPoolExecutor

import numpy as np
import pyogrio
import shapely
from PIL import Image, ImageDraw
from scipy.ndimage import distance_transform_edt, gaussian_filter, map_coordinates, uniform_filter

Image.MAX_IMAGE_PIXELS = None
TILE = 1024
PAD = 48
ETOPO = "ETOPO_2022_v1_60s_N90W180_surface.tif"
MARBLE = "world.200407.3x21600x10800.jpg"
NIGHT = "BlackMarble_2016_3km.jpg"
LAND = "ne_10m_land.zip"
LAKES = ("ne_10m_lakes.zip", "ne_10m_lakes_europe.zip", "ne_10m_lakes_north_america.zip")
ICE = "ne_10m_glaciated_areas.zip"
SRC = pathlib.Path(sys.argv[1])
TMP = SRC / "atlas-cache"


def shapes(name):
    return shapely.from_wkb(pyogrio.raw.read(f"/vsizip/{SRC / name}", columns=[])[2])


def raster(geoms, width, height, mercator):
    """Coverage 0..255 of polygons, antialiased by drawing at twice the size."""
    image = Image.new("L", (width * 2, height * 2))
    draw = ImageDraw.Draw(image)
    for polygon in shapely.get_parts(np.concatenate([np.atleast_1d(g) for g in geoms])):
        for index, ring in enumerate([polygon.exterior, *polygon.interiors]):
            c = shapely.get_coordinates(ring)
            x = (c[:, 0] + 180) / 360 * width * 2
            if mercator:
                lat = np.radians(np.clip(c[:, 1], -85.0511, 85.0511))
                y = (0.5 - np.arcsinh(np.tan(lat)) / (2 * math.pi)) * height * 2
            else:
                y = (90 - c[:, 1]) / 180 * height * 2
            draw.polygon(list(zip(x.tolist(), y.tolist())), fill=0 if index else 255)
    return np.asarray(image.reduce(2))


def prepare():
    """Slow parts shared by all tiles."""
    TMP.mkdir(exist_ok=True)
    if not (TMP / "lights.npy").exists():
        night = np.asarray(Image.open(SRC / NIGHT).convert("RGB"), dtype=np.float32) / 255
        # Black Marble paints moonlit land in navy. Only the warm part is city light.
        glow = np.clip((night[..., 0] - 0.55 * night[..., 2] - 0.05) / 0.6, 0, 1)
        np.save(TMP / "lights.npy", (glow * 255).astype(np.uint8))
    if (TMP / "tint.npy").exists():
        return
    np.save(TMP / "height.npy", np.asarray(Image.open(SRC / ETOPO), dtype=np.float32))
    land, lakes, ice = [shapes(LAND)], [shapes(n) for n in LAKES], [shapes(ICE)]
    np.save(TMP / "land.npy", raster(land, 16384, 16384, True))
    np.save(TMP / "lake.npy", raster(lakes, 16384, 16384, True))
    # What grows on the land: green, dry and snow, each 0..1, from the photograph, carried a little way out over the sea.
    w, h = 7200, 3600
    photo = np.asarray(Image.open(SRC / MARBLE).convert("RGB").resize((w, h), Image.BOX), dtype=np.float32)
    solid = (raster(land, w, h, False) > 250) & (raster(lakes, w, h, False) < 5) & (photo[..., 2] < photo[..., 0] + 25)
    near = distance_transform_edt(~solid, return_distances=False, return_indices=True)
    photo = photo[near[0], near[1]]
    photo = np.stack([gaussian_filter(photo[..., i], 1.1) for i in range(3)], -1)
    r, g, b = photo[..., 0], photo[..., 1], photo[..., 2]
    light = photo.mean(-1)
    green = np.clip((g - r) / 20 + 0.45, 0, 1) * np.clip((150 - light) / 60, 0, 1)
    wood = green * np.clip((78 - light) / 45, 0, 1)
    dry = np.clip((r - b - 32) / 75, 0, 1) * (1 - green * 0.6)
    frozen = np.maximum(gaussian_filter(raster(ice, w, h, False).astype(np.float32) / 255, 0.8), np.clip((light - 200) / 35, 0, 1) * (r - b < 25))
    np.save(TMP / "tint.npy", (np.stack([green, wood, dry, frozen], 0) * 255).astype(np.uint8))


def ramp(x, stops, colours):
    return np.stack([np.interp(x, stops, [c[i] for c in colours]) for i in range(3)], -1)


def shade(gx, gy, k):
    """Light from the north-west with two weaker lamps, so that ridges along the main light keep their form."""
    total = 0
    for weight, azimuth, altitude in ((0.60, 315, 42), (0.22, 270, 45), (0.18, 20, 45)):
        a, e = math.radians(azimuth), math.radians(altitude)
        x, y, z = math.sin(a) * math.cos(e), -math.cos(a) * math.cos(e), math.sin(e)
        total = total + weight * (-gx * k * x - gy * k * y + z) / np.sqrt(1 + (gx * k) ** 2 + (gy * k) ** 2) / z
    return total


def lit(colour, s, amount):
    """Shadows sink into cold blue, slopes towards the lamp catch a warm silver."""
    dark = (0.72 * np.tanh(np.clip(1 - s, 0, None) / 0.72))[..., None] * amount
    bright = np.tanh(np.clip(s - 1, 0, 1.5))[..., None] * amount
    return colour * (1 - dark * np.array([1.0, 0.92, 0.80])) + bright * np.array([92, 90, 84.0])


def paint(grid, kind, row):
    """One row of tiles as float RGB, with its margins already cut off."""
    size = grid * TILE
    height, tint = np.load(TMP / "height.npy", mmap_mode="r"), np.load(TMP / "tint.npy", mmap_mode="r")
    step = max(1, 16384 // size)
    y = (np.arange(row * TILE - PAD, (row + 1) * TILE + PAD) + 0.5) / size
    lat = np.degrees(np.arctan(np.sinh(math.pi * (1 - 2 * np.clip(y, 0, 1)))))
    x = (np.arange(-PAD, size + PAD) + 0.5) / size

    def sample(source, blur):
        n, m = source.shape
        top = max(0, int((90 - lat.max()) / 180 * n) - 40)
        end = min(n, int((90 - lat.min()) / 180 * n) + 40)
        part = np.asarray(source[top:end], dtype=np.float32)
        part = gaussian_filter(part, blur, mode=("nearest", "wrap")) if blur > 0.3 else part
        part = np.concatenate([part[:, -300:], part, part[:, :300]], 1)
        v = np.broadcast_to(((90 - lat) / 180 * n - 0.5 - top)[:, None], (len(y), len(x)))
        u = np.broadcast_to((x * m - 0.5 + 300)[None], (len(y), len(x)))
        return map_coordinates(part, [v, u], order=1, mode="nearest")

    metres = (40075017 / size * np.cos(np.radians(lat)))[:, None].astype(np.float32)
    h = sample(height, 21600 / size * 0.42)

    def slopes(field):
        return np.gradient(field, axis=1) / metres, np.gradient(field, axis=0) / metres

    exaggeration = {16: 7.5, 8: 10.5, 4: 16, 2: 24, 1: 34}[grid]
    parts = {}
    if kind != "l":
        deep = np.minimum(h, 0)
        sea = ramp(-deep, (0, 40, 200, 1500, 3500, 5500, 9000),
                   ((23, 54, 77), (19, 47, 69), (15, 39, 60), (12, 32, 53), (8, 23, 41), (6, 17, 32), (3, 9, 19)))
        parts["sea"] = lit(sea, 1 + (shade(*slopes(deep), exaggeration) - 1) * 0.55, 0.62)
    if kind != "s":
        high = h
        if kind == "l" or grid > 1:
            wet = np.load(TMP / "land.npy", mmap_mode="r")
            rows = np.clip(np.arange(row * TILE - PAD, (row + 1) * TILE + PAD), 0, size - 1)
            cols = np.arange(-PAD, size + PAD) % size
            here = np.asarray(wet[rows * step + step // 2])[:, cols * step + step // 2]
            high = np.where(here > 128, h, np.maximum(h, 0))
        green, wood, dry, frozen = (sample(tint[i], 7200 / size * 0.35) / 255 for i in range(4))
        base = ramp(high, (-50, 250, 800, 1800, 3000, 4500, 6500),
                    ((38, 47, 54), (41, 49, 55), (48, 53, 57), (58, 59, 62), (68, 71, 78), (84, 92, 107), (118, 131, 153)))
        meadow = ramp(high, (0, 500, 1500, 3000), ((33, 50, 53), (35, 52, 54), (44, 56, 57), (60, 66, 69)))
        forest = ramp(high, (0, 500, 1500, 3000), ((24, 43, 46), (26, 45, 47), (33, 49, 50), (50, 59, 62)))
        land = base
        for colour, weight in ((meadow, green * 0.85), (forest, wood * 0.9), (np.array([67, 61, 56.0]), dry * 0.68), (np.array([98, 114, 138.0]), frozen)):
            land = land * (1 - weight[..., None]) + colour * weight[..., None]
        # Valleys of flat country: the height compared with its own neighbourhood, measured in its own roughness.
        mean = uniform_filter(high, 25)
        rough = np.sqrt(np.maximum(uniform_filter(high * high, 25) - mean * mean, 0))
        local = np.tanh((high - mean) / (rough + 14)) * np.clip(1 - rough / 400, 0.15, 1)
        light = shade(*slopes(high), exaggeration) + 0.13 * local
        land = lit(land, light, 1.0)
        # City lights: a wide amber haze and a bright core. Added like light, so the relief stays visible below.
        city = np.load(TMP / "lights.npy", mmap_mode="r")
        core = (sample(city, 13500 / size * 0.35) / 255) ** 1.15
        haze = (sample(city, max(13500 / size * 1.4, 3.2)) / 255) ** 0.9
        land = land + haze[..., None] * np.array([92, 56, 18.0]) + core[..., None] * np.array([168, 124, 62.0])
        parts["land"] = np.clip(land, 0, 255)
    if kind == "m":
        def cover(name):
            part = np.asarray(np.load(TMP / name, mmap_mode="r")[row * TILE * step:(row + 1) * TILE * step], dtype=np.float32)
            part = part.reshape(TILE, step, size, step).mean((1, 3)) / 255
            return np.pad(part, ((PAD, PAD), (PAD, PAD)), mode="edge")[..., None]
        coast, lake = cover("land.npy"), cover("lake.npy")
        out = parts["land"] * (1 - lake) + np.array([17, 45, 68.0]) * lake
        # A soft glow of shallow water and a thin bright shore line.
        glow = gaussian_filter(coast[..., 0], 3.0)[..., None] * (1 - coast)
        sea = parts["sea"] + (np.array([52, 118, 146.0]) - parts["sea"]) * np.clip(glow * 0.85, 0, 1)
        out = sea * (1 - coast) + out * coast
        edge = (4 * coast * (1 - coast)) * (0.55 if grid > 1 else 0.35)
        out = out * (1 - edge) + np.array([104, 166, 192.0]) * edge
    else:
        out = parts["sea" if kind == "s" else "land"]
    return out[PAD:-PAD, PAD:-PAD]


def quality(kind, grid, row):
    if kind == "s":
        return 97
    if kind == "m":
        return {1: 92, 2: 90, 4: 88, 8: 84}[grid]
    return 84 if row < 13 else 72


def job(task):
    grid, kind, row, out = task
    picture = np.rint(paint(grid, kind, row)).astype(np.uint8)
    land = np.asarray(np.load(TMP / "land.npy", mmap_mode="r")[row * 16384 // grid:(row + 1) * 16384 // grid])
    total = 0
    for column in range(grid):
        part = land[:, column * 16384 // grid:(column + 1) * 16384 // grid]
        if kind == "l" and part.max() < 20 or kind == "s" and part.min() > 250:
            continue
        tile = picture[:, column * TILE:(column + 1) * TILE]
        if kind == "l":
            # Far out at sea nothing is ever shown: one flat colour costs no bytes.
            reach = gaussian_filter((part > 0).astype(np.float32), 9) > 0.002
            if not reach.all():
                tile = tile.copy()
                tile[~reach] = tile[reach].mean(0)
        image = Image.fromarray(tile)
        if kind == "l" and row >= 13:
            image = image.resize((512, 512), Image.LANCZOS)  # Antarctica, stretched four times by the projection
        data = io.BytesIO()
        image.save(data, "WEBP", quality=quality(kind, grid, row), method=6, use_sharp_yuv=True)
        if data.tell() > 500_000:
            raise SystemExit(f"{kind}{grid} {column}-{row}: {data.tell()} bytes")
        (out / f"{kind}{grid}-{column}-{row}.webp").write_bytes(data.getvalue())
        total += data.tell()
    return kind, grid, row, total


def main():
    out = pathlib.Path(sys.argv[2])
    out.mkdir(parents=True, exist_ok=True)
    wanted = sys.argv[3:] or ["m1", "m2", "m4", "m8", "s4", "l16"]
    prepare()
    tasks = [(int(w[1:]), w[0], row, out) for w in wanted for row in range(int(w[1:]))]
    sums = {}
    with ProcessPoolExecutor(3) as pool:
        for kind, grid, _, size in pool.map(job, tasks):
            sums[f"{kind}{grid}"] = sums.get(f"{kind}{grid}", 0) + size
    print(sums, sum(sums.values()))


if __name__ == "__main__":
    main()
