#!/usr/bin/env python3
"""Build small, licensed native-script fonts for the checked-in Country Profile corpus.

Run locally with fontTools 4.61.1 and the pinned Noto source files (see manifest).
No network, no runtime dependency. Regenerate on changes to endonyms, script
specimens or native phrases; verify the exact corpus and layout shaping.
"""
import argparse
import collections
import csv
import hashlib
import json
from pathlib import Path
import unicodedata

ROOT = Path(__file__).resolve().parents[2]
DATA = ROOT / "backend/src/main/resources/catalogue/country-profile"
OUT = ROOT / "composeApp/src/commonMain/composeResources/font"
KOTLIN = ROOT / "composeApp/src/commonMain/kotlin/io/tripventory/compose/countryprofile/CountryNativeFontCoverage.kt"
MANIFEST = ROOT / "docs/legal/COUNTRY_NATIVE_FONTS.json"
# Indexes of the installed Noto Sans CJK Regular TTC are JP/KR/SC/TC/HK.
SOURCES = {
    "arabic": ("truetype/noto/NotoSansArabic-Regular.ttf", None),
    "armenian": ("truetype/noto/NotoSansArmenian-Regular.ttf", None),
    "bengali": ("truetype/noto/NotoSansBengali-Regular.ttf", None),
    "devanagari": ("truetype/noto/NotoSansDevanagari-Regular.ttf", None),
    "ethiopic": ("truetype/noto/NotoSansEthiopic-Regular.ttf", None),
    "georgian": ("truetype/noto/NotoSansGeorgian-Regular.ttf", None),
    "hebrew": ("truetype/noto/NotoSansHebrew-Regular.ttf", None),
    "khmer": ("truetype/noto/NotoSansKhmer-Regular.ttf", None),
    "lao": ("truetype/noto/NotoSansLao-Regular.ttf", None),
    "myanmar": ("truetype/noto/NotoSansMyanmar-Regular.ttf", None),
    "sinhala": ("truetype/noto/NotoSansSinhala-Regular.ttf", None),
    "thaana": ("truetype/noto/NotoSansThaana-Regular.ttf", None),
    "thai": ("truetype/noto/NotoSansThai-Regular.ttf", None),
    "tibetan": ("truetype/noto/NotoSerifTibetan-Regular.ttf", None),
    "greek_cyrillic": ("truetype/noto/NotoSans-Regular.ttf", None),
    **{f"cjk_{name}": ("opentype/noto/NotoSansCJK-Regular.ttc", index)
       for name, index in (("jp", 0), ("kr", 1), ("sc", 2), ("tc", 3), ("hk", 4))},
}


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def group_for(key, value):
    scripts = {unicodedata.name(c, "").split(" ")[0] for c in value
               if c.isalpha() and "LATIN" not in unicodedata.name(c, "")}
    if not scripts:
        return None
    if scripts <= {"CJK", "HIRAGANA", "KATAKANA", "HANGUL"}:
        if key == "JPN" or scripts & {"HIRAGANA", "KATAKANA"}:
            return "cjk_jp"
        if key in {"KOR", "PRK"} or "HANGUL" in scripts:
            return "cjk_kr"
        return {"TWN": "cjk_tc", "HKG": "cjk_hk", "MAC": "cjk_hk"}.get(key, "cjk_sc")
    if scripts <= {"GREEK", "CYRILLIC"}:
        return "greek_cyrillic"
    if len(scripts) == 1 and next(iter(scripts)).lower() in SOURCES:
        return next(iter(scripts)).lower()
    raise ValueError(f"Uncovered script in {key}: {scripts}")


def corpus():
    grouped = collections.defaultdict(set)
    for filename, column in (("atlas-indicators.tsv", "endonym"),
                             ("essentials-core.tsv", "script_specimen"),
                             ("phrases.tsv", "native_text")):
        with (DATA / filename).open(encoding="utf-8") as source:
            for row in csv.DictReader(source, delimiter="\t"):
                text = row[column]
                group = group_for(row["map_key"], text)
                if group:
                    grouped[group].add(text)
    return grouped


