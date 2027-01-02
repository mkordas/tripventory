#!/usr/bin/env python3
"""Writes the small 3D models of the Timeline film. Run by hand, never by Gradle or CI.

    python3 scripts/craft/export-mesh.py [OUT]        needs numpy

Every shape is original and built here from overall dimensions in metres; those of the aircraft are the ones of
render-craft.py. A likeness and not a technical drawing. No logo, airline or maker's mark.
x points right, y ahead and z up. The longest side is one unit and the ground (or the keel) is z = 0.

File `craft.bin`, big endian: "TVC1", u8 models; per model: u8 name length, name, u16 vertices, u16 triangles, then per vertex
i16 x y z (/ 20000), i8 normal x y z (/ 127), u8 paint; per triangle three u16.
"""
import ast
import math
import pathlib
import struct
import sys

import numpy as np

HERE = pathlib.Path(__file__).resolve().parent
TARGET = HERE.parents[1] / "composeApp/src/commonMain/composeResources/files/timeline/craft.bin"
PAINTS = ["white", "wing", "edge", "accent", "glass", "dark", "red", "green", "skin", "jacket", "orange", "light", "steel", "tyre", "veil"]


def dimensions():
    """The table of render-craft.py, read without running Blender."""
    for node in ast.parse((HERE / "render-craft.py").read_text("utf-8")).body:
        if isinstance(node, ast.Assign) and node.targets[0].id == "AIRCRAFT":
            return {k.value: {a.arg: ast.literal_eval(a.value) for a in v.keywords} for k, v in zip(node.value.keys, node.value.values)}


