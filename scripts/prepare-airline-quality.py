#!/usr/bin/env python3
"""Build/check vector-first carrier marks and source-qualified high-density fallback.
Only supported solid-fill paths are projected into common Compose vectors.
Unknown SVG semantics never get stripped or guessed. Original approvals stay immutable.
"""
import argparse
import hashlib
import math
import pathlib
import re
import runpy
import subprocess
import tempfile
import xml.etree.ElementTree as ET

P = runpy.run_path(str(pathlib.Path(__file__).with_name("prepare-airline-brand-rasters.py")))
CAT = P["RESOURCES"] / "files/catalogue"
META = P["META"]
INDEX = META / "airline-brand-quality.tsv"
RUNTIME_INDEX = CAT / "airline-artwork.tsv"
HEADER = ("mark_sha", "vector_sha256", "hd_sha256")
SVG = P["SVG"]
MAX_EDGE = 640
MAX_TOTAL = 8 * 1024 * 1024
# Exact airport-directory JPEGs with only 249px native long edge. Runtime never upscales.
NATIVE_LIMITS = {"42476497422489fc9d0a221129fa79f2966fb0b1", "e397a224eff5a7421855f2804bbd282abec19f8c"}
# Exact previously approved derivatives: nominal wordmarks are 3x-qualified.
# At higher density the renderer caps the physical ink to these bytes; no upscale.
# Regenerate from the pinned original and remove the exception when available.
DISPLAY_DENSITY_CAPS = {"6b8802236273dbc36ab2cf9169137fd8e62043b1": 412, "030f901e671c8e0c35c00a6761e3f8447a02b6a7": 410}
PATH = re.compile(r"[MmZzLlHhVvCcSsQqTtAa0-9eE+., \-]+")
NUM = re.compile(r"[+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:[eE][+-]?\d+)?")


def digest(data):
    return hashlib.sha256(data).hexdigest()


def approved_rows():
    return P["approvals"](P["source_rows"]()) + P["supplemental_rasters"](P["supplemental_rows"]())


def vector_data(raw, width, height, ink):
    """Conservative path-only projection, preserving order, inherited fills and fill rules."""
    P["svg_dimensions"](raw)
    root = ET.fromstring(raw)
    if set(root.attrib) - {"role", "viewBox", "fill", "fill-rule", "width", "height", "version", "aria-label"}:
        return None
    box = list(map(float, root.get("viewBox").replace(",", " ").split()))
    x, y, w, h = box
    if abs(w / h - width / height) > 0.02 * w / h:
        return None
    for name in ("width", "height"):
        value = root.get(name)
        if value is not None and not NUM.fullmatch(value):
            return None
    if root.get("width") and root.get("height"):
        if abs(float(root.get("width")) / float(root.get("height")) - w / h) > 0.0001:
            return None
    rows = []
    def visit(node, fill, rule):
        if node.tag in (SVG + "title", SVG + "desc") and not len(node):
            return True
        if node.tag in (SVG + "g", SVG + "path"):
            allowed = {"fill", "fill-rule", "d"} if node.tag.endswith("path") else {"fill", "fill-rule"}
            if set(node.attrib) - allowed:
                return False
            fill, rule = node.get("fill", fill), node.get("fill-rule", rule)
            if node.tag.endswith("path"):
                path = " ".join(node.get("d", "").split())
                color = fill.lower()
                if color == "none":
                    return not len(node)
                if color in ("black", "white"):
                    color = "#000000" if color == "black" else "#ffffff"
                if re.fullmatch(r"#[a-f0-9]{3}", color):
                    color = "#" + "".join(c * 2 for c in color[1:])
                if (len(node) or rule not in ("nonzero", "evenodd")
                        or not re.fullmatch(r"#[a-f0-9]{6}", color)
                        or not 0 < len(path) <= 32000 or not PATH.fullmatch(path)):
                    return False
                rows.append((color, rule, path))
                return True
            return all(visit(child, fill, rule) for child in node)
        return False
    if not all(visit(child, root.get("fill", "#000000"), root.get("fill-rule", "nonzero")) for child in root) or not rows:
        return None
    left, top, iw, ih = ink
    # A one-pixel transparent margin prevents a 160px antialias bound from clipping exact paths.
    l, t = max(0, left-1), max(0, top-1)
    r, b = min(width, left+iw+1), min(height, top+ih+1)
    values = ((r-l)*w/width, (b-t)*h/height, x+l*w/width, y+t*h/height)
    result = ("width\theight\tx\ty\n" + "\t".join(format(v, ".9g") for v in values) +
              "\nfill\tfill_rule\tpath\n" + "".join("\t".join(row)+"\n" for row in rows)).encode()
    return result if len(result) <= 512*1024 else None


