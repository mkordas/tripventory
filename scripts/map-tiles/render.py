#!/usr/bin/env python3
"""Render our own map tiles for one region from an OpenStreetMap extract.

  extract:  go-pmtiles extract https://build.protomaps.com/<yyyymmdd>.pmtiles poland.pmtiles --bbox="$(render.py --print-box)" --maxzoom=13
  render:   python3 render.py poland.pmtiles out/

Writes out/<z>/<x>/<y>.png, 512 px for a 256 dp tile, plus out/manifest.json. Every tile that touches the
region's box exists. See README.md for the licence and how the tiles are published.
"""
import argparse
import hashlib
import json
import math
import multiprocessing
import pathlib
import time

# west, south, east, north. Must equal PolandTiles.COVERAGE in OfflineRegionSource.kt.
REGIONS = {"poland": (14.07, 48.95, 24.2, 54.9)}
ATTRIBUTION = "© OpenStreetMap contributors"
TILE = 512
META = 8  # tiles per block side; labels are placed once per block, so they never break at a tile edge
BUFFER = 256
WORLD = 20037508.342789244
FONTS = pathlib.Path(__file__).resolve().parents[2] / "composeApp/src/commonMain/composeResources/font"

LAND, WATER, PARK, WOOD, URBAN = "#1b2a38", "#0c1a2b", "#1c3134", "#1a2f33", "#213142"
CASING, MINOR, MEDIUM, MAJOR, MOTORWAY = "#15212d", "#2c3e50", "#35495d", "#43596f", "#5f7892"
RAIL, BORDER, REGION_BORDER = "#33434f", "#8ba0b5", "#3d5163"
TEXT, TEXT_QUIET, TEXT_WATER, HALO = "#dbe4ee", "#9fb0c2", "#6f93b8", "#14202c"

# name: (first zoom, filter, colour, width at first zoom, growth per level)
ROADS = {
    "minor": (12, "[kind] = 'minor_road'", MINOR, 0.5, 1.5),
    "medium": (10, "[kind_detail] = 'secondary' or [kind_detail] = 'tertiary'", MEDIUM, 0.5, 1.4),
    "major": (7, "[kind_detail] = 'primary' or [kind_detail] = 'trunk'", MAJOR, 0.4, 1.28),
    "motorway": (5, "[kind] = 'highway'", MOTORWAY, 0.5, 1.22),
}


# smallest population, first zoom, label size
TOWNS = ((1_000_000, 4, 14), (500_000, 4, 13.5), (250_000, 5, 13), (150_000, 6, 12.5), (100_000, 7, 12),
         (50_000, 8, 11.5), (20_000, 9, 11), (5_000, 10, 10.5), (1_000, 11, 10), (0, 12, 9.5))


def rule(symbolizers, where=None):
    return f"<Rule>{f'<Filter>{where}</Filter>' if where else ''}{symbolizers}</Rule>"


def line(colour, width, extra=""):
    return f'<LineSymbolizer stroke="{colour}" stroke-width="{width:.2f}" stroke-linejoin="round" stroke-linecap="round" {extra}/>'


def fill(colour, gamma=1.0):
    return f'<PolygonSymbolizer fill="{colour}" gamma="{gamma}"/>'


def label(field, size, colour, font="Inter Medium", extra=""):
    return (f'<TextSymbolizer face-name="{font}" size="{size}" fill="{colour}" halo-fill="{HALO}" halo-radius="1.4" '
            f'wrap-width="90" minimum-padding="4" {extra}>{field}</TextSymbolizer>')


