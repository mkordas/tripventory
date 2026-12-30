#!/usr/bin/env python3
"""Renders the aircraft and vessels of the Travel film from above. Run by hand, never by Gradle or CI.

    python3 -m venv .venv && .venv/bin/pip install bpy==5.3.1 numpy pillow
    .venv/bin/python scripts/craft/render-craft.py OUT_DIR [key ...]

Every shape is original and built below from a few overall dimensions in metres. No logo, airline or shipping line.
The nose or bow points up. One unit is the longest side of the craft; a picture covers UNITS units.
"""
import math
import os
import sys

import bpy
import numpy as np
from PIL import Image, ImageFilter

SIZE = 384
OVERSAMPLE = 3
SAMPLES = 64
NIGHT = (5, 9, 20)

# Linear RGB, metallic, roughness, clear coat.
PAINT = {
    "white": ((0.82, 0.84, 0.88), 0.0, 0.32, 0.6),
    "wing": ((0.50, 0.55, 0.64), 0.35, 0.38, 0.2),
    "edge": ((0.80, 0.83, 0.88), 0.9, 0.22, 0.0),
    "line": ((0.16, 0.19, 0.26), 0.0, 0.6, 0.0),
    "accent": ((0.105, 0.150, 0.80), 0.1, 0.30, 0.8),
    "accent2": ((0.27, 0.36, 0.95), 0.1, 0.30, 0.8),
    "glass": ((0.006, 0.010, 0.022), 0.0, 0.08, 1.0),
    "dark": ((0.030, 0.036, 0.055), 0.2, 0.45, 0.0),
    "deck": ((0.115, 0.185, 0.27), 0.0, 0.65, 0.0),
    "teak": ((0.42, 0.24, 0.12), 0.0, 0.6, 0.0),
    "orange": ((0.90, 0.17, 0.02), 0.0, 0.4, 0.3),
    "red": ((0.75, 0.03, 0.02), 0.0, 0.4, 0.3),
    "green": ((0.02, 0.45, 0.12), 0.0, 0.4, 0.3),
}

# length, span, body width; wing: root/kink/tip chord, y of the leading edge at the root (0 nose .. 1 tail), sweep; engines: (x, length, width).
# All metres except the shares. Rounded overall dimensions, a likeness and not a technical drawing.
AIRCRAFT = {
    "a320": dict(l=37.6, s=35.8, b=3.95, root=7.2, kink=3.9, tip=1.6, at=0.30, sweep=27, eng=[(5.75, 4.4, 2.35)], tail=12.4, let="up"),
    "a321": dict(l=44.5, s=35.8, b=3.95, root=7.2, kink=3.9, tip=1.6, at=0.33, sweep=27, eng=[(5.75, 4.4, 2.45)], tail=12.4, let="up"),
    "b737": dict(l=39.5, s=35.8, b=3.76, root=7.6, kink=3.9, tip=1.5, at=0.31, sweep=27, eng=[(4.85, 4.3, 2.2)], tail=14.3, let="split"),
    "a220": dict(l=38.7, s=35.1, b=3.5, root=6.4, kink=3.6, tip=1.4, at=0.33, sweep=27, eng=[(5.4, 4.0, 2.3)], tail=12.2, let="up"),
    "e190": dict(l=36.2, s=28.7, b=3.0, root=6.0, kink=3.2, tip=1.3, at=0.34, sweep=26, eng=[(4.5, 3.6, 1.9)], tail=12.1, let="up"),
    "crj9": dict(l=36.2, s=24.9, b=2.7, root=5.6, kink=3.0, tip=1.2, at=0.42, sweep=28, eng=[], rear=(2.25, 4.0, 1.55), tail=8.5, ttail=True, let="up"),
    "b757": dict(l=47.3, s=38.0, b=3.76, root=8.4, kink=4.8, tip=1.8, at=0.33, sweep=27, eng=[(6.5, 5.2, 2.7)], tail=15.2, let="up"),
    "b767": dict(l=54.9, s=47.6, b=5.03, root=10.5, kink=6.0, tip=2.3, at=0.31, sweep=33, eng=[(7.9, 5.6, 3.0)], tail=18.6, let=None),
    "a330": dict(l=63.7, s=60.3, b=5.64, root=11.6, kink=7.0, tip=2.5, at=0.31, sweep=31, eng=[(9.4, 6.6, 3.4)], tail=19.4, let="up"),
    "a340": dict(l=63.7, s=60.3, b=5.64, root=11.6, kink=7.0, tip=2.5, at=0.31, sweep=31, eng=[(9.4, 5.0, 2.4), (19.2, 5.0, 2.4)], tail=19.4, let="up"),
    "a350": dict(l=66.8, s=64.8, b=5.96, root=12.4, kink=7.2, tip=2.2, at=0.31, sweep=33, eng=[(10.5, 6.8, 3.9)], tail=19.0, let="raked"),
    "b777": dict(l=73.9, s=64.8, b=6.2, root=13.4, kink=7.6, tip=2.2, at=0.33, sweep=33, eng=[(9.9, 7.4, 4.1)], tail=21.5, let="raked"),
    "b787": dict(l=62.8, s=60.1, b=5.77, root=11.6, kink=6.6, tip=1.9, at=0.31, sweep=34, eng=[(9.8, 6.4, 3.8)], tail=19.6, let="raked"),
    "b747": dict(l=70.7, s=64.4, b=6.5, root=14.6, kink=8.2, tip=3.2, at=0.27, sweep=39, eng=[(11.7, 5.8, 2.9), (21.0, 5.8, 2.9)], tail=22.2, let="up", hump=(0.05, 0.34)),
    "a380": dict(l=72.7, s=79.8, b=7.6, root=17.6, kink=10.2, tip=3.6, at=0.27, sweep=36, eng=[(14.8, 6.8, 3.7), (25.6, 6.8, 3.7)], tail=30.0, let="fence"),
    "atr72": dict(l=27.2, s=27.0, b=2.87, root=2.9, kink=2.7, tip=1.5, at=0.40, sweep=3, eng=[(4.05, 5.6, 1.15)], tail=7.3, ttail=True, let=None, prop=3.9, high=True),
    "dh8d": dict(l=32.8, s=28.4, b=2.7, root=3.1, kink=2.8, tip=1.5, at=0.40, sweep=3, eng=[(4.4, 7.4, 1.25)], tail=9.3, ttail=True, let=None, prop=4.1, high=True),
    "dhc6": dict(l=15.8, s=19.8, b=1.75, root=1.98, kink=1.98, tip=1.98, at=0.30, sweep=0, eng=[(2.85, 3.2, 0.85)], tail=6.3, let=None, prop=2.6, high=True),
    "c208": dict(l=12.7, s=15.9, b=1.65, root=1.98, kink=1.85, tip=1.2, at=0.27, sweep=1, eng=[], tail=6.2, let=None, prop=2.7, high=True, nose=True),
    "c172": dict(l=8.3, s=11.0, b=1.15, root=1.63, kink=1.6, tip=1.1, at=0.24, sweep=0, eng=[], tail=3.4, let=None, prop=1.9, high=True, nose=True),
}
VESSELS = ("boat", "catamaran", "ship")
UNITS = {"helicopter": 1.58, "boat": 1.24, "catamaran": 1.30, "ship": 1.34}