class Model:
    def __init__(self):
        self.v, self.n, self.p, self.f = [], [], [], []

    def grid(self, rows, paint, caps=True, close=True):
        """A smooth skin through rows of points; paint(i, j) names the paint of a face."""
        rows = np.asarray(rows, float)
        n, m = rows.shape[:2]
        across = np.roll(rows, -1, 1) - np.roll(rows, 1, 1)
        along = np.gradient(rows, axis=0) if n > 1 else np.zeros_like(rows)
        normal = np.cross(across, along)
        size = np.linalg.norm(normal, axis=2, keepdims=True)
        normal = normal / np.maximum(size, 1e-9)
        middle = rows.mean(1, keepdims=True)
        if ((rows - middle) * normal).sum() < 0:
            normal = -normal
        for i in range(n - 1):
            for j in range(m if close else m - 1):
                k = (j + 1) % m
                name = paint(i, j) if callable(paint) else paint
                self.quad([rows[i, j], rows[i, k], rows[i + 1, k], rows[i + 1, j]], name, [normal[i, j], normal[i, k], normal[i + 1, k], normal[i + 1, j]])
        if caps:
            for i, sign in ((0, -1), (n - 1, 1)):
                way = rows[i].mean(0) - rows[1 if i == 0 else n - 2].mean(0)
                way = way / max(np.linalg.norm(way), 1e-9)
                name = paint(min(i, n - 2), 0) if callable(paint) else paint
                for j in range(1, m - 1):
                    self.triangle([rows[i, 0], rows[i, j], rows[i, j + 1]], name, [way] * 3)

    def quad(self, p, name, n=None):
        n = n or [None] * 4
        self.triangle([p[0], p[1], p[2]], name, [n[0], n[1], n[2]])
        self.triangle([p[0], p[2], p[3]], name, [n[0], n[2], n[3]])

    def triangle(self, p, name, n):
        p = [np.asarray(q, float) for q in p]
        face = np.cross(p[1] - p[0], p[2] - p[0])
        size = np.linalg.norm(face)
        if size < 1e-7:
            return
        face = face / size
        mean = sum(x for x in n if x is not None) if n[0] is not None else None
        if mean is not None and face @ mean < 0:
            p, n, face = [p[0], p[2], p[1]], [n[0], n[2], n[1]], -face
        start = len(self.v)
        for q, w in zip(p, n):
            self.v.append(q); self.n.append(face if w is None or w @ face < .5 else w); self.p.append(PAINTS.index(name))
        self.f.append((start, start + 1, start + 2))

    def block(self, outline, bottom, top, paint, side=None, shrink=1.0, lid=True):
        """An upright block over a convex or nearly convex outline; the lid may be smaller than the foot."""
        o = np.asarray(outline, float)
        c = o.mean(0)
        if np.cross(np.append(o[1] - o[0], 0), np.append(o[2] - o[1], 0))[2] < 0:
            o = o[::-1]
        up = c + (o - c) * shrink
        n = len(o)
        for i in range(n):
            k = (i + 1) % n
            self.quad([(*o[i], bottom), (*o[k], bottom), (*up[k], top), (*up[i], top)], side or paint)
        for i in range(1, n - 1 if lid else 1):
            self.triangle([(*up[0], top), (*up[i], top), (*up[i + 1], top)], paint, [None] * 3)

    def box(self, x, y, w, l, bottom, top, paint, side=None, shrink=1.0):
        self.block([(x - w / 2, y - l / 2), (x + w / 2, y - l / 2), (x + w / 2, y + l / 2), (x - w / 2, y + l / 2)], bottom, top, paint, side, shrink)

    def tube(self, stations, paint, x=0.0, around=14, square=1.0):
        """Stations (y, half width, half height, z) along y; square below 1 makes a rounder box."""
        rows = []
        for y, w, h, z in stations:
            row = []
            for j in range(around):
                a = 2 * math.pi * j / around
                s, c = math.sin(a), math.cos(a)
                row.append((x + w * math.copysign(abs(s) ** square, s), y, z + h * math.copysign(abs(c) ** square, c)))
            rows.append(row)
        self.grid(rows, paint)

    def limb(self, a, b, ra, rb, paint, around=8):
        a, b = np.asarray(a, float), np.asarray(b, float)
        way = (b - a) / np.linalg.norm(b - a)
        u = np.cross(way, (1, 0, 0) if abs(way[0]) < .8 else (0, 1, 0)); u /= np.linalg.norm(u)
        w = np.cross(way, u)
        ring = lambda c, r: [c + r * (u * math.cos(2 * math.pi * j / around) + w * math.sin(2 * math.pi * j / around)) for j in range(around)]
        self.grid([ring(a - way * ra * .5, ra * .5), ring(a, ra), ring(b, rb), ring(b + way * rb * .5, rb * .5)], paint)

    def ball(self, c, r, paint, n=8):
        self.grid([[(c[0] + r * max(math.sin(math.pi * i / n), .02) * math.cos(2 * math.pi * j / 10), c[1] + r * max(math.sin(math.pi * i / n), .02) * math.sin(2 * math.pi * j / 10), c[2] + r * math.cos(math.pi * i / n)) for j in range(10)] for i in range(n + 1)], paint)

    def wheel(self, x, y, r, w, paint="tyre"):
        self.grid([[(x + s * w / 2, y + k * r * math.cos(a), r + k * r * math.sin(a)) for a in np.linspace(0, 2 * math.pi, 14, endpoint=False)] for s, k in ((-1, .6), (-1, 1), (1, 1), (1, .6))], paint)

    def data(self):
        v = np.array(self.v)
        low, high = v.min(0), v.max(0)
        unit = max(high[:2] - low[:2])
        if high[2] - low[2] > unit:
            unit = high[2] - low[2]
        v = (v - [(low[0] + high[0]) / 2, (low[1] + high[1]) / 2, low[2]]) / unit
        rows, index, faces = [], {}, []
        for q, n, p in zip(v, self.n, self.p):
            rows.append((*(int(round(c * 20000)) for c in q), *(int(round(c * 127)) for c in n), p))
        unique = []
        for face in self.f:
            out = []
            for i in face:
                if rows[i] not in index:
                    index[rows[i]] = len(unique); unique.append(rows[i])
                out.append(index[rows[i]])
            if len(set(out)) == 3:
                faces.append(out)
        return unique, faces


