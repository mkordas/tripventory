#!/usr/bin/env python3
"""Offline review and promotion of pinned Soaring Symbols marks; never fetches at runtime."""
import argparse
import csv
import datetime
import hashlib
from functools import lru_cache
import os
import pathlib
import re
import runpy
import shutil
import struct
import subprocess
import tempfile
import xml.etree.ElementTree as ET
import zlib

ROOT = pathlib.Path(__file__).resolve().parents[1]
META = ROOT / "catalogue-art/airlines"
RESOURCES = ROOT / "composeApp/src/commonMain/composeResources"
CATALOGUE = META / "soaring-catalogue.tsv"
APPROVALS = META / "airline-mark-approvals.tsv"
PREVIEW = ROOT / "build/airline-brand-preview"
IMPORTER = ROOT / "scripts/import-airline-brand-icons.py"
RASTER_INDEX = "airline-brand-rasters.tsv"
INK_INDEX = "airline-brand-ink.tsv"
INK_HEADER = ("mark_sha", "left", "top", "width", "height")
RASTER_HEADER = ("slug", "mark_sha", "valid_from", "valid_through")
APPROVAL_HEADER = (*RASTER_HEADER, "png_sha256", "renderer", "reviewed_on",
                   "reviewer", "rights_evidence", "scope")
REVIEW_SCOPE = "APP_DISPLAY_OFFLINE_PUBLIC_REPO"
SVG = "{http://www.w3.org/2000/svg}"
PNG = b"\x89PNG\r\n\x1a\n"
MAX_PACK_BYTES = 4 * 1024 * 1024
ARCHIVE = META / "archive"


def approved_asset(catalogue, folder, filename):
    runtime = catalogue / folder / filename
    archived = ARCHIVE / folder / filename
    if runtime.exists() and archived.exists():
        raise ValueError(f"Duplicated runtime/archive artwork: {filename}")
    return runtime if runtime.exists() else archived


def approved_asset_names(catalogue, folder):
    runtime = {p.name for p in (catalogue / folder).glob("*")}
    archive = {p.name for p in (ARCHIVE / folder).glob("*")}
    if runtime & archive:
        raise ValueError(f"Duplicated runtime/archive artwork in {folder}")
    return runtime | archive
PILOT_HEADER = ("slug", "upstream_blob", "reviewed_on", "reviewer", "rights_evidence", "scope")


def read_table(path, header):
    with path.open(encoding="utf-8", newline="") as stream:
        reader = csv.DictReader(stream, delimiter="\t")
        if tuple(reader.fieldnames or ()) != header:
            raise ValueError(f"Unexpected columns: {path}")
        rows = list(reader)
    if any(None in row or any(v is None or any(c in v for c in "\t\r\n") for v in row.values()) for row in rows):
        raise ValueError(f"Malformed row: {path}")
    return rows


def table(header, rows):
    return ("\t".join(header) + "\n" +
            "".join("\t".join(str(row[key]) for key in header) + "\n" for row in rows)).encode()


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def date(value):
    parsed = datetime.date.fromisoformat(value)
    if parsed.isoformat() != value or not 1900 <= parsed.year <= 2200:
        raise ValueError(f"Invalid date {value}")
    return parsed


def source_rows():
    with CATALOGUE.open(encoding="utf-8", newline="") as stream:
        rows = list(csv.DictReader(stream, delimiter="\t"))
    by_slug = {row["slug"]: row for row in rows}
    if len(rows) != 233 or len(by_slug) != len(rows):
        raise ValueError("Incomplete or duplicate upstream inventory")
    for row in rows:
        owner = row["mark_path"].split("/")[1]
        start = max(int(row["brand_since"] or 0), int(by_slug[owner]["brand_since"] or 0))
        row["brand_since"] = str(start or "")
    return by_slug


