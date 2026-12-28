#!/usr/bin/env python3
"""Rebuild the display font of the Travel film from the published Geist package.

Usage: python3 scripts/globe/build-film-font.py <Geist-Black.ttf from npm geist@1.10.0>
Keeps Latin letters, digits and the signs of the film. Needs fontTools. Never runs in builds or CI.
"""
import pathlib
import sys

from fontTools import subset

OUT = pathlib.Path(__file__).resolve().parents[2] / "composeApp/src/commonMain/composeResources/font/geist_black.ttf"
CODES = [*range(0x20, 0x7F), *range(0xA0, 0x180), 0x2013, 0x2014, 0x2019, 0x2026, 0x2190, 0x2192, 0x2194, 0x2248, 0x00D7]

options = subset.Options(layout_features=["kern", "tnum", "ccmp", "locl", "mark"], hinting=False, name_IDs=["*"])
font = subset.load_font(sys.argv[1], options)
job = subset.Subsetter(options)
job.populate(unicodes=CODES)
job.subset(font)
subset.save_font(font, str(OUT), options)
print(OUT.name, OUT.stat().st_size)