def aircraft(p):
    m = Model()
    l, half, r = p["l"], p["s"] / 2, p["b"] / 2
    front, prop, high = l / 2, "prop" in p, p.get("high")
    nose, cone = (2.0 if not prop else 1.7) * p["b"], 3.3 * p["b"] if not prop else .42 * l
    ys = np.concatenate([nose * np.array([0, .02, .07, .16, .3, .44, .6, .8, 1]), np.linspace(nose, l - cone, 7)[1:], l - cone + cone * np.array([.2, .4, .6, .8, 1])])
    stations = []
    for y in ys:
        w, z = 1.0, 0.0
        if y < nose:
            t = 1 - y / nose; w, z = (1 - t ** 2.15) ** .6, -.16 * r * t * t
        if y > l - cone:
            t = (y - (l - cone)) / cone; w, z = 1 - .9 * t ** 1.75, .62 * r * t ** 1.5
        h = w
        if "hump" in p:
            a, b = (v * l for v in p["hump"]); h = w * (1 + .24 * min(1, max(0, (y - a) / (.05 * l))) * min(1, max(0, (b - y) / (.07 * l))))
        stations.append((front - y, max(.03, w * r), max(.03, h * r), z))
    around = 24

    def skin(i, j):
        a = (j + .5) / around * 360
        a = min(a, 360 - a)
        y = (ys[i] + ys[min(i + 1, len(ys) - 1)]) / 2
        if 3 <= i <= 4 and a < 62 and not p.get("nose") or p.get("nose") and .19 * l < y < .3 * l and a < 62:
            return "glass"
        if 75 < a < 90 and nose * .9 < y < l - cone * .75:
            return "glass"
        if y > l - cone * .5 and not prop or prop and l * .6 < y < l * .8:
            return "accent"
        return "white"
    m.tube(stations, skin, around=around)
    tan, lead, kink = math.tan(math.radians(p["sweep"])), front - p["at"] * l, .36 * half
    z, up = r * (.92 if high else -.45), .02 if high else .1

    def airfoil(x, y, chord, at, thick, side):
        pts = []
        for c, t in ((0, 0), (.08, .6), (.3, 1), (.65, .7), (1, .03), (.65, -.4), (.3, -.6), (.08, -.4)):
            pts.append((side * x, y - c * chord, at + t * thick * chord * .5))
        return pts
    for side in (-1, 1):
        chord = lambda x: float(np.interp(x, [r * .6, kink, half], [p["root"], p["kink"], p["tip"]]))
        end = half * (.93 if p["let"] == "raked" else 1)
        xs = [0 if high else r * .5, kink, (kink + end) / 2, end]
        rows = [airfoil(x, lead - max(0, x - r * .6) * tan, chord(x), z + x * up, .13, side) for x in xs]
        if p["let"] == "raked":
            rows.append(airfoil(half, lead - (end - r * .6) * tan - (half - end) * 1.6, p["tip"] * .35, z + half * up + .35, .1, side))
        m.grid(rows, lambda i, j: "edge" if j in (0, 7) else "wing")
        if p["let"] in ("up", "split", "fence"):
            rise, y0, z0 = .07 * half, lead - (half - r * .6) * tan, z + half * up
            m.grid([[(side * (half + .4 * rise * t + e), y0 - .5 * p["tip"] * t - c * p["tip"] * (1 - .5 * t), z0 + rise * t) for c, e in ((0, 0), (.5, .09), (1, 0), (.5, -.09))] for t in (0, .5, 1)], "accent")
        for x, length, width in p["eng"]:
            edge = lead - (x - r * .6) * tan
            if prop:
                m.tube([(edge + length * (.34 - t), width / 2 * min(1, .5 + 3 * t) * (1 - .7 * max(0, t - .45)), width / 2 * min(1, .5 + 3 * t), z + .1 * width) for t in (0, .1, .2, .5, .8, 1)], "white", side * x, 10)
                disc(m, side * x, edge + length * .37, p["prop"] / 2, z + .1)
            else:
                pod = z + x * up - .55 * width
                engine(m, side * x, edge + length * .6, length, width, pod)
                m.box(side * x, edge - length * .05, .2 * width, length * .7, pod + .3 * width, pod + .62 * width, "wing")
        th = p["tail"] / 2
        root, ty = .6 * th * (.62 if prop else .78), -front + (.155 if not prop else .15) * l * (.78 if p.get("ttail") else 1)
        tz, tt = (r * 3.4 if p.get("ttail") else r * .55), math.tan(math.radians(p["sweep"] + 5 if not prop else 6))
        m.grid([airfoil(0, ty, root, tz, .12, side), airfoil(th, ty - th * tt, root * .45, tz + .06 * th, .12, side)], "white")
    if "rear" in p:
        x, length, width = p["rear"]
        for side in (-1, 1):
            engine(m, side * (r + .62 * width), -front + .315 * l, length, width, r * .35)
    fh, fl, foot = (.155 if not prop else .17) * l, (.165 if not prop else .17) * l, -front + .215 * l
    m.grid([[(s * w * .035 * fl * (1 - .35 * t), foot - .62 * fl * t * (1 if not prop else .7) - c * fl * (1 - .62 * t), r * .6 + fh * t) for c, w, s in ((0, .05, 1), (.2, 1, 1), (.6, .8, 1), (1, .05, 1), (.6, .8, -1), (.2, 1, -1))] for t in (0, .35, .7, 1)], "accent")
    if p.get("nose"):
        disc(m, 0, front + .012 * l, p["prop"] / 2, 0)
    return m