def rename(font, group):
    family = "Tripventory Native " + group.replace("_", " ").title()
    postscript = "TripventoryNative-" + group.replace("_", "-")
    names = {1: family, 2: "Regular", 3: postscript, 4: family + " Regular",
             6: postscript, 16: family, 17: "Regular"}
    for record in font["name"].names:
        if record.nameID in names:
            record.string = names[record.nameID]
    if "CFF " in font:
        cff = font["CFF "].cff
        cff.fontNames[0] = postscript
        top = cff.topDictIndex[0]
        top.FamilyName = family
        top.FullName = family + " Regular"


def shape_digest(path, face_index, runs):
    """Compare actual HarfBuzz glyph clusters and positions without relying on glyph IDs."""
    import ctypes as ct
    import ctypes.util

    lib = ct.CDLL(ctypes.util.find_library("harfbuzz") or "libharfbuzz.so.0")
    ptr, uint, int32 = ct.c_void_p, ct.c_uint32, ct.c_int32

    class Info(ct.Structure):
        _fields_ = [(name, uint) for name in ("codepoint", "mask", "cluster", "var1", "var2")]

    class Position(ct.Structure):
        _fields_ = [(name, int32) for name in ("x_advance", "y_advance", "x_offset", "y_offset", "var")]

    def bind(name, result, *args):
        method = getattr(lib, name)
        method.restype, method.argtypes = result, args
        return method

    blob_create = bind("hb_blob_create_from_file_or_fail", ptr, ct.c_char_p)
    face_create = bind("hb_face_create", ptr, ptr, uint)
    font_create = bind("hb_font_create", ptr, ptr)
    buffer_create = bind("hb_buffer_create", ptr)
    add = bind("hb_buffer_add_utf8", None, ptr, ct.c_char_p, int32, uint, int32)
    guess = bind("hb_buffer_guess_segment_properties", None, ptr)
    shape = bind("hb_shape", None, ptr, ptr, ptr, uint)
    infos = bind("hb_buffer_get_glyph_infos", ct.POINTER(Info), ptr, ct.POINTER(uint))
    positions = bind("hb_buffer_get_glyph_positions", ct.POINTER(Position), ptr, ct.POINTER(uint))
    destroy_buffer = bind("hb_buffer_destroy", None, ptr)
    blob = blob_create(str(path).encode())
    if not blob:
        raise RuntimeError(f"Unable to load source font for shaping: {path}")
    face = face_create(blob, face_index or 0)
    font = font_create(face)
    bind("hb_ot_font_set_funcs", None, ptr)(font)
    upem = bind("hb_face_get_upem", uint, ptr)(face)
    bind("hb_font_set_scale", None, ptr, int32, int32)(font, upem, upem)
    results = []
    try:
        for run in runs:
            buf = buffer_create()
            try:
                raw = run.encode("utf-8")
                add(buf, raw, len(raw), 0, len(raw))
                guess(buf)
                shape(font, buf, None, 0)
                count = uint()
                glyphs = infos(buf, ct.byref(count))
                pos = positions(buf, ct.byref(count))
                if not count.value or any(glyphs[i].codepoint == 0 for i in range(count.value)):
                    raise RuntimeError(f"Missing shaped glyph in {path.name}: {run!r}")
                results.append(tuple((glyphs[i].cluster, pos[i].x_advance, pos[i].y_advance,
                                      pos[i].x_offset, pos[i].y_offset) for i in range(count.value)))
            finally:
                destroy_buffer(buf)
    finally:
        bind("hb_font_destroy", None, ptr)(font)
        bind("hb_face_destroy", None, ptr)(face)
        bind("hb_blob_destroy", None, ptr)(blob)
    return results


def coverage_kotlin(coverage):
    # Numeric codepoint escapes are safe in Kotlin source across encodings and bidi scripts.
    content = ["package io.tripventory.compose.countryprofile", "",
               "// Generated by scripts/country_profile/build_native_fonts.py; do not hand-edit.",
               "internal val countryNativeFontCoverage = mapOf("]
    for group, points in coverage.items():
        escaped = "".join(f"\\u{point:04X}" for point in points)
        if any(point > 0xFFFF for point in points):
            raise RuntimeError("Supplementary script needs explicit UTF-16 support")
        content.append(f'    "{group}" to "{escaped}",')
    content += [")", ""]
    return "\n".join(content)