# Source-keyed presentation is shared with Compose, not copied into code.
BADGE_HEADER = ("mark_sha", "width", "height", "padding", "format", "dark_bg", "light_bg", "matte_required")


def badge_overrides():
    rows = P["read_table"](META / "airline-badge-overrides.tsv", BADGE_HEADER)
    if len({r["mark_sha"] for r in rows}) != len(rows):
        raise ValueError("Duplicate reviewed badge")
    for row in rows:
        dims = [row[k] for k in ("width", "height", "padding")]
        if (not re.fullmatch(r"[0-9a-f]{40}", row["mark_sha"]) or row["format"] not in ("", "V", "R")
                or row["matte_required"] not in ("", "N", "L", "D")
                or any(row[k] and not re.fullmatch(r"[0-9A-F]{8}", row[k]) for k in ("dark_bg", "light_bg"))):
            raise ValueError("Invalid reviewed badge")
        if (any(dims) and (not all(dims) or not row["format"] or
                           not (40 <= float(dims[0]) <= 144 and 40 <= float(dims[1]) <= 56 and 4 <= float(dims[2]) <= 5))
                or not any(dims) and row["format"]):
            raise ValueError("Invalid reviewed badge geometry")
    return {r["mark_sha"]: r for r in rows}


def badge_geometry(ink, vector, override):
    _, _, w, h = ink
    aspect = w/h
    compact = vector and aspect < 1.8
    width = 48 if compact else 144 if aspect >= 12 else min(112, max(56, aspect*30+12)) if aspect >= 1.8 else 40
    if override.get("width") and override["format"] == ("V" if vector else "R"):
        return tuple(float(override[k]) for k in ("width", "height", "padding"))
    return width, 48 if compact else 40, 4 if compact else 5


def required_pixels(ink, sha=None):
    _, _, w, h = ink
    width, height, pad = badge_geometry(ink, False, badge_overrides().get(sha, {}) if sha else {})
    scale = min((width-2*pad)/w, (height-2*pad)/h)
    return max(w, h)*scale*4


RUNTIME_HEADER = tuple("mark_sha\tformat\tleft\ttop\twidth\theight\tdark_bg\tlight_bg\tshape\tbadge_width\tbadge_height\tpadding".split("\t"))
MATTE = {"N": "00000000", "L": "FFB8C2D0", "D": "FF202A3E"}


def runtime_projection():
    quality = P["read_table"](INDEX, HEADER)
    ink = {r["mark_sha"]: r for r in P["read_table"](META / P["INK_INDEX"], P["INK_HEADER"])}
    tones = {r["mark_sha"]: r for r in P["read_table"](META / P["TONE_INDEX"], P["TONE_HEADER"])}
    excluded = set((META / "airline-non-passenger-slugs.txt").read_text(encoding="utf-8").splitlines())
    active = {r["mark_sha"] for r in approved_rows() if r["slug"] not in excluded}
    overrides = badge_overrides()
    if not overrides.keys() <= active:
        raise ValueError("Stale reviewed badge override")
    rows = []
    for q in sorted(quality, key=lambda r: r["mark_sha"]):
        sha = q["mark_sha"]
        if sha not in active:
            continue
        i, tone, override = ink[sha], tones[sha], overrides.get(sha, {})
        fmt = "V" if q["vector_sha256"] else "H" if q["hd_sha256"] else "B"
        bounds = tuple(int(i[k]) for k in ("left", "top", "width", "height"))
        width, height, padding = badge_geometry(bounds, fmt == "V", override)
        def background(side):
            reviewed = override.get(side + "_bg")
            if reviewed and override.get("matte_required", "") in ("", tone[side]):
                return reviewed
            # Bright neutral on dark headers avoids muting dark brand ink.
            return "FFF1F3F7" if side == "dark" and tone[side] == "L" else MATTE[tone[side]]
        def number(value):
            return f"{value:.6f}".rstrip("0").rstrip(".")
        rows.append(dict(mark_sha=sha, format=fmt, left=i["left"], top=i["top"], width=i["width"], height=i["height"],
                         dark_bg=background("dark"), light_bg=background("light"), shape=tone["shape"],
                         badge_width=number(width), badge_height=number(height), padding=number(padding)))
    if {r["mark_sha"] for r in rows} != active or len(rows) != len(active):
        raise ValueError("Incomplete runtime artwork projection")
    return P["table"](RUNTIME_HEADER, rows)


