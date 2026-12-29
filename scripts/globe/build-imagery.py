#!/usr/bin/env python3
"""Rebuild the globe's bundled imagery from the two NASA originals.

Usage: python3 scripts/globe/build-imagery.py <dir with originals>
Originals, checksums and terms: docs/architecture/GLOBE_RENDERING_ENGINE.md. Needs Pillow and numpy. Never runs in builds or CI.
"""
import hashlib
import pathlib
import sys

import numpy as np
from PIL import Image

Image.MAX_IMAGE_PIXELS = None
SOURCES = {
    "world.topo.bathy.200407.3x5400x2700.jpg": "4f4240673a3a1b173d61b92ca4b07bac5fd17059ea5f725ba6da5a9c5386b7ba",
    "BlackMarble_2016_3km.jpg": "230aac448ae68c358be433dd518888cccb3a85ccf66f7b44326441c324ad6725",
}
OUT = pathlib.Path(__file__).resolve().parents[2] / "composeApp/src/commonMain/composeResources/files/globe"
SIZE = (4096, 2048)
TILE = 1125


def original(folder: pathlib.Path, name: str) -> Image.Image:
    data = (folder / name).read_bytes()
    if hashlib.sha256(data).hexdigest() != SOURCES[name]:
        raise SystemExit(f"{name}: checksum differs from the reviewed original")
    return Image.open(folder / name).convert("RGB")


def city_light(rgb: np.ndarray) -> np.ndarray:
    """Black Marble paints moonlit land in navy. Only the warm part is city light; the app draws the rest itself."""
    rgb = rgb.astype(np.float32) / 255
    light = np.clip(rgb[..., 0] - 0.55 * rgb[..., 2] - 0.02, 0, None) / 0.62
    return (np.clip(light, 0, 1) ** 0.72 * 255).astype(np.uint8)


def main() -> None:
    folder = pathlib.Path(sys.argv[1])
    day, night = (original(folder, name) for name in SOURCES)
    OUT.mkdir(parents=True, exist_ok=True)
    day.resize(SIZE, Image.LANCZOS).save(OUT / "blue-marble.webp", quality=72, method=6)
    lights = city_light(np.asarray(night.resize(SIZE, Image.BOX)))
    Image.fromarray(lights).convert("RGB").save(OUT / "city-lights.webp", quality=66, method=6)
    # The same lights at full size for close film pictures, in squares of 30 degrees: only those in the picture are read.
    fine = city_light(np.asarray(night))
    tiles = OUT / "lights"
    tiles.mkdir(exist_ok=True)
    for row in range(6):
        for column in range(12):
            square = fine[row * TILE:(row + 1) * TILE, column * TILE:(column + 1) * TILE]
            Image.fromarray(square).convert("RGB").save(tiles / f"{row}-{column}.webp", quality=60, method=6)
    for file in sorted(OUT.glob("*.webp")):
        print(file.name, file.stat().st_size, hashlib.sha256(file.read_bytes()).hexdigest())
    print("lights/", sum(file.stat().st_size for file in tiles.iterdir()))


if __name__ == "__main__":
    main()