def places(z):
    """Largest first: a placed label blocks smaller ones, so order decides which towns survive."""
    rules = [rule(label("[name]", 13, TEXT, "Inter Bold", 'text-transform="uppercase" character-spacing="1.5"'),
                  "[kind] = 'country'")] if z <= 6 else []
    above = None
    for population, first, size in TOWNS:
        if z >= first:
            grown = min(size + (z - first) * 0.7, 18)
            colour = TEXT if population >= 20_000 else TEXT_QUIET
            upper = f" and [population] < {above}" if above else ""
            rules.append(rule(label("[name]", f"{grown:.1f}", colour, "Inter Bold" if population >= 100_000 else "Inter Medium"),
                              f"[kind] = 'locality' and [population] >= {population}{upper}"))
        above = population
    if z >= 13:
        rules.append(rule(label("[name]", 10, TEXT_QUIET, extra='text-transform="uppercase" character-spacing="0.8"'),
                          "[kind] = 'neighbourhood' or [kind] = 'macrohood'"))
    return rules


def style_xml(source, z):
    """The whole map for one zoom level, bottom to top."""
    layers = []

    def add(name, layer, rules, attrs=""):
        if rules:
            body = "".join(rules).replace(" < ", " &lt; ").replace(" >= ", " &gt;= ")
            layers.append(f'<Style name="{name}" {attrs}>{body}</Style><Layer name="{name}" srs="epsg:3857" buffer-size="{BUFFER}">'
                          f'<StyleName>{name}</StyleName><Datasource><Parameter name="type">tiles</Parameter>'
                          f'<Parameter name="file">{source}</Parameter><Parameter name="layer">{layer}</Parameter></Datasource></Layer>')

    add("land", "earth", [rule(fill(LAND))])
    add("green", "landuse", [
        rule(fill(WOOD), "[kind] = 'forest' or [kind] = 'wood' or [kind] = 'national_park' or [kind] = 'nature_reserve'"),
        rule(fill(PARK), "[kind] = 'park' or [kind] = 'garden' or [kind] = 'cemetery'") if z >= 9 else "",
        rule(fill(URBAN), "[kind] = 'residential' or [kind] = 'industrial' or [kind] = 'aerodrome'") if z >= 9 else ""])
    add("water", "water", [rule(fill(WATER), "[mapnik::geometry_type] = polygon"),
                           rule(line(WATER, max(0.5, 0.5 * 1.3 ** (z - 8))), "[mapnik::geometry_type] = linestring") if z >= 8 else ""])
    if z >= 14:
        add("buildings", "buildings", [rule(fill("#26384a"))])
    if z >= 9:
        add("rail", "roads", [rule(line(RAIL, 0.5 + 0.12 * (z - 9)), "[kind] = 'rail'")])
    shown = {name: road for name, road in ROADS.items() if z >= road[0]}
    if z >= 9:  # casings under all roads, so crossings stay readable
        add("casing", "roads", [rule(line(CASING, w * g ** (z - first) + 1.2), where) for first, where, _, w, g in shown.values()])
    for name, (first, where, colour, width, growth) in shown.items():
        add(f"road-{name}", "roads", [rule(line(colour, width * growth ** (z - first)), where)])
    add("borders", "boundaries", [
        rule(line(BORDER, 1.1 if z < 8 else 1.6), "[kind] = 'country'"),
        rule(line(REGION_BORDER, 0.7, 'stroke-dasharray="4,3"'), "[kind] = 'region'") if z >= 6 else ""])
    # Mapnik places labels in layer order, so the most important come first.
    add("places", "places", places(z))
    if z >= 6:
        add("water-names", "water", [rule(label("[name]", 10.5, TEXT_WATER), "[mapnik::geometry_type] = point and [name] != ''")])
    if z >= 13:
        add("street-names", "roads", [rule(label("[name]", 9.5, TEXT_QUIET, extra='placement="line" spacing="260" max-char-angle-delta="25"'),
                                           "[name] != '' and [kind] != 'rail' and [kind] != 'path'")])
    return (f'<Map srs="epsg:3857" background-color="{WATER}" buffer-size="{BUFFER}">' + "".join(layers) + "</Map>")