def project_runtime():
    RUNTIME_INDEX.write_bytes(runtime_projection())


def raster_high(raw, workspace, svg):
    from PIL import Image, ImageOps
    import io
    if svg:
        w, h = P["svg_dimensions"](raw)
        source = workspace / "quality-source.svg"
        output = workspace / "quality-source.png"
        source.write_bytes(raw)
        subprocess.run(["inkscape", str(source), "--export-type=png", f"--export-filename={output}",
                        "--export-area-page", "--export-background-opacity=0",
                        "--export-width=640" if w >= h else "--export-height=640"],
                       check=True, timeout=60, stdout=subprocess.DEVNULL)
        raw = output.read_bytes()
    with Image.open(io.BytesIO(raw)) as opened:
        if opened.format not in ("PNG", "JPEG", "WEBP"):
            raise ValueError("Unsupported raster source")
        im = ImageOps.exif_transpose(opened).convert("RGBA")
    box = im.getchannel("A").getbbox()
    if box is None:
        raise ValueError("Empty artwork")
    im = im.crop(box)
    # Never enlarge native raster sources.
    im.thumbnail((MAX_EDGE, MAX_EDGE), Image.Resampling.LANCZOS)
    output = io.BytesIO()
    im.save(output, format="PNG", compress_level=9)
    data = output.getvalue()
    P["png_info"](data, max_edge=MAX_EDGE, require_full=False)
    return data


def compact_raster(data, base_ink, sha=None):
    """Smallest of lossless encoding or an aspect-preserving 4x display derivative.
    Keep the native source when already small; never enlarge, quantize or recolor.
    PNG encoding itself is lossless. Resolution reduction only removes oversampling.
    """
    import io
    from PIL import Image
    with Image.open(io.BytesIO(data)) as opened:
        image = opened.convert("RGBA")
    target = math.ceil(required_pixels(base_ink, sha)) + 2
    original = image.size
    if max(original) > target:
        image.thumbnail((target, target), Image.Resampling.LANCZOS)
    output = io.BytesIO()
    image.save(output, format="PNG", optimize=True, compress_level=9)
    candidate = output.getvalue()
    _, _, ink = P["png_info"](candidate, max_edge=MAX_EDGE, require_full=False)
    if max(ink[2:]) < required_pixels(base_ink, sha) - 1:
        return data
    with Image.open(io.BytesIO(candidate)) as decoded:
        if decoded.convert("RGBA").tobytes() != image.tobytes():
            raise ValueError("Lossy PNG encoding is not permitted")
    return candidate if len(candidate) < len(data) else data


