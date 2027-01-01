"""Gives every river of the offline atlas its width from source to mouth, and four countries a finer network.

Usage: python3 -I scripts/atlas/build-rivers.py <folder with the originals>
Writes <folder>/rivers.npz for build-vectors.py. Runs by hand only, never in a build or CI.

Width follows the hydraulic geometry of Andreadis, Schumann and Pavelsky (2013): w = 7.2 * sqrt(Q), w in metres, Q in cubic metres
per second. Q is the natural mean discharge of RiverATLAS (WaterGAP). So the width is an estimate, not a survey.
Courses are those of Natural Earth. Where it is thin (Poland, United Kingdom, Italy, Germany) or has none for a river of the
collections, RiverATLAS adds them.
"""
import json
import math
import pathlib
import sys

import numpy as np
import pyogrio
import shapely
from scipy.ndimage import gaussian_filter1d, median_filter
from scipy.spatial import cKDTree

SRC = pathlib.Path(sys.argv[1])
WATER_SETS = pathlib.Path(__file__).resolve().parents[1] / "data/water-sets.json"
FINE = ("POL", "GBR", "ITA", "DEU")
LEAST_KM2 = 150
REGIONS = ("af", "ar", "as", "au", "eu", "gr", "na", "sa_north", "sa_south", "si")
ID, NEXT, LENGTH, AREA, FLOW = range(5)
NEAR = 0.035  # degrees between the same river in both sources
# Rivers of the collections without a course in Natural Earth: the growth of the flow at a confluence that ends the name, and a point
# on the river where the one of the catalogue lies at a confluence. Not here: Sumida, a canal that the height model does not know.
COURSES = {"guaviare": (1.45, None), "murrumbidgee": (1.45, None), "soca": (2.2, None), "tara-river": (1.45, None), "verdon": (1.45, None),
           "li-river": (1.45, None), "perfume-river": (1.45, None), "khwae-yai": (1.45, None), "iguazu-river": (1.45, (-54.44, -25.69)),
           "futaleufu": (1.45, None)}
BLUE, GREEN, EMERALD, TEA = 0, 1, 2, 6


def read(name):
    meta, _, geometry, columns = pyogrio.raw.read(f"/vsizip/{SRC / name}.zip", encoding="utf8")
    return shapely.make_valid(shapely.from_wkb(geometry)), {k.lower(): v for k, v in zip(meta["fields"], columns)}


def flat(points):
    """Degrees with equal steps east and north, on a cylinder that does not tear at the date line."""
    lon, lat = np.radians(points[:, 0]), np.radians(points[:, 1])
    return np.degrees(np.c_[np.cos(lat) * np.cos(lon), np.cos(lat) * np.sin(lon), np.sin(lat)])


def width_code(flow):
    """Half octaves of metres."""
    return np.rint(2 * np.log2(np.clip(7.2 * np.sqrt(np.maximum(flow, 0.01)), 4, 4000))).astype(int)


def rank_of(flow):
    """How close one must look, the same for both sources, so that no river loses its lower course."""
    return 6 if flow > 60 else 7 if flow > 20 else 8 if flow > 7 else 9 if flow > 3 else 10


def tapered(line, flow):
    """Cuts a course where its width changes. Yields (code, points)."""
    code = width_code(flow)
    start = 0
    for i in range(1, len(line)):
        if i == len(line) - 1 or code[i] != code[start]:
            yield int(code[start]), line[start:i + 1]
            start = i


class Network:
    def __init__(self, region):
        z = np.load(SRC / f"rivers-{region}.npz")
        self.rows, self.starts, self.points = z["rows"], z["starts"], z["points"].astype(float)
        index = {int(v): i for i, v in enumerate(self.rows[:, ID])}
        self.down = np.array([index.get(int(v), -1) for v in self.rows[:, NEXT]])
        self.main = np.full(len(self.rows), -1)  # the strongest reach upstream
        for i in np.argsort(self.rows[:, AREA]):
            if self.down[i] >= 0:
                self.main[self.down[i]] = i

    def line(self, i):
        return self.points[self.starts[i]:self.starts[i + 1]]

    def joined(self, chain):
        """One smooth course and its discharge at every point. Steps of the height model are rounded off, ends stay."""
        line = np.concatenate([self.line(i) for i in chain])
        flow = np.concatenate([np.full(self.starts[i + 1] - self.starts[i], self.rows[i, FLOW]) for i in chain])
        keep = np.r_[True, (np.abs(np.diff(line, axis=0)) > 1e-7).any(1)]
        line, flow = line[keep], flow[keep]
        way = np.r_[0, np.cumsum(np.hypot(*np.diff(line, axis=0).T))]
        if way[-1] < 0.02:
            return line, flow
        at = np.linspace(0, way[-1], max(4, int(way[-1] / 0.004)))
        smooth = np.c_[np.interp(at, way, line[:, 0]), np.interp(at, way, line[:, 1])]
        ends = smooth[[0, -1]].copy()
        smooth = gaussian_filter1d(smooth, 2.2, axis=0, mode="nearest")
        smooth[[0, -1]] = ends
        return smooth, gaussian_filter1d(np.interp(at, way, flow), 6, mode="nearest")