def material(name):
    found = bpy.data.materials.get(name)
    if found:
        return found
    color, metal, rough, coat = PAINT[name]
    made = bpy.data.materials.new(name)
    made.use_nodes = True
    node = made.node_tree.nodes["Principled BSDF"]
    node.inputs["Base Color"].default_value = (*color, 1)
    node.inputs["Metallic"].default_value = metal
    node.inputs["Roughness"].default_value = rough
    node.inputs["Coat Weight"].default_value = coat
    node.inputs["Coat Roughness"].default_value = 0.12
    return made


def grid(name, rows, paint, close=False, caps=False):
    """A smooth surface through rows of points. paint(row, column) names the paint of each face."""
    n, m = len(rows), len(rows[0])
    verts = [p for row in rows for p in row]
    faces, paints = [], []
    for i in range(n - 1):
        for j in range(m if close else m - 1):
            k = (j + 1) % m
            faces.append((i * m + j, i * m + k, (i + 1) * m + k, (i + 1) * m + j))
            paints.append(paint(i, j) if callable(paint) else paint)
    if caps:
        for i in (0, n - 1):
            faces.append(tuple(i * m + j for j in range(m)))
            paints.append(paints[0] if i == 0 else paints[-1])
    mesh = bpy.data.meshes.new(name)
    mesh.from_pydata(verts, [], faces)
    names = sorted(set(paints))
    for p in names:
        mesh.materials.append(material(p))
    for face, p in zip(mesh.polygons, paints):
        face.material_index = names.index(p)
        face.use_smooth = len(face.vertices) == 4
    mesh.validate()
    made = bpy.data.objects.new(name, mesh)
    bpy.context.collection.objects.link(made)
    # Consistent outward normals.
    bpy.context.view_layer.objects.active = made
    made.select_set(True)
    bpy.ops.object.mode_set(mode="EDIT")
    bpy.ops.mesh.select_all(action="SELECT")
    bpy.ops.mesh.normals_make_consistent(inside=False)
    bpy.ops.object.mode_set(mode="OBJECT")
    made.select_set(False)
    return made


def tube(name, stations, paint, x=0.0, around=160):
    """A closed body along y. stations: (y, half width, half height, z)."""
    rows = [[(x + w * math.sin(2 * math.pi * j / around), y, z + h * math.cos(2 * math.pi * j / around)) for j in range(around)] for y, w, h, z in stations]
    return grid(name, rows, paint, close=True, caps=True)