def engine(m, x, front, length, width, z):
    ts = (0, .06, .2, .45, .7, 1)
    m.tube([(front - t * length, w * width / 2, w * width / 2, z) for t, w in zip(ts, (.82, .96, 1, .97, .8, .5))], lambda i, j: "edge" if i == 0 else "accent" if i < 4 else "steel", x, 14)
    m.ball((x, front - .02 * length, z), width * .36, "dark", 5)


def disc(m, x, y, r, z):
    """Blades too fast to see."""
    for a in range(0, 360, 60):
        c, s = math.cos(math.radians(a)), math.sin(math.radians(a)); w = .09 * r
        for flip in (1, -1):
            m.quad([(x - s * w, y + .02 * flip, z + c * w), (x + s * w, y + .02 * flip, z - c * w), (x + c * r + s * w, y + .02 * flip, z + s * r - c * w), (x + c * r - s * w, y + .02 * flip, z + s * r + c * w)][::flip], "veil")
    m.ball((x, y, z), .12 * r, "accent", 5)


def side_shape(m, outline, half, paint, glass=()):
    """A body from its side view (y, z); each edge of the outline may have its own paint."""
    o = np.array(outline, float)
    n = len(o)
    c = o.mean(0)
    for i in range(n):
        k = (i + 1) % n
        a, b = o[i], o[k]
        name = glass[i] if i < len(glass) and glass[i] else paint
        wa, wb = half(a[1]), half(b[1])
        out = np.array((0, b[1] - a[1], -(b[0] - a[0]))); mid = (a + b) / 2 - c
        if out[1] * mid[0] + out[2] * mid[1] < 0: out = -out
        out = out / np.linalg.norm(out)
        m.quad([(-wa, a[0], a[1]), (wa, a[0], a[1]), (wb, b[0], b[1]), (-wb, b[0], b[1])], name, [out] * 4)
    for s in (-1, 1):
        for i in range(n):
            k = (i + 1) % n
            m.triangle([(s * half(c[1]), c[0], c[1]), (s * half(o[i][1]), *o[i]), (s * half(o[k][1]), *o[k])], paint, [np.array((s, 0, .15))] * 3)