def compact_runtime():
    """Only alter installed HD derivatives, never source approvals or archived originals."""
    check()
    rows = P["read_table"](INDEX, HEADER)
    changes = []
    for row in rows:
        sha = row["mark_sha"]
        path = CAT / "airline-hd" / (sha + ".png")
        if not path.exists() or sha in NATIVE_LIMITS:
            continue
        data = path.read_bytes()
        _, _, ink = P["png_info"](P["approved_asset"](CAT, "airline-marks", sha+".png").read_bytes())
        candidate = compact_raster(data, ink, sha)
        if candidate == data:
            continue
        old_w, old_h, _ = P["png_info"](data, max_edge=MAX_EDGE, require_full=False)
        new_w, new_h, _ = P["png_info"](candidate, max_edge=MAX_EDGE, require_full=False)
        changes.append(dict(mark_sha=sha, prior_sha256=digest(data), current_sha256=digest(candidate),
                            prior_pixels=f"{old_w}x{old_h}", current_pixels=f"{new_w}x{new_h}",
                            prior_bytes=str(len(data)), current_bytes=str(len(candidate))))
        path.write_bytes(candidate)
        row["hd_sha256"] = digest(candidate)
    INDEX.write_bytes(P["table"](HEADER, rows))
    if changes:
        evidence = META / "airline-raster-compaction.tsv"
        evidence.write_bytes(P["table"](("mark_sha", "prior_sha256", "current_sha256", "prior_pixels",
            "current_pixels", "prior_bytes", "current_bytes"), changes))
    check()
    print("COMPACT RESULT", len(changes), "optimized runtime HD PNGs;",
          sum(int(r["prior_bytes"]) - int(r["current_bytes"]) for r in changes), "bytes saved")


def prepare(checkout):
    payloads = P["verify_checkout"](checkout)
    sources = {r["upstream_blob"]: payloads[r["mark_path"]] for r in P["source_rows"]().values()}
    extra = {r["mark_sha"]: r for r in P["supplemental_rows"]()}
    # Fetch only supplemental originals with the exact previously approved source SHA-256.
    acquisition = runpy.run_path(str(pathlib.Path(__file__).with_name("import-airline-extra-marks.py")))
    vector_dir, hd_dir = CAT / "airline-vectors", CAT / "airline-hd"
    vector_dir.mkdir(exist_ok=True)
    hd_dir.mkdir(exist_ok=True)
    if any(vector_dir.iterdir()) or any(hd_dir.iterdir()):
        raise ValueError("Quality output directories must be empty; regenerate into a clean checkout")
    rows = []
    with tempfile.TemporaryDirectory() as tmp:
        workspace = pathlib.Path(tmp)
        for sha in sorted({r["mark_sha"] for r in approved_rows()}):
            data = P["approved_asset"](CAT, "airline-marks", sha+".png").read_bytes()
            width, height, ink = P["png_info"](data)
            raw = sources.get(sha)
            if raw is None:
                try:
                    record = extra[sha]
                    raw = acquisition["get"](record["source_url"])
                    if digest(raw) != record["source_sha256"]:
                        raise ValueError("Supplemental original changed since approval")
                except Exception as exc:
                    print(f"ORIGINAL UNAVAILABLE {sha}: {exc}")
                    raw = None
            is_svg = raw is not None and raw.lstrip().startswith((b"<", b"\xef\xbb\xbf<"))
            vector = None
            if is_svg:
                try:
                    vector = vector_data(raw, width, height, ink)
                except (ValueError, ET.ParseError):
                    vector = None
            high = None
            if raw is not None and required_pixels(ink, sha) > max(ink[2:]) + 0.1:
                try:
                    candidate = raster_high(raw, workspace, is_svg)
                    _, _, hi_ink = P["png_info"](candidate, max_edge=MAX_EDGE, require_full=False)
                    if max(hi_ink[2:]) > max(ink[2:]):
                        high = candidate
                except (ValueError, ET.ParseError, subprocess.SubprocessError) as exc:
                    print(f"HD UNAVAILABLE {sha}: {exc}")
            if vector:
                (vector_dir/(sha+".tsv")).write_bytes(vector)
            if high:
                (hd_dir/(sha+".png")).write_bytes(high)
            rows.append(dict(mark_sha=sha, vector_sha256=digest(vector) if vector else "",
                             hd_sha256=digest(high) if high else ""))
    INDEX.write_bytes(P["table"](HEADER, rows))
    project_runtime()
    check(checkout, enforce_density=False)
    print(f"QUALITY RESULT: {sum(bool(r['vector_sha256']) for r in rows)} vectors, {sum(bool(r['hd_sha256']) for r in rows)} HD fallbacks, {len(rows)} marks")