def plate(name, outline, bottom, top, paint, bevel=0.0):
    """An upright block with the given outline (x, y)."""
    mesh = bpy.data.meshes.new(name)
    n = len(outline)
    verts = [(x, y, bottom) for x, y in outline] + [(x, y, top) for x, y in outline]
    faces = [tuple(range(n, 2 * n)), tuple(reversed(range(n)))] + [(i, (i + 1) % n, n + (i + 1) % n, n + i) for i in range(n)]
    mesh.from_pydata(verts, [], faces)
    side = paint if isinstance(paint, str) else paint[1]
    cover = paint if isinstance(paint, str) else paint[0]
    mesh.materials.append(material(cover))
    mesh.materials.append(material(side))
    for i, face in enumerate(mesh.polygons):
        face.material_index = 0 if i == 0 else 1
    made = bpy.data.objects.new(name, mesh)
    bpy.context.collection.objects.link(made)
    if bevel:
        mod = made.modifiers.new("bevel", "BEVEL")
        mod.width, mod.segments, mod.limit_method = bevel, 3, "ANGLE"
    return made


def box(name, x, y, w, l, bottom, top, paint, bevel=0.0):
    return plate(name, [(x - w / 2, y - l / 2), (x + w / 2, y - l / 2), (x + w / 2, y + l / 2), (x - w / 2, y + l / 2)], bottom, top, paint, bevel)


def surface(name, sections, thickness, side, paint, chordwise=72, spanwise=140):
    """A wing or tail plane. sections: (x, y of the leading edge, chord, z), from root to tip."""
    xs = np.array([s[0] for s in sections])
    at = np.unique(np.concatenate([np.linspace(xs[0], xs[-1], spanwise), xs]))
    rows = []
    for x in at:
        lead, chord, z = (float(np.interp(x, xs, [s[k] for s in sections])) for k in (1, 2, 3))
        row = []
        for j in range(2 * chordwise):
            t = j / chordwise if j < chordwise else 2 - j / chordwise
            c = t * t * (3 - 2 * t)
            half = 5 * thickness * chord * (0.2969 * math.sqrt(c) - 0.126 * c - 0.3516 * c * c + 0.2843 * c ** 3 - 0.1036 * c ** 4)
            row.append((side * x, lead - c * chord, z + (half if j < chordwise else -half * 0.7)))
        rows.append(row)
    span = (at - at[0]) / (at[-1] - at[0])

    def tint(i, j):
        t = (j + 0.5) / chordwise if j < chordwise else 2 - (j + 0.5) / chordwise
        return paint(float(span[i]), t * t * (3 - 2 * t))
    return grid(name, rows, tint, close=True, caps=True)


def wing_paint(span, c):
    if c < 0.055:
        return "edge"
    if span > 0.965:
        return "accent2"
    if 0.735 < c < 0.755 and 0.06 < span < 0.95:
        return "line"
    if c > 0.755 and min(abs(span - s) for s in (0.36, 0.70)) < 0.0045:
        return "line"
    if 0.17 < c < 0.182 and span > 0.05:
        return "line"
    return "wing"


def tail_paint(span, c):
    return "edge" if c < 0.06 else "line" if 0.68 < c < 0.70 else "white"