def loft(m, stations, paint, around=28, power=.62):
    """A rounded body through stations (y, half width, bottom, top, half width at the top)."""
    rows = []
    for y, w, low, high, roof in stations:
        row = []
        for j in range(around):
            a = 2 * math.pi * (j + .5) / around
            s, c = math.sin(a), math.cos(a)
            x = math.copysign(abs(s) ** power, s); h = .5 + .5 * math.copysign(abs(c) ** power, c)
            row.append((x * (w + (roof - w) * h), y, low + (high - low) * h))
        rows.append(row)
    m.grid(rows, paint)


def car():
    """An electric saloon of 4.8 m: one smooth body, one dark roof of glass."""
    m = Model()
    loft(m, [(2.42, .62, .34, .58, .56), (2.36, .78, .26, .70, .70), (2.15, .88, .2, .80, .78), (1.6, .94, .18, .91, .82), (.9, .95, .18, .99, .84), (0, .95, .18, 1.02, .86), (-1.0, .95, .18, 1.04, .86), (-1.8, .94, .2, 1.05, .82), (-2.2, .88, .26, 1.0, .76), (-2.38, .76, .36, .9, .68)], "white")
    loft(m, [(1.28, .74, .9, .96, .70), (.85, .78, .9, 1.17, .66), (.3, .80, .9, 1.40, .62), (-.25, .81, .9, 1.47, .62), (-.9, .80, .9, 1.43, .61), (-1.5, .77, .9, 1.26, .62), (-2.02, .72, .9, 1.05, .66)], "glass")
    # Painted frames keep the glass from being one dark lump.
    for s in (-1, 1):
        for y0, z0, y1, z1 in ((.95, 1.14, .3, 1.385), (.3, 1.385, -.25, 1.455), (-.25, 1.455, -.9, 1.415), (-.9, 1.415, -1.5, 1.245), (-1.5, 1.245, -1.95, 1.06)):
            m.limb((s * .655, y0, z0), (s * .655, y1, z1), .03, .03, "steel", 6)
        for y in (1.45, -1.45):
            m.wheel(s * .86, y, .35, .2); m.wheel(s * .9, y, .23, .15, "steel")
        m.box(s * .6, 2.33, .34, .12, .6, .67, "light"); m.box(s * 1.0, .82, .18, .14, .98, 1.08, "white")
    m.box(0, -2.34, 1.3, .1, .82, .88, "red")
    return m


def bus():
    """A coach of 12 m."""
    m = Model(); half = lambda z: 1.27 if z < 3.2 else 1.1
    side_shape(m, [(6, .4), (6.05, 1.3), (5.75, 3.1), (5.4, 3.5), (-5.9, 3.5), (-6, 3), (-6, .4)], half, "white", ("accent", "glass", "glass", "white", "white", "white"))
    for s in (-1, 1):
        m.box(s * 1.27, -.1, .04, 11, 1.75, 2.95, "glass"); m.box(s * 1.27, 0, .05, 11.8, .5, 1.2, "accent")
        for y in (4, -3.4, -4.7): m.wheel(s * 1.12, y, .5, .34)
        m.box(s * .9, 6.0, .4, .12, .75, .95, "light"); m.box(s * 1.4, 5.9, .2, .2, 2.1, 2.9, "dark")
    m.box(0, -1, 1.7, 3, 3.5, 3.75, "wing"); m.box(0, -4.4, 1.7, 1.6, 3.5, 3.75, "wing")
    return m