def validate_approval(row, sources):
    source = sources.get(row["slug"])
    if source is None or row["mark_sha"] != source["upstream_blob"]:
        raise ValueError(f"Unmatched source identity: {row['slug']}")
    start = date(row["valid_from"])
    end = date(row["valid_through"]) if row["valid_through"] else None
    reviewed = date(row["reviewed_on"])
    if ((end and end < start) or reviewed > datetime.date.today()
            or (source["founded"] and start.year < int(source["founded"]))
            or (source["brand_since"] and start.year < int(source["brand_since"]))
            or (source["ceased"] and (end is None or end.year > int(source["ceased"])))):
        raise ValueError(f"Invalid approval interval: {row['slug']}")
    if (not re.fullmatch(r"[0-9a-f]{64}", row["png_sha256"])
            or not row["renderer"].startswith("Inkscape ")
            or not row["reviewer"].strip() or not row["rights_evidence"].startswith("https://")
            or row["scope"] != REVIEW_SCOPE):
        raise ValueError(f"Missing exact artwork/redistribution approval: {row['slug']}")
    return row


def approvals(sources):
    rows = read_table(APPROVALS, APPROVAL_HEADER)
    if len({r["slug"] for r in rows}) != len(rows):
        raise ValueError("Duplicate approved identity")
    return sorted((validate_approval(row, sources) for row in rows), key=lambda r: r["slug"])


def svg_dimensions(raw):
    """Pinned source is still untrusted XML: no scripts, external references, fonts or embedded files."""
    if len(raw) > 1024 * 1024 or re.search(br"<!\s*(DOCTYPE|ENTITY)|<\?xml-stylesheet", raw, re.I):
        raise ValueError("Oversized SVG or forbidden declaration")
    root = ET.fromstring(raw)
    if root.tag != SVG + "svg":
        raise ValueError("Not an SVG")
    allowed = {
        "svg", "title", "desc", "metadata", "path", "g", "defs", "linearGradient", "radialGradient",
        "stop", "clipPath", "mask", "rect", "circle", "ellipse", "line", "polygon",
        "polyline", "use", "symbol", "style", "pattern",
    }
    for node in root.iter():
        if not node.tag.startswith(SVG) or node.tag[len(SVG):] not in allowed:
            raise ValueError(f"Unsupported SVG element: {node.tag}")
        values = list(node.attrib.values())
        if node.tag == SVG + "style":
            values.append(node.text or "")
        for key, value in node.attrib.items():
            local = key.rsplit("}", 1)[-1].lower()
            if local.startswith("on") or local == "base" or (local in ("href", "src") and not value.startswith("#")):
                raise ValueError("Active or external SVG reference")
        for value in values:
            if re.search(r"@import|@font-face|javascript:|data:|\\", value, re.I):
                raise ValueError("Unsafe SVG reference")
            for url in re.findall(r"url\s*\(\s*([^)]*?)\s*\)", value, re.I):
                if not url.strip("'\"").startswith("#"):
                    raise ValueError("External SVG paint reference")
    box = root.get("viewBox", "").replace(",", " ").split()
    if len(box) != 4:
        raise ValueError("Missing or unsupported SVG viewBox")
    _, _, width, height = map(float, box)
    if not (0 < width <= 100000 and 0 < height <= 100000):
        raise ValueError("Invalid SVG dimensions")
    return width, height



# Header colors from TripventoryTheme, then muted light and dark brand mattes.
TONE_PALETTE = ((17, 24, 39), (250, 250, 253), (184, 194, 208), (32, 42, 62))
TONE_INDEX = "airline-brand-tone.tsv"
TONE_HEADER = ("mark_sha", "dark", "light", "shape")
# Exact official AirAsia X circular lockup arrives as an opaque square photo.
# Clip only this verified circle's exterior corners in the UI, never chroma-key white artwork.
CIRCULAR_SOURCES = {"2a76f70a35af8ef5417bf02a93f0b25c465f4e7b"}


def srgb_linear(channel):
    value = channel / 255
    return value / 12.92 if value <= 0.04045 else ((value + 0.055) / 1.055) ** 2.4


LINEAR_RGB = tuple(srgb_linear(i) for i in range(256))