def aircraft(p):
    l, half, r = p["l"], p["s"] / 2, p["b"] / 2
    front = l / 2
    prop = "prop" in p
    nose = (2.0 if not prop else 1.7) * p["b"]
    cone = 3.3 * p["b"] if not prop else 0.42 * l
    stations = []
    for i in range(361):
        y = i / 360 * l
        w = 1.0
        z = 0.0
        if y < nose:
            t = 1 - y / nose
            w = (1 - t ** 2.15) ** 0.60
            z = -0.16 * r * t * t
        if y > l - cone:
            t = (y - (l - cone)) / cone
            w = 1 - 0.90 * t ** 1.75
            z = 0.62 * r * t ** 1.5
        h = w
        if "hump" in p:
            a, b = (v * l for v in p["hump"])
            up = min(1, max(0, (y - a) / (0.05 * l))) * min(1, max(0, (b - y) / (0.07 * l)))
            h = w * (1 + 0.22 * up)
        stations.append((front - y, max(0.02, w * r), max(0.02, h * r), z))
    rows = len(stations)
    pane = p["b"] * (0.62 if not prop else 0.80)

    def skin(i, j):
        y = i / (rows - 1) * l
        a = abs((j + 0.5) / 160 * 360)
        a = min(a, 360 - a)
        # The windscreen: six panes with thin posts.
        if p.get("nose"):
            if 0.215 * l < y < 0.275 * l and a < 66:
                return "white" if a < 2.5 else "glass"
        else:
            begin = pane + 0.0042 * a * p["b"]
            if begin < y < begin + 0.40 * p["b"] - 0.0012 * a * p["b"] and a < 78:
                return "white" if a < 2.3 or abs(a - 34) < 2.0 or abs(a - 60) < 2 else "glass"
        # Cabin windows only just show at the shoulders.
        if 82 < a < 92 and 0.13 * l < y < 0.80 * l and (y / (0.0135 * l)) % 1 < 0.5:
            return "glass"
        if y > l * 0.985 and not prop:
            return "dark"
        # The one decoration of every aircraft: a band behind the wing that belongs to no airline.
        if 0.775 * l < y - 0.0011 * a * l < 0.80 * l or 0.812 * l < y - 0.0011 * a * l < 0.820 * l:
            return "accent2"
        return "white"
    tube("body", stations, skin)

    tan = math.tan(math.radians(p["sweep"]))
    lead = front - p["at"] * l
    high = p.get("high")
    z = r * (0.92 if high else -0.45)
    up = 0.02 if high else 0.10
    kink = 0.36 * half
    for side in (-1, 1):
        # The leading edge is straight; the kink is at the trailing edge.
        def chord_at(x):
            return float(np.interp(x, [r * 0.6, kink, half], [p["root"], p["kink"], p["tip"]]))
        inner = 0.0 if high else r * 0.55
        end = half * (0.93 if p["let"] == "raked" else 1.0)
        sections = [(x, lead - (x - r * 0.6) * tan, chord_at(x), z + (x - inner) * up) for x in (inner, r * 0.6, kink, end) if x >= inner]
        sections = sorted({s[0]: s for s in sections}.values())
        if p["let"] == "raked":
            sections.append((half, sections[-1][1] - (half - end) * math.tan(math.radians(58)), p["tip"] * 0.34, sections[-1][3] + 0.35))
        surface("wing", sections, 0.115 if not prop else 0.14, side, wing_paint)
        tip_x, tip_y, tip_c, tip_z = sections[-1]
        if p["let"] in ("up", "split", "fence"):
            rise = 0.062 * half if p["let"] != "fence" else 0.03 * half
            rows3 = []
            for k in range(18):
                t = k / 17
                rows3.append([(side * (tip_x + 0.42 * rise * math.sin(t * math.pi / 2)), tip_y - 0.55 * tip_c * t - c * tip_c * (1 - 0.55 * t), tip_z + rise * t * t + e)
                              for c, e in ((0, 0), (0.5, 0.06), (1, 0), (0.5, -0.06))])
            grid("winglet", rows3, "accent2", close=True, caps=True)
        for n, (x, length, width) in enumerate(p["eng"]):
            edge = lead - (x - r * 0.6) * tan
            if prop:
                body = [(edge + length * 0.34 - length * t, width / 2 * min(1, 0.45 + 3.2 * t) * (1 - 0.72 * max(0, t - 0.45) ** 1.3), width / 2 * min(1, 0.5 + 3 * t), z + 0.10 * width) for t in np.linspace(0, 1, 60)]
                tube("nacelle", body, lambda i, j: "accent2" if i < 9 else "white", side * x, 64)
                propeller(side * x, edge + length * 0.37, p["prop"], z)
            else:
                pod = z + (x - inner) * up - 0.52 * width
                nacelle(side * x, edge + length * 0.60, length, width, pod)
                # The pylon joins the pod to the leading edge.
                box("pylon", side * x, edge + length * 0.02, 0.16 * width, length * 0.62, pod + 0.3 * width, pod + 0.62 * width, "wing", 0.02)
        # Fairings of the flap tracks behind the trailing edge.
        if not prop:
            for share in (0.24, 0.42, 0.60):
                x = share * half
                back = lead - (x - r * 0.6) * tan - chord_at(x)
                size = 0.011 * l
                tube("track", [(back + size * 1.8 - size * 3.0 * t, 0.26 * size * math.sin(math.pi * min(1, t * 0.96 + 0.02)) ** 0.6, 0.3 * size, z + (x - inner) * up - 0.1) for t in np.linspace(0, 1, 16)], "wing", side * x, 20)
        # Tail plane.
        t_half = p["tail"] / 2
        t_root = 0.30 * t_half * 2 * (0.62 if prop else 0.78)
        t_y = -front + (0.155 if not prop else 0.15) * l * (0.78 if p.get("ttail") else 1)
        t_tan = math.tan(math.radians(p["sweep"] + 5 if not prop else 6))
        t_z = r * 3.4 if p.get("ttail") else r * 0.55
        surface("tail", [(0, t_y, t_root, t_z), (t_half, t_y - t_half * t_tan, t_root * (0.40 if not prop else 0.62), t_z + 0.03 * t_half)], 0.10, side, tail_paint, 48, 60)
    if "rear" in p:
        x, length, width = p["rear"]
        for side in (-1, 1):
            nacelle(side * (r + 0.62 * width), -front + 0.315 * l, length, width, r * 0.35)
            box("pylon", side * (r + 0.1 * width), -front + 0.315 * l - length * 0.5, 0.7 * width, length * 0.5, r * 0.25, r * 0.45, "white", 0.02)
    # The fin, seen from its edge: a thin blade in the accent colour.
    fin_h, fin_l = (0.155 if not prop else 0.17) * l, (0.165 if not prop else 0.17) * l
    foot = -front + 0.215 * l
    rows = []
    for k in range(24):
        t = k / 23
        c0 = fin_l * (1 - 0.62 * t)
        y0 = foot - 0.62 * fin_l * t * (1.0 if not prop else 0.7)
        rows.append([(w * 0.030 * fin_l * (1 - 0.35 * t) * side, y0 - c0 * c, r * 0.7 + fin_h * t) for c, w, side in ((0, 0.05, 1), (0.12, 0.9, 1), (0.4, 1, 1), (1, 0.08, 1), (1, 0.08, -1), (0.4, 1, -1), (0.12, 0.9, -1), (0, 0.05, -1))])
    grid("fin", rows, "accent", close=True, caps=True)
    if p.get("nose"):
        propeller(0, front + 0.012 * l, p["prop"], 0)
    lamps = ((-1, "red"), (1, "green"))
    for side, name in lamps:
        x = half * (0.985 if p["let"] != "raked" else 0.93)
        y = lead - (x - r * 0.6) * tan - 0.10 * p["tip"]
        bpy.ops.mesh.primitive_uv_sphere_add(radius=0.0065 * max(l, 2 * half), location=(side * x, y, z + (x - r * 0.55) * up + 0.1 * p["tip"]))
        bpy.context.object.data.materials.append(material(name))
    return max(l, p["s"])