def train():
    """The leading car and a half of a fast train, shorter and wider than in life: it has to be read at the size of a thumb."""
    m = Model()
    for y0, y1, head in ((15, -3.2, True), (-3.8, -13, False)):
        ys = [y0 - v for v in (0, .5, 1.6, 3.2, 5.2, 7)] + [y1] if head else [y0, y1]
        st = [(y, w * 1.85, h * 1.9, z * 1.17) for y, w, h, z in zip(ys, (.3, .55, .76, .9, .98, 1, 1), (.16, .32, .55, .78, .95, 1, 1), (1.05, 1.2, 1.45, 1.72, 1.92, 2, 2))] if head else [(y, 1.85, 1.9, 2.34) for y in ys]
        m.tube(st, lambda i, j, head=head: ("glass" if head and i in (2, 3) and (j in (0, 1, 18, 19)) else "glass" if (not head or i >= 4) and j in (4, 15) else "accent" if j in (6, 7, 12, 13) or head and i < 2 else "white"), around=20, square=.55)
        for y in ((11, 8.5, 1, -1.5) if head else (-5.6, -8, -11.5)):
            for s in (-1, 1): m.wheel(s * 1.05, y, .5, .25)
    for s in (-1, 1): m.box(s * .72, 14.4, .45, .5, 1.25, 1.55, "light")
    m.box(0, 3, 1.9, 5, 4.2, 4.5, "wing"); m.box(0, -8.5, 1.9, 4, 4.2, 4.5, "wing")
    return m


def ferry():
    """A ferry of about 90 m for cars and people."""
    m = Model(); l, b = 90, 17
    o = [(0, l / 2), (b * .28, l * .40), (b * .44, l * .30), (b / 2, l * .16), (b / 2, -l * .46), (b * .42, -l / 2)]
    o = o + [(-x, y) for x, y in reversed(o) if x]
    f = lambda sx, sy, dy=0: [(x * sx, y * sy + dy) for x, y in o]
    m.block(f(.86, .96), 0, 3, "accent", lid=False); m.block(f(1, 1), 3, 8, "white", lid=False); m.block(f(.97, .975), 8, 8.3, "wing")
    m.block(f(.86, .66, -6), 8.3, 10.6, "white", "glass", .99); m.block(f(.88, .67, -6), 10.6, 11.2, "white"); m.block(f(.76, .55, -8), 11.2, 13.4, "white", "glass", .98); m.block(f(.79, .56, -8), 13.4, 13.9, "white")
    m.box(0, 12, 17.5, 6, 13.9, 16.4, "white", "glass", .95); m.box(0, 12, 17.8, 6.4, 16.4, 16.9, "white")
    m.box(0, -22, 5.6, 8, 13.9, 21, "accent", "accent", .86); m.box(0, -22, 5, 7.2, 20.6, 22, "dark"); m.box(0, 11, .8, .8, 16.9, 24, "white"); m.box(0, 11, 5, .8, 21.5, 22.2, "white")
    for s in (-1, 1):
        for y in (2, -8, -18, -30): m.tube([(y + 3 - 6 * t, w, 1.1, 12) for t, w in ((0, .3), (.2, 1.1), (.8, 1.1), (1, .3))], "orange", s * 7.3, 8)
    return m


def person(m, x, y, hip, lean, jacket, legs, arms, pack=None, helmet=None):
    """One figure. legs and arms: pairs (knee or elbow, foot or hand) as (x, y, z)."""
    chest = (x, y + .5 * math.sin(lean), hip + .5 * math.cos(lean))
    m.limb((x, y, hip), chest, .16, .2, jacket, 10)
    m.limb(chest, (chest[0], chest[1] + .1 * math.sin(lean), chest[2] + .13), .08, .07, "skin")
    head = (x, chest[1] + .2 * math.sin(lean) + .03, chest[2] + .28)
    m.ball(head, .135, "skin"); m.ball((head[0], head[1] - .02, head[2] + .045), .145, helmet or "dark")
    for s, (knee, foot) in zip((-1, 1), legs):
        m.limb((x + s * .1, y, hip), knee, .1, .075, "dark"); m.limb(knee, foot, .075, .055, "dark"); m.box(foot[0], foot[1] + .07, .11, .28, foot[2] - .07, foot[2] + .02, "tyre")
    for s, (elbow, hand) in zip((-1, 1), arms):
        m.limb((x + s * .2, chest[1], chest[2] - .02), elbow, .07, .06, jacket); m.limb(elbow, hand, .055, .045, jacket); m.ball(hand, .05, "skin", 4)
    if pack:
        m.limb((x, y - .2, hip + .1), (x, y - .22 + .4 * math.sin(lean), hip + .5), .17, .15, pack, 8)
    return m