def luminance(r, g, b):
    return 0.2126 * LINEAR_RGB[r] + 0.7152 * LINEAR_RGB[g] + 0.0722 * LINEAR_RGB[b]


TONE_LUMINANCES = tuple(luminance(*color) for color in TONE_PALETTE)



@lru_cache(maxsize=16384)
def visible_on_backdrops(r, g, b, alpha):
    """Compare the composited ink, not the uncomposited RGB of a translucent pixel."""
    result = []
    for color, backdrop in zip(TONE_PALETTE, TONE_LUMINANCES):
        composed = tuple((channel * alpha + bg * (255-alpha) + 127)//255
                         for channel, bg in zip((r, g, b), color))
        value = luminance(*composed)
        result.append((max(value, backdrop)+0.05)/(min(value, backdrop)+0.05) >= 2.5)
    return tuple(result)


def tone_scores(mass, visible, group_mass, groups):
    overall = [count / mass for count in visible]
    # A meaningful minority color must not vanish just because the dominant color is legible.
    worst = [min((groups[key][i]/value for key, value in group_mass.items()
                  if value >= mass*0.05), default=1.0) for i in range(4)]
    scores = [0.8*overall[i]+0.2*worst[i] for i in range(4)]
    best = 2 if scores[2] >= scores[3] else 3
    return tuple("N" if (overall[i] >= 0.80 and worst[i] >= 0.60) or scores[best]-scores[i] < 0.12
                 else "L" if best == 2 else "D" for i in (0,1))