def nacelle(x, front, length, width, z):
    body = []
    for t in np.linspace(0, 1, 90):
        w = 0.80 + 0.20 * math.sin(min(1, t / 0.30) * math.pi / 2) if t < 0.30 else 1 - 0.50 * ((t - 0.30) / 0.70) ** 2.1
        body.append((front - t * length, w * width / 2, w * width / 2, z))
    tube("engine", body, lambda i, j: "edge" if i < 9 else "accent" if i < 60 else "line" if i < 62 else "edge" if i < 82 else "dark", x, 96)


def propeller(x, y, diameter, z):
    """Blades too fast to see: a thin veil with bright tips, as from a slow shutter."""
    veil = bpy.data.materials.get("veil")
    if veil is None:
        veil = bpy.data.materials.new("veil")
        veil.use_nodes = True
        node = veil.node_tree.nodes["Principled BSDF"]
        node.inputs["Base Color"].default_value = (0.75, 0.82, 1, 1)
        node.inputs["Alpha"].default_value = 0.42
        node.inputs["Roughness"].default_value = 0.6
    made = box("propeller", x, y, diameter, 0.055 * diameter, z + 0.2, z + 0.22, "white")
    made.data.materials.clear()
    made.data.materials.append(veil)
    tube("spinner", [(y + 0.12 * diameter * (1 - t), 0.075 * diameter * math.sqrt(t) + 0.004, 0.075 * diameter * math.sqrt(t) + 0.004, z + 0.25) for t in np.linspace(0, 1, 16)], "accent", x, 32)


def hull(length, beam, bow, stern=0.80, n=60, fine=0.62):
    """Half outlines of a hull mirrored to a loop; bow is the share of the length that narrows."""
    side = []
    for i in range(n + 1):
        t = i / n
        if t < bow:
            w = math.sin(t / bow * math.pi / 2) ** fine
        else:
            w = 1 - (1 - stern) * ((t - bow) / (1 - bow)) ** 5
        side.append((beam / 2 * w, length / 2 - t * length))
    return [(x, y) for x, y in side if x > 0 or y == length / 2] + [(-x, y) for x, y in reversed(side) if x > 0]


def scaled(outline, sx, sy, dy=0.0):
    return [(x * sx, y * sy + dy) for x, y in outline]


def rounded(w, l, r, y=0.0, x=0.0):
    out = []
    for cx, cy, a in ((w / 2 - r, l / 2 - r, 0), (-w / 2 + r, l / 2 - r, 90), (-w / 2 + r, -l / 2 + r, 180), (w / 2 - r, -l / 2 + r, 270)):
        out += [(x + cx + r * math.cos(math.radians(a + k * 11.25)), y + cy + r * math.sin(math.radians(a + k * 11.25))) for k in range(9)]
    return out