def generate(font_root, *, check=False):
    from fontTools import subset
    from fontTools.ttLib import TTFont
    import fontTools

    if fontTools.__version__ != "4.61.1":
        raise RuntimeError("Use fontTools 4.61.1 for reproducible checked-in assets")
    grouped = corpus()
    previous = json.loads(MANIFEST.read_text()) if MANIFEST.exists() else None
    manifest = {"fontTools": fontTools.__version__, "license": "SIL OFL 1.1",
                "corpus": ["atlas-indicators.tsv:endonym", "essentials-core.tsv:script_specimen",
                           "phrases.tsv:native_text"], "fonts": {}}
    coverage = {}
    import tempfile
    with tempfile.TemporaryDirectory() as temp:
        for group, values in sorted(grouped.items()):
            relative, index = SOURCES[group]
            source = font_root / relative
            source_hash = digest(source)
            if previous:
                expected = previous["fonts"].get(group, {}).get("sourceSha256")
                if expected and expected != source_hash:
                    raise RuntimeError(f"Source hash changed for {group}; review licence/version before regeneration")
            font = TTFont(source, fontNumber=index if index is not None else -1, recalcTimestamp=False)
            # Shapers normalize composite vowels and combining sequences before
            # OpenType layout. Include both raw and canonical decomposed forms.
            chars = set("".join(values)) | set("".join(unicodedata.normalize("NFD", value) for value in values))
            missing = {c for c in chars if ord(c) not in font.getBestCmap()}
            # A few script fonts omit common punctuation. Keep exact punctuation
            # in the string and render those characters with the existing default
            # font; never substitute or drop native letters or combining marks.
            if missing - set("!?·"):
                raise RuntimeError(f"{group} source missing exact native corpus {sorted(missing)!r}")
            chars -= missing
            options = subset.Options()
            options.layout_features = ["*"]
            options.name_IDs = ["*"]
            options.name_languages = ["*"]
            options.name_legacy = True
            options.recalc_timestamp = False
            options.canonical_order = True
            worker = subset.Subsetter(options=options)
            worker.populate(unicodes=sorted(map(ord, chars)))
            worker.subset(font)
            rename(font, group)
            extension = "otf" if "CFF " in font else "ttf"
            filename = f"cp_native_{group}.{extension}"
            output = Path(temp) / filename
            font.save(output)
            emitted = TTFont(output)
            cmap = emitted.getBestCmap()
            if any(ord(c) not in cmap or cmap[ord(c)] == ".notdef" for c in chars):
                raise RuntimeError(f"{group}: subset did not cover whole corpus")
            # Shaping must be unchanged for every contiguous native font run.
            # The only excluded characters are punctuation rendered by the default face.
            runs = sorted({run for value in values for run in
                           "".join(c if c in chars else "\n" for c in value).split("\n")
                           if run and run.strip()})
            if shape_digest(source, index, runs) != shape_digest(output, 0, runs):
                raise RuntimeError(f"{group}: shaped clusters/advances changed in subset")
            # Generated runtime coverage is technical font metadata, not content.
            coverage[group] = sorted(ord(c) for c in chars)
            manifest["fonts"][group] = {"source": relative, "sourceIndex": index,
                                        "sourceSha256": source_hash, "sourceVersion": font["name"].getDebugName(5),
                                        "sourceCopyright": font["name"].getDebugName(0),
                                        "file": filename, "sha256": digest(output), "bytes": output.stat().st_size,
                                        "strings": len(values), "codepoints": len(chars),
                                        "coverageCodepoints": coverage[group],
                                        "defaultFontPunctuation": "".join(sorted(missing)),
                                        "shapedRuns": len(runs)}
            target = OUT / filename
            if check:
                if not target.exists() or target.read_bytes() != output.read_bytes():
                    raise RuntimeError(f"Stale font: {target.name}")
            else:
                target.write_bytes(output.read_bytes())
    generated = coverage_kotlin(coverage)
    manifest_text = json.dumps(manifest, ensure_ascii=False, indent=2, sort_keys=True) + "\n"
    if check:
        if KOTLIN.read_text() != generated or MANIFEST.read_text() != manifest_text:
            raise RuntimeError("Stale coverage/manifest")
    else:
        KOTLIN.write_text(generated)
        MANIFEST.write_text(manifest_text)
    print(f"{len(grouped)} fonts, {sum(x['bytes'] for x in manifest['fonts'].values())} bytes; "
          f"{sum(x['strings'] for x in manifest['fonts'].values())} distinct script strings")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fonts-root", default="/usr/share/fonts", type=Path)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    generate(args.fonts_root, check=args.check)