def repair_missing():
    """Recover the exact previously-approved Commons raster input, not an untrusted SVG.
    Only entries with insufficient base resolution and no vector/HD are candidates.
    """
    import csv
    rows = P["read_table"](INDEX, HEADER)
    extras = {r["mark_sha"]: r for r in P["supplemental_rows"]()}
    with (META/"coverage-follow-up.tsv").open(encoding="utf-8", newline="") as stream:
        candidates = {r["iata"]:r for r in csv.DictReader(stream, delimiter="\t")}
    acquisition = runpy.run_path(str(pathlib.Path(__file__).with_name("import-airline-extra-marks.py")))
    recovered = 0
    with tempfile.TemporaryDirectory() as tmp:
        workspace = pathlib.Path(tmp)
        for row in rows:
            sha = row["mark_sha"]
            if row["vector_sha256"] or row["hd_sha256"] or sha not in extras:
                continue
            _, _, ink = P["png_info"](P["approved_asset"](CAT, "airline-marks", sha+".png").read_bytes())
            if required_pixels(ink, sha) <= max(ink[2:]) + 0.1:
                continue
            record = extras[sha]
            try:
                raw, raster, _ = acquisition["source"](candidates[record["iata"]])
                if digest(raw) != record["source_sha256"] or digest(raster) != record["raster_input_sha256"]:
                    raise ValueError("Approved source or raster input has changed")
                data = raster_high(raster, workspace, False)
                _, _, hi_ink = P["png_info"](data, max_edge=MAX_EDGE, require_full=False)
                if max(hi_ink[2:]) < required_pixels(ink, sha) - 1:
                    raise ValueError("Original approved raster does not have enough physical pixels")
                target = CAT/"airline-hd"/(sha+".png")
                if target.exists():
                    raise ValueError("Unexpected existing HD asset")
                target.write_bytes(data)
                row["hd_sha256"] = digest(data)
                recovered += 1
                print(f"RECOVERED {record['name']} {max(hi_ink[2:])} px", flush=True)
            except Exception as exc:
                print(f"STILL MISSING {record['name']}: {exc}", flush=True)
    INDEX.write_bytes(P["table"](HEADER, rows))
    project_runtime()
    check()
    print(f"RECOVERED RESULT: {recovered} additional native-resolution raster inputs")