def ship():
    """A ferry of about 180 m for cars and cabins."""
    l, b = 180, 29
    shape = hull(l, b, 0.34)
    plate("hull", shape, -4, 9, ("white", "accent"), 0.5)
    plate("deck", scaled(shape, 0.925, 0.965), 8.6, 9.3, "deck")
    plate("house1", rounded(26, 122, 5, -14), 9, 15, ("white", "glass"), 0.35)
    plate("house2", rounded(23.4, 112, 5, -13), 15, 19, ("white", "glass"), 0.35)
    plate("sun", rounded(20.0, 60, 2, -30), 19, 19.35, "teak")
    plate("top", rounded(20, 34, 4, 22), 19, 23, ("white", "glass"), 0.35)
    # The bridge reaches over both sides.
    plate("bridge", [(-16.4, 31), (16.4, 31), (16.4, 35), (8, 41.5), (-8, 41.5), (-16.4, 35)], 19, 25, ("white", "glass"), 0.3)
    plate("bridge_glass", [(-15.5, 35.6), (-7.8, 41.9), (7.8, 41.9), (15.5, 35.6), (15.5, 36.9), (8.2, 43.3), (-8.2, 43.3), (-15.5, 36.9)], 19, 24.4, "glass")
    plate("funnel", rounded(9.5, 15, 3.5, -38), 19, 34, ("dark", "accent"), 0.4)
    plate("funnel_top", rounded(10.1, 15.6, 3.6, -38), 30.5, 32.6, "white", 0.2)
    for x in (-2.2, 2.2):
        plate("pipe", rounded(2.2, 5, 1, -38, x), 34, 36, "line")
    plate("pool", rounded(7, 13, 1.4, -13), 19.3, 19.8, "white", 0.1)
    plate("water", rounded(5.4, 11.2, 1.1, -13), 19.8, 19.9, "accent2")
    for side in (-1, 1):
        for y in (14, 2, -10, -22, -34, -46):
            tube("lifeboat", [(y + 4.4 - 8.8 * t, 1.55 * math.sin(math.pi * (0.06 + 0.88 * t)) ** 0.55, 1.5, 16.2) for t in np.linspace(0, 1, 22)], lambda i, j: "orange", side * 13.1, 28)
        for y in range(-56, -46, 3):
            box("vent", side * 6, y, 3, 1.8, 19.3, 20.6, "wing", 0.1)
    # The bow with its windlasses and the landing circle.
    for side in (-1, 1):
        box("winch", side * 5, 58, 2.4, 4.2, 9.3, 11, "wing", 0.2)
    ring("circle", 0, 66, 4.6, 0.7, 9.4, "white")
    box("mast", 0, 25, 1.4, 1.4, 23, 38, "white")
    box("radar", 0, 25, 8.2, 0.9, 36, 37, "white", 0.1)
    box("ramp", 0, -86.5, 17, 5, 8.6, 9.6, "wing", 0.2)
    return l / 1.12


def ring(name, x, y, radius, width, z, paint):
    rows = [[(x + (radius + d) * math.cos(a), y + (radius + d) * math.sin(a), z) for a in np.linspace(0, 2 * math.pi, 64, endpoint=False)] for d in (0, width)]
    return grid(name, rows, paint, close=True)


def catamaran():
    """A fast ferry of about 45 m on two hulls."""
    l, b = 45, 12.4
    for side in (-1, 1):
        shape = [(x + side * 4.55, y) for x, y in hull(l, 3.3, 0.42, 0.9, fine=0.8)]
        plate("hull", shape, -2, 2.6, ("white", "accent"), 0.12)
    plate("bridge_deck", [(-4.4, 12.5), (4.4, 12.5), (6.0, 9), (6.2, -20), (-6.2, -20), (-6.0, 9)], 1.5, 3.1, ("deck", "white"), 0.15)
    plate("cabin", [(-2.6, 13.2), (2.6, 13.2), (4.7, 9.4), (5.5, 4), (5.5, -12.5), (4.9, -13.6), (-4.9, -13.6), (-5.5, -12.5), (-5.5, 4), (-4.7, 9.4)], 3.1, 5.6, ("glass", "glass"), 0.5)
    plate("roof", [(-2.3, 9.4), (2.3, 9.4), (4.2, 6.2), (4.75, 2), (4.75, -11.8), (4.3, -12.7), (-4.3, -12.7), (-4.75, -11.8), (-4.75, 2), (-4.2, 6.2)], 5.5, 6.0, "white", 0.2)
    plate("wheelhouse", [(-1.5, 6.8), (1.5, 6.8), (2.9, 4.6), (3.0, 0.4), (-3.0, 0.4), (-2.9, 4.6)], 6, 7.9, ("glass", "glass"), 0.3)
    plate("wheel_roof", [(-1.3, 4.7), (1.3, 4.7), (2.4, 3.3), (2.6, 0.5), (-2.6, 0.5), (-2.4, 3.3)], 7.8, 8.3, "white", 0.15)
    for side in (-1, 1):
        plate("stripe", rounded(0.7, 11.5, 0.3, -6, side * 3.2), 6, 6.06, "accent2")
        plate("stack", rounded(1.3, 2.6, 0.5, -15.8, side * 4.7), 3.1, 5.8, ("dark", "accent"), 0.1)
        tube("raft", [(-9 + 1.2 - 2.4 * t, 0.42, 0.42, 6.3) for t in np.linspace(0, 1, 8)], "white", side * 1.4, 20)
    box("panel", 0, -4.8, 2.6, 5.4, 6, 6.08, "dark")
    for y in range(-19, -14):
        box("seat", 0, y, 6.4, 0.42, 3.1, 3.6, "accent2", 0.05)
    box("radar", 0, 2.4, 2.5, 0.32, 9.2, 9.5, "white", 0.05)
    box("mast", 0, 1.9, 0.35, 0.5, 8, 9.4, "white")
    return l / 1.07


