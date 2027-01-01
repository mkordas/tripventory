#!/usr/bin/env python3
"""The look of our own map tiles, drawn with Mapnik from an OpenStreetMap extract. Used by pack.py."""
import pathlib

TILE = 512
META = 8  # tiles per block side; labels are placed once per block, so they never break at a tile edge
BUFFER = 256
# A sixth of the size of a 64-colour PNG. Below 50, thin roads start to break up.
FORMAT = "webp:quality=50:method=6:alpha=0"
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


_maps = {}


def require_decodable_tile(data):
    """Actually decode the compressed pixels, not just the RIFF/frame header."""
    import mapnik
    try:
        image = mapnik.Image.from_string(data)
    except RuntimeError as error:
        raise ValueError("Unreadable WebP image") from error
    if (image.width(), image.height()) != (TILE, TILE):
        raise ValueError("Unreadable WebP image")


def render_block(job):
    """Draws the wanted (x, y) tiles of one block. Returns {(z, x, y): webp}."""
    import mapnik
    source, z, bx, by, wanted = job
    n = 1 << z
    side = min(META, n)
    if (source, z) not in _maps:
        if not _maps:
            mapnik.register_fonts(str(FONTS))
        _maps[source, z] = mapnik.Map(side * TILE, side * TILE)
        mapnik.load_map_from_string(_maps[source, z], style_xml(source, z))
    area = _maps[source, z]
    span = 2 * WORLD / n
    area.zoom_to_box(mapnik.Box2d(bx * span - WORLD, WORLD - (by + side) * span, (bx + side) * span - WORLD, WORLD - by * span))
    image = mapnik.Image(side * TILE, side * TILE)
    mapnik.render(area, image, 2.0)  # 2.0: sizes above are in dp, pixels are doubled
    images = {(z, x, y): image.view((x - bx) * TILE, (y - by) * TILE, TILE, TILE).to_string(FORMAT) for x, y in wanted}
    for data in images.values():
        require_decodable_tile(data)
    return images