def logo_tone(raw, width, height):
    """Select a matte only when core ink loses contrast against the real header surface."""
    stride = 1 + width * 4
    previous = bytearray(width * 4)
    core = [0] * 4
    all_ink = [0] * 4
    core_mass = all_mass = 0
    core_group_mass, all_group_mass = {}, {}
    core_groups, all_groups = {}, {}
    opaque = True
    for y in range(height):
        start = y * stride
        method = raw[start]
        current = bytearray(raw[start + 1:start + stride])
        if method:
            for i in range(len(current)):
                left = current[i - 4] if i >= 4 else 0
                above = previous[i]
                upper_left = previous[i - 4] if i >= 4 else 0
                if method == 4:
                    estimate = left + above - upper_left
                    a, b, c = abs(estimate - left), abs(estimate - above), abs(estimate - upper_left)
                    predict = left if a <= b and a <= c else above if b <= c else upper_left
                elif method == 1:
                    predict = left
                elif method == 2:
                    predict = above
                elif method == 3:
                    predict = (left + above) // 2
                else:
                    raise ValueError("Unsupported PNG scanline")
                current[i] = (current[i] + predict) & 255
        previous = current
        for i in range(0, len(current), 4):
            r, g, b, alpha = current[i:i + 4]
            opaque &= alpha == 255
            if not alpha:
                continue
            group = (r // 64, g // 64, b // 64)
            visible = visible_on_backdrops(r, g, b, alpha)
            all_mass += alpha
            all_group_mass[group] = all_group_mass.get(group, 0) + alpha
            all_group = all_groups.setdefault(group, [0] * 4)
            if alpha >= 160:
                core_mass += alpha
                core_group_mass[group] = core_group_mass.get(group, 0) + alpha
                core_group = core_groups.setdefault(group, [0] * 4)
            for j, is_visible in enumerate(visible):
                if is_visible:
                    all_ink[j] += alpha
                    all_group[j] += alpha
                    if alpha >= 160:
                        core[j] += alpha
                        core_group[j] += alpha
    if opaque:
        return ("N", "N")
    mass, visible = (core_mass, core) if core_mass else (all_mass, all_ink)
    if not mass:
        raise ValueError("Fully transparent mark")
    group_mass, groups = (core_group_mass, core_groups) if core_mass else (all_group_mass, all_groups)
    return tone_scores(mass, visible, group_mass, groups)


def reviewed_dark_overrides():
    rows = read_table(META / "airline-dark-contrast-review.tsv", ("mark_sha", "dark", "reason", "evidence"))
    if len({r["mark_sha"] for r in rows}) != len(rows) or any(
        not re.fullmatch(r"[0-9a-f]{40}", r["mark_sha"]) or r["dark"] != "L"
        or not r["reason"] or not r["evidence"].startswith("https://github.com/mkordas/tripventory/")
        for r in rows
    ):
        raise ValueError("Invalid reviewed dark contrast override")
    return {r["mark_sha"]: r["dark"] for r in rows}


def tone_table(tones):
    overrides = reviewed_dark_overrides()
    return table(TONE_HEADER, [dict(zip(TONE_HEADER, (sha, overrides.get(sha, tone[0]), tone[1],
        "circle" if sha in CIRCULAR_SOURCES else "original"))) for sha, tone in sorted(tones.items())])


def png_info(data, include_tone=False, max_edge=160, require_full=True):
    if len(data) < 33 or not data.startswith(PNG) or data[12:16] != b"IHDR":
        raise ValueError("Not a PNG")
    width, height, depth, colour, compression, filtering, interlace = struct.unpack(">IIBBBBB", data[16:29])
    if not (0 < width <= max_edge and 0 < height <= max_edge and (not require_full or max(width, height) == max_edge)
            and len(data) <= 512 * 1024 and (depth, colour, compression, filtering, interlace) == (8, 6, 0, 0, 0)):
        raise ValueError("Unexpected PNG size or non-RGBA format")
    offset, idat, ended = 8, [], False
    while offset + 12 <= len(data):
        length = struct.unpack(">I", data[offset:offset + 4])[0]
        end = offset + 12 + length
        if end > len(data):
            raise ValueError("Truncated PNG chunk")
        kind = data[offset + 4:offset + 8]
        payload = data[offset + 8:end - 4]
        crc = struct.unpack(">I", data[end - 4:end])[0]
        if zlib.crc32(kind + payload) != crc:
            raise ValueError("Corrupt PNG chunk")
        if kind == b"IDAT":
            idat.append(payload)
        if kind == b"IEND":
            ended = length == 0 and end == len(data)
            break
        offset = end
    if not ended or not idat:
        raise ValueError("Incomplete PNG")
    stride = 1 + width * 4
    decoder = zlib.decompressobj()
    raw = decoder.decompress(b"".join(idat), stride * height + 1)
    if len(raw) != stride * height or not decoder.eof or decoder.unused_data or decoder.unconsumed_tail:
        raise ValueError("Invalid PNG pixel stream")
    # Recover only the alpha channel; an empty/fully transparent conversion is not a logo.
    previous = [0] * width
    left_bound, top_bound, right_bound, bottom_bound = width, height, -1, -1
    for y in range(height):
        row = raw[y * stride:(y + 1) * stride]
        method = row[0]
        if method > 4:
            raise ValueError("Unsupported PNG scanline")
        current = []
        for x in range(width):
            left = current[x - 1] if x else 0
            above = previous[x]
            upper_left = previous[x - 1] if x else 0
            if method == 4:
                estimate = left + above - upper_left
                distances = (abs(estimate - left), abs(estimate - above), abs(estimate - upper_left))
                predict = (left, above, upper_left)[distances.index(min(distances))]
            else:
                predict = (0, left, above, (left + above) // 2)[method]
            alpha = (row[4 + 4 * x] + predict) & 255
            current.append(alpha)
            if alpha:
                left_bound = min(left_bound, x)
                right_bound = max(right_bound, x)
                top_bound = min(top_bound, y)
                bottom_bound = max(bottom_bound, y)
        previous = current
    if right_bound < left_bound or bottom_bound < top_bound:
        raise ValueError("Fully transparent PNG")
    result = (width, height, (left_bound, top_bound, right_bound - left_bound + 1, bottom_bound - top_bound + 1))
    return (*result, logo_tone(raw, width, height)) if include_tone else result


def png_dimensions(data):
    return png_info(data)[:2]


def ink_table(bounds):
    return table(INK_HEADER, [dict(zip(INK_HEADER, (sha, *ink))) for sha, ink in sorted(bounds.items())])


def render(raw, output, inkscape, workspace):
    width, height = svg_dimensions(raw)
    svg = workspace / "source.svg"
    svg.write_bytes(raw)
    dimension = "--export-width=160" if width >= height else "--export-height=160"
    subprocess.run([inkscape, str(svg), "--export-type=png", f"--export-filename={output}",
                    "--export-area-page", "--export-background-opacity=0", dimension], check=True, timeout=60, cwd=workspace,
                   env={**os.environ, "LC_ALL": "C", "SOURCE_DATE_EPOCH": "0"},
                   stdout=subprocess.DEVNULL)
    data = output.read_bytes()
    png_dimensions(data)
    return data


def verify_checkout(checkout):
    helpers = runpy.run_path(str(IMPORTER))
    pin = helpers["PIN"]
    revision = subprocess.check_output(["git", "-C", str(checkout), "rev-parse", "HEAD"], text=True).strip()
    if revision != pin:
        raise ValueError(f"Expected {pin}; got {revision}")
    generated, payloads = helpers["read_catalogue"](checkout)
    if generated != CATALOGUE.read_bytes():
        raise ValueError("Pinned catalogue drift")
    return payloads


def prepare(checkout, output, inkscape, preview):
    if output.exists():
        raise ValueError(f"Remove previous generated directory first: {output}")
    sources = source_rows()
    approved = approvals(sources)
    payloads = verify_checkout(checkout)
    renderer = subprocess.check_output([inkscape, "--version"], text=True).strip()
    if not renderer.startswith("Inkscape "):
        raise ValueError("Unsupported renderer")
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output.parent) as tmp:
        tmp = pathlib.Path(tmp)
        stage = tmp / "result"
        stage.mkdir()
        # Copying the existing resources is local only; customDirectory replaces the default source-set directory.
        resources = stage / "composeResources"
        if preview:
            shutil.copytree(RESOURCES, resources)
        catalogue = resources / "files/catalogue"
        marks = catalogue / "airline-marks"
        if marks.exists():
            shutil.rmtree(marks)
        marks.mkdir(parents=True)
        if preview:
            selected = []
            with (META / "soaring-symbols.tsv").open(encoding="utf-8", newline="") as stream:
                pilot_year = {r["slug"]: int(r["first_year"]) for r in csv.DictReader(stream, delimiter="\t")}
            for source in sources.values():
                known = [int(source[key]) for key in ("founded", "brand_since") if source[key]]
                fallback = min(2026, int(source["ceased"])) if source["ceased"] else 2026
                start = max(1900, max(known or [fallback]), pilot_year.get(source["slug"], 1900))
                if source["ceased"] and start > int(source["ceased"]):
                    raise ValueError(f"Invalid preview identity bounds: {source['slug']}")
                selected.append(dict(slug=source["slug"], mark_sha=source["upstream_blob"],
                                     valid_from=f"{start:04d}-01-01",
                                     valid_through=f'{source["ceased"]}-12-31' if source["ceased"] else ""))
        else:
            selected = approved
        selected = sorted(selected, key=lambda row: row["slug"])
        rendered = {}
        bounds = {}
        tones = {}
        evidence = []
        for row in selected:
            source = sources[row["slug"]]
            mark_sha = row["mark_sha"]
            if mark_sha not in rendered:
                target = marks / (mark_sha + ".png")
                data = render(payloads[source["mark_path"]], target, inkscape, tmp)
                width, height, ink, tone = png_info(data, include_tone=True)
                tones[mark_sha] = tone
                rendered[mark_sha] = (sha256(data), width, height, len(data))
                bounds[mark_sha] = ink
            digest, width, height, size = rendered[mark_sha]
            if not preview and (row["png_sha256"] != digest or row["renderer"] != renderer):
                raise ValueError(f"Rendered artwork differs from approval: {row['slug']}")
            evidence.append(dict(slug=row["slug"], mark_sha=mark_sha, png_sha256=digest,
                                 renderer=renderer, width=width, height=height, bytes=size))
        if preview and (len(selected) != 233 or len(rendered) != 194):
            raise ValueError("Incomplete full preview pack")
        if sum(item[3] for item in rendered.values()) > MAX_PACK_BYTES:
            raise ValueError("Airline raster pack exceeds 4 MiB")
        # Supplemental bytes are separately source-qualified and never fetched by this importer.
        extras = supplemental_rows()
        for row in supplemental_rasters(extras):
            mark = row["mark_sha"]
            data = approved_asset(RESOURCES / "files/catalogue", "airline-marks", mark + ".png").read_bytes()
            if sha256(data) != row["png_sha256"] or mark in rendered:
                raise ValueError("Invalid supplemental mark or source-hash collision")
            _, _, ink, tone = png_info(data, include_tone=True)
            bounds[mark] = ink
            tones[mark] = tone
            (marks / (mark + ".png")).write_bytes(data)
        if sum(p.stat().st_size for p in marks.glob("*.png")) > MAX_PACK_BYTES:
            raise ValueError("Combined raster pack exceeds 4 MiB")
        (catalogue / RASTER_INDEX).write_bytes(table(RASTER_HEADER,
            sorted(selected + supplemental_rasters(extras), key=lambda r: r["slug"])))
        (catalogue / INK_INDEX).write_bytes(ink_table(bounds))
        (catalogue / TONE_INDEX).write_bytes(tone_table(tones))
        (catalogue / EXTRA_IDENTITIES).write_bytes(supplemental_identities(extras))
        (stage / "render-evidence.tsv").write_bytes(table(
            ("slug", "mark_sha", "png_sha256", "renderer", "width", "height", "bytes"), evidence))
        if preview:
            reference = runpy.run_path(str(ROOT / "scripts/prepare-airline-reference.py"))
            (catalogue / "airline-reference.tsv").write_bytes(reference["projection"](selected + supplemental_rasters(extras)))
            # Preview is intentionally not an approved pack; leave normal sources untouched.
            (stage / "PREVIEW_ONLY.txt").write_text("Not for release or redistribution.\n", encoding="utf-8")
        stage.rename(output)
    print(f"Prepared {len(selected)} identities, {len(rendered)} unique PNGs ({'preview only' if preview else 'approved'})")


EXTRA_APPROVALS = META / "airline-extra-approvals.tsv"
EXTRA_IDENTITIES = "airline-brand-extra-identities.tsv"
EXTRA_HEADER = ("slug", "name", "iata", "icao", "valid_from", "mark_sha",
                "source_sha256", "png_sha256", "raster_input_sha256", "source_page",
                "source_url", "source_revision", "license", "license_url", "author",
                "renderer", "approved_on", "owner_evidence", "scope")
IDENTITY_HEADER = ("slug", "name", "iata", "icao", "founded", "ceased", "brand_since", "mark_sha")


REMOTE_OWNER = "https://github.com/mkordas/tripventory/pull/239#issuecomment-7732618993"


def market_rows():
    rows = []
    for filename in ("polish-market.tsv", "remote-island-carriers.tsv"):
        with (META / filename).open(encoding="utf-8", newline="") as stream:
            rows.extend(r for r in csv.DictReader(stream, delimiter="\t") if r["icao"])
    if len({r["icao"] for r in rows}) != len(rows):
        raise ValueError("Duplicate ICAO across market registries")
    return rows


def supplemental_rows():
    rows = read_table(EXTRA_APPROVALS, EXTRA_HEADER)
    with (META / "coverage-follow-up.tsv").open(encoding="utf-8", newline="") as stream:
        candidates = {r["icao"]: r for r in csv.DictReader(stream, delimiter="\t")}
    sources = source_rows()
    market = {r["icao"]: r for r in market_rows()}
    slugs = set(sources)
    codes = {code for row in sources.values() for code in (row["iata"], row["icao"])}
    for row in rows:
        candidate = candidates.get(row["icao"])
        current = market.get(row["icao"])
        reused_4m = row["icao"] == "MGH" and row["iata"] == "4M" and current and current["active_from"] == "2022" and all(int(s["ceased"] or 9999) < 2022 for s in sources.values() if s["iata"] == "4M")
        if (candidate is None or candidate["iata"] != row["iata"] or candidate["name"] != row["name"]
                or candidate["status"] != "IMPORTED" or row["slug"] in slugs
                or not re.fullmatch(r"[a-z0-9-]+", row["slug"])
                or (row["iata"] and row["iata"] in codes and not reused_4m) or row["icao"] in codes
                or (row["iata"] and not re.fullmatch(r"[A-Z0-9]{2}", row["iata"])) or not re.fullmatch(r"[A-Z]{3}", row["icao"])):
            raise ValueError(f"Unmatched supplemental identity: {row['slug']}")
        slugs.add(row["slug"])
        codes.update((row["iata"], row["icao"]))
        if (not re.fullmatch(r"[0-9a-f]{40}", row["mark_sha"])
                or any(not re.fullmatch(r"[0-9a-f]{64}", row[k]) for k in
                       ("source_sha256", "png_sha256", "raster_input_sha256"))
                or date(row["approved_on"]) > datetime.date.today()
                or date(row["valid_from"]) > date(row["approved_on"])
                or row["scope"] != REVIEW_SCOPE
                or row["owner_evidence"] != (REMOTE_OWNER if current and current["scope"] == "REMOTE_PASSENGER" else "https://github.com/mkordas/tripventory/pull/239#issuecomment-7729933532" if current else "https://github.com/mkordas/tripventory/pull/239#issuecomment-7717993715")
                or not row["source_page"].startswith("https://")
                or not (current and current["asset_url"] and row["source_url"] == current["asset_url"] or row["source_url"].startswith(("https://upload.wikimedia.org/", "https://images.squarespace-cdn.com/", "https://apis.airportthai.co.th/",
                                                    "https://www.shanghaiairport.com/", "https://kos.cambodia-airports.aero/", "https://s.content4travel.com/")))
                or not row["source_revision"] or not row["license"] or not row["author"]
                or not row["renderer"].startswith("Pillow ")):
            raise ValueError(f"Missing exact supplemental approval: {row['slug']}")
        if row["license"].startswith("CC ") and not row["license_url"].startswith("https://creativecommons.org/"):
            raise ValueError("Missing Creative Commons licence URL")
    if {r["icao"] for r in rows} != {r["icao"] for r in candidates.values() if r["status"] == "IMPORTED"}:
        raise ValueError("Supplemental coverage status differs from approval ledger")
    return sorted(rows, key=lambda r: r["slug"])


def supplemental_identities(rows):
    market = {r["icao"]: r["active_from"] for r in market_rows()}
    return table(IDENTITY_HEADER, [dict(slug=r["slug"], name=r["name"], iata=r["iata"], icao=r["icao"],
                                       founded=market.get(r["icao"], ""), ceased="", brand_since=r["valid_from"][:4],
                                       mark_sha=r["mark_sha"]) for r in rows])


def supplemental_rasters(rows):
    return [dict(**{key: r[key] for key in ("slug", "mark_sha", "valid_from", "png_sha256")},
                 valid_through="") for r in rows]


def check_installed(release=False):
    sources = source_rows()
    extras = supplemental_rows()
    rows = sorted(approvals(sources) + supplemental_rasters(extras), key=lambda r: r["slug"])
    catalogue = RESOURCES / "files/catalogue"
    if extras:
        notices = ["Supplemental airline marks: referential flight identification only.",
                   "PNG derivatives: transparent-padding crop and proportional resize, no endorsement.", ""]
        for row in extras:
            notices += [row["name"] + " — " + row["author"], row["source_page"], row["license"],
                        row["license_url"] or "No third-party licence asserted", ""]
        credits = ("\n".join(notices) + "\n").encode()
        if (catalogue / "airline-extra-credits.txt").read_bytes() != credits or (META / "AIRLINE_EXTRA_CREDITS.txt").read_bytes() != credits:
            raise ValueError("Supplemental artwork credits differ from approvals")
    if (META / EXTRA_IDENTITIES).read_bytes() != supplemental_identities(extras):
        raise ValueError("Supplemental identity index differs from approvals")
    expected = table(RASTER_HEADER, rows)
    if (META / RASTER_INDEX).read_bytes() != expected:
        raise ValueError("Runtime raster index is not the approved projection")
    directory = catalogue / "airline-marks"
    expected_files = {r["mark_sha"] + ".png": r["png_sha256"] for r in rows}
    if any(expected_files[r["mark_sha"] + ".png"] != r["png_sha256"] for r in rows):
        raise ValueError("Shared source mark must have one approved output hash")
    actual = approved_asset_names(catalogue, "airline-marks")
    if actual != set(expected_files):
        raise ValueError("Unexpected or missing raster assets")
    total = 0
    bounds = {}
    tones = {}
    for filename, digest in expected_files.items():
        path = approved_asset(catalogue, "airline-marks", filename)
        data = path.read_bytes()
        _, _, ink, tone = png_info(data, include_tone=True)
        bounds[path.stem] = ink
        tones[path.stem] = tone
        total += len(data)
        if sha256(data) != digest:
            raise ValueError(f"Unapproved raster bytes: {path}")
    if total > MAX_PACK_BYTES:
        raise ValueError("Approved raster pack exceeds 4 MiB")
    if (META / INK_INDEX).read_bytes() != ink_table(bounds):
        raise ValueError("Airline visible-ink metadata differs from approved PNG bytes")
    if not reviewed_dark_overrides().keys() <= tones.keys():
        raise ValueError("Contrast override without approved mark")
    if (META / TONE_INDEX).read_bytes() != tone_table(tones):
        raise ValueError("Airline contrast metadata differs from approved PNG bytes")
    if release:
        # The existing draft vector pilot is separate from the full raster pack.
        with (META / "soaring-symbols.tsv").open(encoding="utf-8", newline="") as stream:
            pilots = {(r["slug"], r["upstream_blob"]) for r in csv.DictReader(stream, delimiter="\t")}
        reviews = read_table(META / "airline-pilot-approvals.tsv", PILOT_HEADER)
        approved_pilots = set()
        for row in reviews:
            key = row["slug"], row["upstream_blob"]
            if (key in approved_pilots or key not in pilots or date(row["reviewed_on"]) > datetime.date.today()
                    or not row["reviewer"].strip() or not row["rights_evidence"].startswith("https://")
                    or row["scope"] != REVIEW_SCOPE):
                raise ValueError("Invalid pilot approval")
            approved_pilots.add(key)
        if pilots != approved_pilots:
            raise ValueError(f"Release blocked: {len(pilots - approved_pilots)} pilot marks lack approval")
    runpy.run_path(str(ROOT / "scripts/prepare-airline-reference.py"))["check"]()
    print(f"Verified approved runtime pack: {len(rows)} identities, {len(expected_files)} PNGs")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    modes = parser.add_mutually_exclusive_group(required=True)
    modes.add_argument("--preview-all", type=pathlib.Path, metavar="CHECKOUT")
    modes.add_argument("--prepare-approved", type=pathlib.Path, metavar="CHECKOUT")
    modes.add_argument("--check", action="store_true")
    modes.add_argument("--check-release", action="store_true")
    parser.add_argument("--inkscape", default="inkscape")
    args = parser.parse_args()
    if args.check or args.check_release:
        check_installed(args.check_release)
    else:
        checkout = (args.preview_all or args.prepare_approved).resolve()
        output = PREVIEW if args.preview_all else ROOT / "build/airline-brand-approved"
        prepare(checkout, output, args.inkscape, args.preview_all is not None)


if __name__ == "__main__":
    main()