def boat():
    """A passenger launch of about 14 m."""
    l, b = 14, 4.3
    shape = hull(l, b, 0.52, 0.86, fine=0.78)
    plate("hull", shape, -0.6, 1.25, ("white", "accent"), 0.09)
    plate("deck", scaled(shape, 0.84, 0.90, -0.1), 1.2, 1.29, "teak")
    plate("cabin", [(-0.62, 3.0), (0.62, 3.0), (1.30, 1.7), (1.48, 0.2), (1.48, -3.2), (-1.48, -3.2), (-1.48, 0.2), (-1.30, 1.7)], 1.25, 2.3, ("glass", "glass"), 0.16)
    plate("roof", [(-0.62, 1.55), (0.62, 1.55), (1.16, 0.75), (1.34, -0.3), (1.34, -3.4), (-1.34, -3.4), (-1.34, -0.3), (-1.16, 0.75)], 2.27, 2.5, "white", 0.1)
    for side in (-1, 1):
        plate("stripe", rounded(0.22, 2.9, 0.1, -1.6, side * 0.92), 2.5, 2.52, "accent2")
        box("bench", side * 1.2, -4.6, 0.5, 2.0, 1.29, 1.65, "accent2", 0.05)
        box("engine", side * 0.6, -7.0, 0.62, 1.05, 0.9, 1.9, "dark", 0.14)
    box("hatch", 0, -1.7, 0.85, 1.1, 2.5, 2.56, "glass", 0.02)
    ring("buoy", 0, -2.95, 0.22, 0.13, 2.56, "orange")
    box("radar", 0, 0.35, 0.95, 0.16, 2.8, 2.9, "white", 0.03)
    ring("rail", 0, 4.6, 0.20, 0.07, 1.31, "edge")
    return l / 0.95


def helicopter():
    """A light touring helicopter. The app draws its turning blades, so there are none here."""
    # Fractions of one unit, matching HUB and ROTOR in GlobeFilmLayer.
    stations = []
    for i in range(201):
        t = i / 200
        y = 0.44 - t * 0.60
        w = 0.175 * math.sin(min(1, t / 0.42) * math.pi / 2) ** 0.62 if t < 0.42 else 0.175 - 0.137 * ((t - 0.42) / 0.58) ** 1.5
        stations.append((y, max(0.002, w), max(0.002, w * 0.95), 0))

    def skin(i, j):
        t = i / 200
        a = (j + 0.5) / 160 * 360
        a = min(a, 360 - a)
        if 0.045 < t < 0.335 and a < 84:
            return "white" if a < 3.2 or 0.215 < t < 0.228 else "glass"
        if 0.37 < t < 0.52 and 58 < a < 88:
            return "glass"
        if 0.57 < t < 0.63 or 0.655 < t < 0.675:
            return "accent2"
        return "white"
    tube("body", stations, skin)
    tube("boom", [(-0.10 - 0.55 * t, 0.040 - 0.020 * t, 0.040 - 0.020 * t, 0.03) for t in np.linspace(0, 1, 60)], lambda i, j: "accent2" if 44 < i < 50 else "white", 0, 48)
    plate("engine", rounded(0.135, 0.24, 0.05, 0.05), 0.12, 0.21, ("wing", "wing"), 0.02)
    for side in (-1, 1):
        plate("intake", rounded(0.03, 0.08, 0.012, 0.09, side * 0.045), 0.205, 0.215, "dark")
        tube("skid", [(0.36 - 0.52 * t, 0.012, 0.012, -0.2) for t in np.linspace(0, 1, 20)], "edge", side * 0.205, 16)
        for y in (0.22, -0.02):
            box("strut", side * 0.15, y, 0.12, 0.016, -0.17, -0.15, "edge")
        surface("plane", [(0, -0.475, 0.075, 0.03), (0.15, -0.490, 0.055, 0.03)], 0.12, side, lambda s, c: "accent2" if s > 0.86 else "edge" if c < 0.08 else "white", 30, 40)
    plate("fin", [(-0.008, -0.55), (0.008, -0.55), (0.010, -0.69), (-0.010, -0.69)], 0.0, 0.16, "accent", 0.003)
    box("tail_rotor", 0.034, -0.655, 0.010, 0.17, 0.05, 0.06, "edge")
    ring("hub_ring", 0, 0.10, 0.012, 0.018, 0.232, "dark")
    return 1.0