def walk():
    m = Model()
    person(m, 0, 0, .92, .1, "jacket", [((-.1, .22, .52), (-.1, .32, .08)), ((.1, .06, .48), (.1, -.34, .12))], [((-.3, -.16, 1.16), (-.28, .02, .96)), ((.3, .2, 1.16), (.27, .42, 1.1))], "orange")
    m.limb((.27, .42, 1.1), (.3, .52, .03), .018, .012, "steel", 5)
    return m


def ski():
    m = Model()
    person(m, 0, -.05, .62, .75, "orange", [((-.16, .22, .42), (-.14, .02, .12)), ((.16, .22, .42), (.14, .02, .12))], [((-.4, .42, .86), (-.42, .62, .78)), ((.4, .42, .86), (.42, .62, .78))], None, "accent")
    for s in (-1, 1):
        m.grid([[(s * .14 + w, y, z + e) for w, e in ((-.05, 0), (.05, 0), (.05, .03), (-.05, .03))] for y, z in ((-.85, 0), (.75, 0), (.95, .05), (1.05, .13))], "accent")
        m.limb((s * .42, .62, .78), (s * .5, -.45, .42), .018, .014, "steel", 5)
    return m


def bike():
    m = Model()
    for y in (.55, -.5):
        m.grid([[(w, y + r * math.cos(a), .34 + r * math.sin(a)) for w, r in ((-.02, .3), (.02, .3), (.02, .345), (-.02, .345))] for a in np.linspace(0, 2 * math.pi, 17)], "tyre", caps=False)
        for a in range(0, 180, 45): m.limb((0, y + .3 * math.cos(math.radians(a)), .34 + .3 * math.sin(math.radians(a))), (0, y - .3 * math.cos(math.radians(a)), .34 - .3 * math.sin(math.radians(a))), .006, .006, "steel", 4)
    for a, b in (((0, -.5, .34), (0, 0, .3)), ((0, 0, .3), (0, -.16, .82)), ((0, -.16, .8), (0, .38, .84)), ((0, 0, .3), (0, .38, .8)), ((0, -.5, .34), (0, -.14, .74)), ((0, .38, .92), (0, .55, .34))): m.limb(a, b, .024, .024, "accent", 6)
    m.limb((-.22, .44, .94), (.22, .44, .94), .02, .02, "dark", 5); m.box(0, -.18, .13, .26, .82, .87, "dark")
    person(m, 0, -.16, .92, .75, "jacket", [((-.11, .2, .74), (-.1, .04, .2)), ((.11, .2, .6), (.1, .06, .46))], [((-.25, .26, 1.12), (-.2, .42, .98)), ((.25, .26, 1.12), (.2, .42, .98))], None, "white")
    return m


def main():
    table = dimensions()
    models = {k: aircraft(table[k]) for k in ("dhc6", "atr72", "b737", "a320", "a330", "b787", "a350")}
    models |= dict(car=car(), bus=bus(), train=train(), ferry=ferry(), walk=walk(), ski=ski(), bike=bike())
    out = bytearray(b"TVC1" + bytes([len(models)]))
    for name, m in models.items():
        v, f = m.data()
        out += bytes([len(name)]) + name.encode() + struct.pack(">HH", len(v), len(f))
        for row in v: out += struct.pack(">hhhbbbB", *row)
        for t in f: out += struct.pack(">HHH", *t)
        print(f"{name:6} {len(v):5} vertices {len(f):5} triangles")
    target = pathlib.Path(sys.argv[1]) if len(sys.argv) > 1 else TARGET
    target.write_bytes(out)
    print(target.name, len(out), "bytes")


if __name__ == "__main__":
    main()