def measured(line, tree, flows):
    """Discharge along a Natural Earth course, or None where the other source has no river."""
    steps = np.hypot(*np.diff(line, axis=0).T)
    way = np.r_[0, np.cumsum(steps)]
    at = np.unique(np.r_[way, np.arange(0, way[-1], 0.04)])
    line = np.c_[np.interp(at, way, line[:, 0]), np.interp(at, way, line[:, 1])]
    found = tree.query_ball_point(flat(line), NEAR)
    flow = np.array([flows[f].max() if f else np.nan for f in found])
    good = ~np.isnan(flow)
    if good.mean() < 0.3:
        return line, None
    flow = np.exp(np.interp(at, at[good], np.log(np.maximum(flow[good], 0.01))))
    # A tributary must not take the width of the river it meets: near both ends the value from further inside counts.
    inside = min(0.12, way[-1] / 4)
    flow = np.interp(np.clip(at, inside, way[-1] - inside), at, flow)
    return line, np.exp(gaussian_filter1d(median_filter(np.log(flow), 9, mode="nearest"), 2, mode="nearest"))


def main():
    nets = {r: Network(r) for r in REGIONS}
    flows = np.concatenate([np.repeat(n.rows[:, FLOW], np.diff(n.starts)) for n in nets.values()])
    points = np.concatenate([n.points for n in nets.values()])
    strong = flows >= 1.5
    tree, flows = cKDTree(flat(points[strong])), flows[strong]

    height = np.load(SRC / "atlas-cache/height.npy", mmap_mode="r")

    def altitude(lon, lat):
        return float(height[min(int((90 - lat) * 60), 10799), min(int((lon + 180) * 60), 21599)])

    lands, f = read("ne_10m_admin_0_countries")
    fine = {c: lands[np.flatnonzero(f["adm0_a3"] == c)[0]] for c in FINE}
    for area in fine.values():
        shapely.prepare(area)

    def look(spot, source, area):
        """Rule of thumb for rivers nobody listed: peat brown in the Scottish Highlands, emerald out of high mountains, else green."""
        if spot[1] > 56 and shapely.contains_xy(fine["GBR"], *spot):
            return TEA
        return EMERALD if source > 1700 and area < 12000 else GREEN

    out = []  # rank, width code, colour, Wikidata identity, name, points

    def add(line, flow, rank, colour, identity, name):
        for code, part in tapered(line, flow):
            out.append((rank, code, colour, identity, name, part))

    known, unmeasured = [], 0
    for source in ("ne_10m_rivers_lake_centerlines", "ne_10m_rivers_europe", "ne_10m_rivers_north_america"):
        geometry, f = read(source)
        for i, g in enumerate(geometry):
            lake = f["featurecla"][i] == "Lake Centerline"
            rank = int(np.clip(float(f["scalerank"][i]), 0, 12))
            identity, name = (str(v) if v and str(v) not in ("None", "nan") else "" for v in (f["wikidataid"][i], f["name"][i]))
            for part in shapely.get_parts(g):
                line = shapely.get_coordinates(part)
                if len(line) < 2:
                    continue
                known.append(line)
                line, flow = measured(line, tree, flows)
                if flow is None:
                    unmeasured += 1
                    flow = np.full(len(line), max(0.4, 60 * 0.6 ** rank))
                middle = line[len(line) // 2]
                colour = -1
                if any(shapely.contains_xy(a, *middle) for a in fine.values()):
                    colour = look(middle, max(altitude(*line[0]), altitude(*line[-1])), 20000 if flow.max() > 150 else 0)
                    rank = min(rank, rank_of(flow.max()))
                add(line, flow, rank + (100 if lake else 0), colour, identity, name)
    print("Natural Earth", len(known), "courses,", unmeasured, "without a measured width")

    # The finer network of four countries.
    net = nets["eu"]
    middle = net.points[(net.starts[:-1] + net.starts[1:]) // 2]
    inside = np.zeros(len(net.rows), bool)
    for area in fine.values():
        inside |= shapely.contains_xy(area, middle[:, 0], middle[:, 1])
    wanted = inside & (net.rows[:, AREA] >= LEAST_KM2)
    for i in np.flatnonzero(wanted):  # no river ends at a border
        while (i := net.down[i]) >= 0 and not wanted[i]:
            wanted[i] = True
    dense = np.concatenate([np.c_[np.interp(a := np.arange(0, (w := np.r_[0, np.cumsum(np.hypot(*np.diff(p, axis=0).T))])[-1] + 0.004, 0.004), w, p[:, 0]), np.interp(a, w, p[:, 1])]
                            for p in known if -12 < p[0, 0] < 45 and 34 < p[0, 1] < 62])
    drawn = cKDTree(flat(dense))
    order = np.argsort(net.rows[:, AREA])
    source = np.zeros(len(net.rows))
    for i in order:
        source[i] = max(source[i], altitude(*net.line(i)[0]))
        if net.down[i] >= 0:
            source[net.down[i]] = max(source[net.down[i]], source[i])
    twin = np.zeros(len(net.rows), bool)
    for i in order[wanted[order]]:
        gaps = drawn.query(flat(net.line(i)), distance_upper_bound=0.12)[0]
        above = net.main[i]
        twin[i] = (gaps < NEAR).mean() > 0.7 or (above >= 0 and twin[above] and net.rows[above, AREA] > net.rows[i, AREA] * 0.5 and np.median(gaps) < 0.09)
    todo, added = wanted & ~twin, 0
    smooth = {}
    for i in order[::-1]:  # from the mouths upstream, so the larger river is there when a smaller one joins it
        if not todo[i] or (net.down[i] >= 0 and todo[net.down[i]] and net.main[net.down[i]] == i):
            continue
        chain = [i]
        while net.main[chain[-1]] >= 0 and todo[net.main[chain[-1]]]:
            chain.append(net.main[chain[-1]])
        line, flow = net.joined(chain[::-1])
        below = net.down[i]
        end = None
        if below >= 0 and below in smooth:
            end = smooth[below][np.argmin(np.hypot(*(smooth[below] - line[-1]).T))]
        elif below >= 0:
            gap, at = drawn.query(flat(line[-1:])[0], distance_upper_bound=0.12)
            end = dense[at] if np.isfinite(gap) else None
        if end is not None:
            # It flows into the larger river, and stops where it first touches it.
            line, flow = np.r_[line, [end]], np.r_[flow, flow[-1]]
        for c in chain:
            smooth[c] = line
        area = net.rows[i, AREA]
        add(line, flow, rank_of(flow.max()), look(line[len(line) // 2], source[i], area), "", "")
        added += 1
    print("finer network", added, "rivers")

    # Rivers of the collections that Natural Earth does not have.
    places = json.loads(WATER_SETS.read_text())["places"]
    for slug, (growth, spot) in COURSES.items():
        place = places[slug]
        here = flat(np.array([spot or (float(place["lon"]), float(place["lat"]))], float))[0]
        best = None
        for n in nets.values():
            near = np.flatnonzero(np.linalg.norm(flat(n.points) - here, axis=1) < 0.03)
            for i in np.unique(np.searchsorted(n.starts, near, side="right") - 1):
                if best is None or n.rows[i, FLOW] > best[0].rows[best[1], FLOW]:
                    best = (n, i)
        n, i = best
        chain = [i]
        while n.main[chain[0]] >= 0:
            chain.insert(0, n.main[chain[0]])
        while (d := n.down[chain[-1]]) >= 0 and n.main[d] == chain[-1] and n.rows[d, FLOW] < growth * n.rows[chain[-1], FLOW]:
            chain.append(d)
        line, flow = n.joined(chain)
        km = np.sum(np.hypot(np.diff(line[:, 0]) * math.cos(math.radians(line[0, 1])), np.diff(line[:, 1]))) * 111
        print("  ", slug, "course of", round(km), "km, catalogue", place.get("km"), "width at the mouth", round(7.2 * math.sqrt(flow[-1])), "m")
        add(line, flow, 7, -1, place["wikidata"], place["name"]["en"])

    np.savez(SRC / "rivers.npz", rank=[r[0] for r in out], code=[r[1] for r in out], colour=[r[2] for r in out], identity=[r[3] for r in out],
             name=[r[4] for r in out], starts=np.r_[0, np.cumsum([len(r[5]) for r in out])], points=np.concatenate([r[5] for r in out]))
    print(len(out), "pieces", sum(len(r[5]) for r in out), "points")
    for who in ("Amazonas", "Danube", "Vistula", "Thames", "Po", "Nile", "Rio Negro"):
        codes = [r[1] for r in out if r[4] == who]
        print("  ", who, "up to", round(2 ** (max(codes, default=0) / 2)), "m")


if __name__ == "__main__":
    main()