def tile_range(box, z):
    """Inclusive tile columns and rows that touch the box."""
    n = 1 << z
    west, south, east, north = box

    def row(lat):
        return (1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * n
    return (int((west + 180) / 360 * n), int((east + 180) / 360 * n), int(row(north)), int(row(south)))


def blocks(box, first, last):
    for z in range(first, last + 1):
        x0, x1, y0, y1 = tile_range(box, z)
        for bx in range(x0 - x0 % META, x1 + 1, META):
            for by in range(y0 - y0 % META, y1 + 1, META):
                yield z, bx, by, (x0, x1, y0, y1)


_maps = {}


def render_block(job):
    import mapnik
    source, out, (z, bx, by, (x0, x1, y0, y1)) = job
    n = 1 << z
    side = min(META, n)
    if z not in _maps:
        if not _maps:
            mapnik.register_fonts(str(FONTS))
        _maps[z] = mapnik.Map(side * TILE, side * TILE)
        mapnik.load_map_from_string(_maps[z], style_xml(source, z))
    span = 2 * WORLD / n
    _maps[z].zoom_to_box(mapnik.Box2d(bx * span - WORLD, WORLD - (by + side) * span, (bx + side) * span - WORLD, WORLD - by * span))
    image = mapnik.Image(side * TILE, side * TILE)
    mapnik.render(_maps[z], image, 2.0)  # 2.0: sizes above are in dp, pixels are doubled
    count = size = 0
    for x in range(max(bx, x0), min(bx + side, x1 + 1)):
        for y in range(max(by, y0), min(by + side, y1 + 1)):
            data = image.view((x - bx) * TILE, (y - by) * TILE, TILE, TILE).to_string("png8:c=64:z=9")
            path = pathlib.Path(out, str(z), str(x), f"{y}.png")
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(data)
            count, size = count + 1, size + len(data)
    return z, count, size


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("source", type=pathlib.Path, nargs="?")
    parser.add_argument("out", type=pathlib.Path, nargs="?")
    parser.add_argument("--region", choices=REGIONS, default="poland")
    parser.add_argument("--min-zoom", type=int, default=3)
    parser.add_argument("--max-zoom", type=int, default=13)
    parser.add_argument("--box", type=lambda text: tuple(map(float, text.split(","))), help="smaller box, for trying a style")
    parser.add_argument("--print-box", action="store_true", help="print the region's box for the extract, then stop")
    args = parser.parse_args()
    if args.print_box:
        print(",".join(map(str, REGIONS[args.region])))
        return
    if not args.source or not args.out:
        parser.error("source and out are required")
    box = args.box or REGIONS[args.region]
    jobs = [(str(args.source.resolve()), str(args.out), block) for block in blocks(box, args.min_zoom, args.max_zoom)]
    totals, started = {}, time.time()
    with multiprocessing.Pool() as pool:
        for z, count, size in pool.imap_unordered(render_block, jobs):
            tiles, size_so_far = totals.get(z, (0, 0))
            totals[z] = (tiles + count, size_so_far + size)
    for z, (count, size) in sorted(totals.items()):
        print(f"z{z}: {count} tiles, {size / 1e6:.1f} MB, {size / count / 1000:.1f} KB each")
    print(f"{sum(c for c, _ in totals.values())} tiles, {sum(s for _, s in totals.values()) / 1e6:.0f} MB in {time.time() - started:.0f} s")
    args.out.joinpath("manifest.json").write_text(json.dumps({
        "region": args.region, "box": box, "minZoom": args.min_zoom, "maxZoom": args.max_zoom, "tilePixels": TILE,
        "attribution": ATTRIBUTION, "sourceSha256": hashlib.file_digest(args.source.open("rb"), "sha256").hexdigest(),
        "tiles": {z: {"count": count, "bytes": size} for z, (count, size) in sorted(totals.items())},
    }, indent=2) + "\n")


if __name__ == "__main__":
    main()
