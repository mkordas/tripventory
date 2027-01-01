#!/usr/bin/env python3
"""Print the digit table of YearMapDigits.kt from the bundled Geist Black. Needs fontTools, numpy and Pillow. Never runs in builds or CI."""
import pathlib

import numpy as np
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.ttLib import TTFont
from PIL import Image, ImageDraw, ImageFont

FONT = pathlib.Path(__file__).resolve().parents[2] / "composeApp/src/commonMain/composeResources/font/geist_black.ttf"
font, drawn = TTFont(FONT), ImageFont.truetype(str(FONT), 1000)
glyphs, names = font.getGlyphSet(), font.getBestCmap()
for digit in "0123456789":
    glyph = glyphs[names[ord(digit)]]
    pen = SVGPathPen(glyphs, ntos=lambda v: str(round(v)))
    glyph.draw(TransformPen(pen, (1, 0, 0, -1, 0, 710)))
    image = Image.new("L", (900, 900), 0)
    ImageDraw.Draw(image).text((50, 760), digit, font=drawn, fill=255, anchor="ls")
    solid = np.asarray(image) > 127
    edge = solid & ~(np.roll(solid, 1, 0) & np.roll(solid, -1, 0) & np.roll(solid, 1, 1) & np.roll(solid, -1, 1))
    ey, ex = np.nonzero(edge)
    iy, ix = (axis * 6 for axis in np.nonzero(solid[::6, ::6]))
    r, x, y = max((((ex - x) ** 2 + (ey - y) ** 2).min() ** 0.5, x - 50, y - 50) for y, x in zip(iy, ix))
    print(f'        Digit({round(glyph.width)}f, {round(x)}f, {round(y)}f, {int(r)}f, "{pen.getCommands()}"),')