def check(checkout=None, enforce_density=True):
    rows = P["read_table"](INDEX, HEADER)
    expected = {r["mark_sha"] for r in approved_rows()}
    if {r["mark_sha"] for r in rows} != expected or len(rows) != len(expected):
        raise ValueError("Quality index must cover all approved marks")
    paths = {}
    total = 0
    native_limited = set()
    display_limited = set()
    for row in rows:
        sha = row["mark_sha"]
        _, _, base_ink = P["png_info"](P["approved_asset"](CAT, "airline-marks", sha+".png").read_bytes())
        available = max(base_ink[2:])
        for field, directory, ext in (("vector_sha256", "airline-vectors", ".tsv"), ("hd_sha256", "airline-hd", ".png")):
            if not row[field]:
                continue
            path = (P["approved_asset"](CAT, directory, sha+ext) if ext == ".png" else P["approved_asset"](CAT, directory, sha+ext))
            data = path.read_bytes()
            if digest(data) != row[field] or len(data) > 512*1024:
                raise ValueError(f"Unapproved quality asset: {path}")
            if ext == ".png":
                _, _, hi_ink = P["png_info"](data, max_edge=MAX_EDGE, require_full=False)
                available = max(hi_ink[2:])
            paths[path] = True
            total += len(data)
        if enforce_density and not row["vector_sha256"] and available < required_pixels(base_ink, sha) - 1:
            if sha in DISPLAY_DENSITY_CAPS and row["hd_sha256"] and available == DISPLAY_DENSITY_CAPS[sha]:
                if available < required_pixels(base_ink, sha) * 0.75 - 1:
                    raise ValueError("Unqualified 3x reviewed display source: " + sha)
                display_limited.add(sha)
            elif sha in NATIVE_LIMITS and row["hd_sha256"] and available == 249:
                native_limited.add(sha)
            else:
                raise ValueError("Unqualified 4x raster source: " + sha)
    if enforce_density and native_limited != NATIVE_LIMITS:
        raise ValueError("Review native-resolution exceptions after source changes")
    if enforce_density and display_limited != DISPLAY_DENSITY_CAPS.keys():
        raise ValueError("Review source-capped display exceptions after source changes")
    for folder in ("airline-vectors", "airline-hd"):
        actual = {p.name for p in (CAT/folder).glob("*")}
        archived = {p.name for p in (P["ARCHIVE"]/folder).glob("*")}
        if actual & archived or actual | archived != {p.name for p in paths if p.parent.name == folder}:
            raise ValueError("Unexpected quality files")
    # Exactly one primary representation per mark in the application. Archive is developer-only.
    runtime = {"airline-marks": set(), "airline-hd": set(), "airline-vectors": set()}
    excluded = set((META / "airline-non-passenger-slugs.txt").read_text(encoding="utf-8").splitlines())
    approved = approved_rows()
    if not excluded <= {r["slug"] for r in approved}:
        raise ValueError("Unknown passenger artwork exclusion")
    passenger_shas = {r["mark_sha"] for r in approved if r["slug"] not in excluded}
    if not badge_overrides().keys() <= passenger_shas:
        raise ValueError("Stale reviewed badge override")
    for row in rows:
        sha = row["mark_sha"]
        if sha not in passenger_shas:
            continue
        folder, ext = ("airline-vectors", ".tsv") if row["vector_sha256"] else ("airline-hd", ".png") if row["hd_sha256"] else ("airline-marks", ".png")
        runtime[folder].add(sha+ext)
    for folder, expected_names in runtime.items():
        if {p.name for p in (CAT/folder).glob("*")} != expected_names:
            raise ValueError("Noncompact primary artwork pack: "+folder)
    runtime_bytes = sum((CAT/folder/name).stat().st_size for folder,names in runtime.items() for name in names)
    if runtime_bytes > 3 * 1024 * 1024:
        raise ValueError("Passenger artwork exceeds 3 MiB raw budget")
    if RUNTIME_INDEX.read_bytes() != runtime_projection():
        raise ValueError("Runtime artwork manifest differs; run --project-runtime")
    print(f"Passenger runtime artwork: {len(passenger_shas)} unique marks, {runtime_bytes} bytes")
    if total > MAX_TOTAL:
        raise ValueError("Quality pack exceeds 8 MiB")
    if checkout:
        payloads = P["verify_checkout"](checkout)
        sources = {r["upstream_blob"]: payloads[r["mark_path"]] for r in P["source_rows"]().values()}
        for row in rows:
            sha = row["mark_sha"]
            if sha not in sources:
                continue
            width,height,ink = P["png_info"](P["approved_asset"](CAT, "airline-marks", sha+".png").read_bytes())
            try:
                vector = vector_data(sources[sha],width,height,ink)
            except (ValueError,ET.ParseError):
                vector = None
            if (digest(vector) if vector else "") != row["vector_sha256"]:
                raise ValueError("Pinned vector projection drift: "+sha)
    print(f"Verified quality index: {len(rows)} marks, {total} additional bytes")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--prepare", type=pathlib.Path)
    parser.add_argument("--check", action="store_true")
    parser.add_argument("--repair-missing", action="store_true")
    parser.add_argument("--compact-runtime", action="store_true")
    parser.add_argument("--checkout", type=pathlib.Path)
    parser.add_argument("--project-runtime", action="store_true")
    args = parser.parse_args()
    if args.prepare:
        prepare(args.prepare)
    elif args.repair_missing:
        repair_missing()
    elif args.compact_runtime:
        compact_runtime()
    elif args.project_runtime:
        project_runtime()
    elif args.check:
        check(args.checkout)
    else:
        parser.error("Choose --prepare, --repair-missing, --compact-runtime or --check")


if __name__ == "__main__":
    main()