def stage(unit, units):
    scene = bpy.context.scene
    scene.render.engine = "CYCLES"
    scene.cycles.device = "CPU"
    scene.cycles.samples = SAMPLES
    scene.cycles.use_denoising = False
    scene.cycles.seed = 7
    scene.render.film_transparent = True
    scene.render.resolution_x = scene.render.resolution_y = SIZE * OVERSAMPLE
    scene.render.image_settings.file_format = "PNG"
    scene.render.image_settings.color_mode = "RGBA"
    scene.view_settings.view_transform = "Standard"
    camera = bpy.data.objects.new("camera", bpy.data.cameras.new("camera"))
    camera.data.type = "ORTHO"
    camera.data.ortho_scale = unit * units
    camera.data.clip_end = unit * 20
    camera.location = (0, 0, unit * 5)
    bpy.context.collection.objects.link(camera)
    scene.camera = camera
    # The picture turns with the route, so its light must come from the nose and from both sides alike.
    for x, y, z, energy, size, color in ((0, 1.6, 2.4, 47, 0.9, (1, 0.97, 0.92)), (-2.2, -0.2, 1.3, 15, 1.4, (0.72, 0.82, 1)), (2.2, -0.2, 1.3, 15, 1.4, (0.72, 0.82, 1)), (0, -2.4, 1.2, 10, 1.0, (0.62, 0.70, 1))):
        lamp = bpy.data.lights.new("lamp", "AREA")
        lamp.energy, lamp.size, lamp.color = energy * unit * unit, size * unit, color
        made = bpy.data.objects.new("lamp", lamp)
        made.location = (x * unit, y * unit, z * unit)
        made.rotation_euler = (-made.location).to_track_quat("-Z", "Y").to_euler()
        bpy.context.collection.objects.link(made)
    world = bpy.data.worlds.new("world")
    world.use_nodes = True
    world.node_tree.nodes["Background"].inputs[0].default_value = (0.55, 0.65, 0.85, 1)
    world.node_tree.nodes["Background"].inputs[1].default_value = 0.35
    scene.world = world


def finish(raw, target):
    """Scales down in premultiplied colour and adds the soft dark rim that lifts the craft off bright and dark ground."""
    data = np.asarray(Image.open(raw).convert("RGBA")).astype(np.float32) / 255
    data[..., :3] *= data[..., 3:]
    small = data.reshape(SIZE, OVERSAMPLE, SIZE, OVERSAMPLE, 4).mean(axis=(1, 3))
    alpha = Image.fromarray((small[..., 3] * 255).astype(np.uint8))
    near = np.asarray(alpha.filter(ImageFilter.GaussianBlur(SIZE * 0.008))).astype(np.float32) / 255
    far = np.asarray(alpha.filter(ImageFilter.GaussianBlur(SIZE * 0.026))).astype(np.float32) / 255
    halo = np.clip(near * 0.62 + far * 0.42, 0, 0.72)
    out = np.empty_like(small)
    out[..., :3] = small[..., :3] + np.array(NIGHT, np.float32) / 255 * (halo * (1 - small[..., 3]))[..., None]
    out[..., 3] = small[..., 3] + halo * (1 - small[..., 3])
    out[..., :3] = np.where(out[..., 3:] > 0, out[..., :3] / np.maximum(out[..., 3:], 1e-4), 0)
    out[out[..., 3] < 1 / 255] = 0
    Image.fromarray((np.clip(out, 0, 1) * 255 + 0.5).astype(np.uint8), "RGBA").save(target, "WEBP", quality=88, method=6, alpha_quality=92, exact=False)


def main():
    target = sys.argv[1]
    os.makedirs(target, exist_ok=True)
    for key in sys.argv[2:] or [*AIRCRAFT, *VESSELS, "helicopter"]:
        bpy.ops.wm.read_factory_settings(use_empty=True)
        unit = aircraft(AIRCRAFT[key]) if key in AIRCRAFT else {"ship": ship, "catamaran": catamaran, "boat": boat, "helicopter": helicopter}[key]()
        stage(unit, UNITS.get(key, 1.16))
        raw = os.path.join(target, key + ".raw.png")
        bpy.context.scene.render.filepath = raw
        bpy.ops.render.render(write_still=True)
        finish(raw, os.path.join(target, key + ".webp"))
        os.remove(raw)
        print(key, os.path.getsize(os.path.join(target, key + ".webp")), flush=True)


main()
