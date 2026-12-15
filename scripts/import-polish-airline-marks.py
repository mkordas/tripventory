#!/usr/bin/env python3
"""Explicit developer-side Poland-market acquisition. No runtime network.
Only exact Commons public-domain/CC files or reviewed direct source assets qualify.
"""
import argparse
import csv
import datetime
import hashlib
import io
import pathlib
import re
import runpy
import tempfile
import time
import xml.etree.ElementTree as ET

from PIL import Image

ROOT = pathlib.Path(__file__).resolve().parents[1]
P = runpy.run_path(str(ROOT / "scripts/prepare-airline-brand-rasters.py"))
Q = runpy.run_path(str(ROOT / "scripts/prepare-airline-quality.py"))
S = runpy.run_path(str(ROOT / "scripts/import-airline-extra-marks.py"))
META, CAT = P["META"], Q["CAT"]
OWNER = "https://github.com/mkordas/tripventory/pull/239#issuecomment-7729933532"


def read(path):
    with path.open(encoding="utf-8", newline="") as stream:
        return list(csv.DictReader(stream, delimiter="\t"))


def source(candidate, market):
    if market["asset_url"]:
        raw = S["get"](market["asset_url"])
        raster = raw
        revision = "Reviewed direct operator or airport asset, acquired " + datetime.date.today().isoformat()
        if market["icao"] == "PAO" and market["asset_url"] == "https://samoaairways.com/include/logo.jpg":
            # Official header combines the whole wordmark with a staff photograph.
            # Exact source and dimensions are pinned; exclude only the separate photograph.
            if hashlib.sha1(raw).hexdigest() != "244cfe08f893ab373d623fc1ce1bb96fb0210da5":
                raise ValueError("Samoa official header changed; re-review")
            with Image.open(io.BytesIO(raw)) as im:
                if im.size != (783, 116):
                    raise ValueError(f"Unexpected Samoa header dimensions {im.size}")
                crop = im.crop((0, 0, 380, 116))
                out = io.BytesIO()
                crop.save(out, format="PNG")
                raster = out.getvalue()
                revision += "; official header crop (0,0,380,116), photograph excluded, brand intact"
        if market["icao"] == "TPC" and market["asset_url"] == "https://www.air-caledonie.nc/wp-content/uploads/2022/09/2020-06-Charte-TY-Logo-Horizontal-1.pdf":
            # Official one-page press-kit logo. Render vector page with alpha, crop
            # only the blank document canvas, then export at the supported density.
            import pymupdf
            with pymupdf.open(stream=raw, filetype="pdf") as doc:
                if len(doc) != 1 or doc[0].get_images() or doc[0].get_links():
                    raise ValueError("Expected standalone vector press logo")
                page = doc[0]
                pix = page.get_pixmap(matrix=pymupdf.Matrix(3, 3), alpha=True)
                im = Image.open(io.BytesIO(pix.tobytes("png"))).convert("RGBA")
                box = im.getchannel("A").getbbox()
                if not box:
                    raise ValueError("Empty PDF mark")
                w, h = box[2]-box[0], box[3]-box[1]
                if not 3.2 < w/h < 4.0 or w < 500 or h < 100:
                    raise ValueError(f"Unexpected horizontal press logo bounds {box}")
                im = im.crop(box)
                im.thumbnail((640, 640), Image.Resampling.LANCZOS)
                out = io.BytesIO()
                im.save(out, format="PNG")
                raster = out.getvalue()
                revision += f"; official horizontal PDF, alpha-cropped bounds {box}, no geometry changes"
        if market["icao"] == "VTA":
            # Exact official airport image: remove the document canvas, preserve the complete red brand tile.
            if S["sha256"](raw) != "6399e5c76d6ccbf395737ae0b9fba5f211154fe32b05c6dd94bd44becc6e6cb6":
                raise ValueError("Air Tahiti source changed; re-review crop")
            with Image.open(io.BytesIO(raw)) as im:
                rgb = im.convert("RGB")
                # The airport publishes a red rectangular tile on a white page; identify only that tile.
                from PIL import ImageChops
                red, green, blue = rgb.split()
                mask = ImageChops.multiply(red.point(lambda v: 255 if v >= 150 else 0),
                    ImageChops.multiply(green.point(lambda v: 255 if v <= 90 else 0), blue.point(lambda v: 255 if v <= 110 else 0)))
                box = mask.getbbox()
                if box is None:
                    raise ValueError("Air Tahiti red brand tile not found")
                w, h = box[2]-box[0], box[3]-box[1]
                if w < im.width * 0.5 or not 3 < w/h < 7 or w < 1:
                    raise ValueError(f"Unexpected Air Tahiti brand bounds {box} in {im.size}")
                crop = im.crop(box)
                out = io.BytesIO()
                crop.save(out, format="PNG")
                raster = out.getvalue()
            revision += f"; source-pinned red tile crop {box} (white document canvas only)"
        if market["icao"] == "CEY":
            # Exact published white document canvas; preserve every colored/white brand pixel within the crop.
            if S["sha256"](raw) != "7a29e26303c4f9a16133841d7a482874c37f74fd42e2c23ef647aa9038f6c2c7":
                raise ValueError("Air Century source changed; re-review crop")
            from PIL import ImageChops
            with Image.open(io.BytesIO(raw)) as im:
                rgb = im.convert("RGB")
                white = Image.new("RGB", rgb.size, "white")
                diff = ImageChops.difference(rgb, white).convert("L")
                box = diff.point(lambda v: 255 if v > 22 else 0).getbbox()
                if box is None:
                    raise ValueError("Air Century wordmark not found")
                w, h = box[2]-box[0], box[3]-box[1]
                if w < im.width*0.5 or h > im.height*0.65 or not 2.5 < w/h < 12:
                    raise ValueError(f"Unexpected Air Century brand bounds {box} in {im.size}")
                pad = max(2, round(h*0.08))
                box = (max(0,box[0]-pad), max(0,box[1]-pad), min(im.width,box[2]+pad), min(im.height,box[3]+pad))
                out = io.BytesIO()
                im.crop(box).save(out, format="PNG")
                raster = out.getvalue()
            revision += f"; source-pinned white canvas crop {box}"
        return raw, raster, dict(source_page=market["candidate_source"], source_url=market["asset_url"],
            source_revision=revision,
            license="Owner-authorized referential use; no third-party licence asserted", license_url="",
            author=market["name"], valid_from=datetime.date.today().isoformat())
    if not candidate["candidate_source"].startswith("https://commons.wikimedia.org/wiki/File:"):
        raise ValueError("Exact source image not yet qualified; text fallback retained")
    return S["source"](candidate)


def main():
    runpy.run_path(str(pathlib.Path(__file__).with_name("prepare-airline-reference.py")))["write"]()
    P["check_installed"](True)
    Q["project_runtime"]()
    Q["check"]()
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--remote-only", action="store_true")
    parser.add_argument("--codes", help="Comma-separated ICAO codes; only these candidates are attempted")
    parser.add_argument("--official-final-sources", action="store_true", help="Use the explicitly reviewed official replacement sources")
    args = parser.parse_args()
    selected = set(args.codes.split(",")) if args.codes else None
    market = {r["icao"]:r for r in P["market_rows"]() if (r["scope"] == "REMOTE_PASSENGER") == args.remote_only}
    candidates = read(META/"coverage-follow-up.tsv")
    entries = P["supplemental_rows"]()
    if args.official_final_sources:
        if not args.remote_only:
            raise ValueError("Official final sources are remote carriers only")
        replacements = {
            "PAO": ("https://samoaairways.com/", "https://samoaairways.com/include/logo.jpg"),
            "TPC": ("https://www.air-caledonie.nc/en/news/press-room/", "https://www.air-caledonie.nc/wp-content/uploads/2022/09/2020-06-Charte-TY-Logo-Horizontal-1.pdf"),
        }
        market_path = META/"remote-island-carriers.tsv"
        registry = read(market_path)
        for row in registry:
            if row["icao"] in replacements and (selected is None or row["icao"] in selected):
                row["candidate_source"], row["asset_url"] = replacements[row["icao"]]
                market[row["icao"]] = row
        market_path.write_bytes(P["table"](tuple(registry[0]), registry))
    quality = P["read_table"](Q["INDEX"], Q["HEADER"])
    marks = {r["mark_sha"] for r in quality}
    imported = []
    with tempfile.TemporaryDirectory() as tmp:
        workspace = pathlib.Path(tmp)
        for candidate in candidates:
            code = candidate["icao"]
            m = market.get(code)
            if not m or (selected is not None and code not in selected):
                continue
            old = next((r for r in entries if r["icao"] == code), None)
            replace = bool(old and ((code in {"NMA", "TPC", "PAO"} and m["asset_url"] and old["source_url"] != m["asset_url"])
                or (code in {"VTA", "CEY"} and old["raster_input_sha256"] == old["source_sha256"])))
            if candidate["status"] == "IMPORTED" and not replace:
                continue
            try:
                raw, raster, provenance = source(candidate, m)
                svg_source = raw
                if m["asset_url"] and m["asset_url"].endswith(".svg"):
                    # Discard only the standard static SVG 1.0/1.1 public DTD; no internal subset,
                    # arbitrary declaration or external resource is ever permitted by the renderer.
                    svg_source = re.sub(br'<!DOCTYPE\s+svg\s+PUBLIC\s+["\']-//W3C//DTD SVG 1\.[01]//EN["\']\s+["\']https?://www\.w3\.org/(?:TR/2001/REC-SVG-20010904/DTD/svg10\.dtd|Graphics/SVG/1\.1/DTD/svg11\.dtd)["\']\s*>', b"", raw, count=1)
                    raster = Q["raster_high"](svg_source, workspace, True)
                # Source raster must not be smaller than the selected primary representation.
                base = S["png"](raster)
                w,h,ink = P["png_info"](base)
                sha = hashlib.sha1(raw).hexdigest()
                if sha in marks and not (replace and old["mark_sha"] == sha):
                    raise ValueError("Shared source needs a reviewed alias, not duplicate output")
                vector = None
                if raw.lstrip().startswith((b"<", b"\xef\xbb\xbf<")):
                    try:
                        vector = Q["vector_data"](svg_source,w,h,ink)
                    except (ValueError, ET.ParseError):
                        pass
                hd = None
                if not vector:
                    original = Q["raster_high"](raster,workspace,False)
                    _,_,original_ink = P["png_info"](original,max_edge=640,require_full=False)
                    if max(original_ink[2:]) < Q["required_pixels"](ink, sha)-1:
                        raise ValueError("Native source too small for 4x target; need a better original")
                    # Always keep native-quality bytes for new raster-only marks, without a second runtime copy.
                    hd = Q["compact_raster"](original, ink, sha)
                if replace and (old["source_sha256"] == S["sha256"](raw) or code in {"TPC", "PAO"}):
                    provenance["valid_from"] = old["valid_from"]
                if m["active_from"] and provenance["valid_from"][:4] < m["active_from"]:
                    provenance["valid_from"] = m["active_from"]+"-01-01"
                entry = dict(slug="extra-"+code.lower(),name=m["name"],iata=m["iata"],icao=code,
                    mark_sha=sha,source_sha256=S["sha256"](raw),raster_input_sha256=S["sha256"](raster),
                    png_sha256=S["sha256"](base),renderer=f'Pillow {S["PILLOW_VERSION"]} (RGBA, aspect-preserving resize)',
                    approved_on=datetime.date.today().isoformat(),owner_evidence=P["REMOTE_OWNER"] if m["scope"] == "REMOTE_PASSENGER" else OWNER,scope=P["REVIEW_SCOPE"],**provenance)
                # Exact source and output bytes are preserved; only the primary format ships.
                archive = P["ARCHIVE"]/"airline-marks"
                archive.mkdir(parents=True,exist_ok=True)
                (archive/(sha+".png")).write_bytes(base)
                directory, ext, data = ("airline-vectors",".tsv",vector) if vector else ("airline-hd",".png",hd)
                (CAT/directory).mkdir(exist_ok=True)
                (CAT/directory/(sha+ext)).write_bytes(data)
                if replace:
                    old_sha = old["mark_sha"]
                    for folder, ext in (("airline-marks", ".png"), ("airline-hd", ".png"), ("airline-vectors", ".tsv")):
                        for root in (CAT, P["ARCHIVE"]):
                            if old_sha != sha:
                                (root/folder/(old_sha+ext)).unlink(missing_ok=True)
                    # Overrides are tied to the exact replaced artwork, not to the airline.
                    overrides = META / "airline-dark-contrast-review.tsv"
                    if old_sha != sha:
                        lines = overrides.read_text(encoding="utf-8").splitlines()
                        overrides.write_text("\n".join(line for line in lines if not line.startswith(old_sha+"\t"))+"\n", encoding="utf-8")
                    entries.remove(old)
                    quality = [r for r in quality if r["mark_sha"] != old_sha]
                    marks.remove(old_sha)
                entries.append(entry)
                quality.append(dict(mark_sha=sha,vector_sha256=Q["digest"](vector) if vector else "",
                    hd_sha256=Q["digest"](hd) if hd else ""))
                marks.add(sha)
                candidate.update(candidate_source=provenance["source_page"],status="IMPORTED",
                    next_check="Exact source and output hashes verified; visual review required")
                imported.append(code)
                print("IMPORTED",code,m["name"],directory,len(data),flush=True)
            except Exception as exc:
                if replace:
                    raise RuntimeError(f"Reviewed replacement failed for {code}: {exc}") from exc
                if not replace:
                    candidate.update(status="BLOCKED",next_check=S["clean"](str(exc))[:300] or type(exc).__name__)
                print("BLOCKED",code,m["name"],candidate["next_check"],flush=True)
            time.sleep(2)
    entries.sort(key=lambda r:r["slug"])
    quality.sort(key=lambda r:r["mark_sha"])
    (META/"coverage-follow-up.tsv").write_bytes(P["table"](tuple(candidates[0]),candidates))
    P["EXTRA_APPROVALS"].write_bytes(P["table"](P["EXTRA_HEADER"],entries))
    (META / P["EXTRA_IDENTITIES"]).write_bytes(P["supplemental_identities"](entries))
    base_rows=P["approvals"](P["source_rows"]())
    (META / P["RASTER_INDEX"]).write_bytes(P["table"](P["RASTER_HEADER"],sorted(base_rows+P["supplemental_rasters"](entries),key=lambda r:r["slug"])))
    decoded={pathlib.Path(name).stem:P["png_info"](P["approved_asset"](CAT,"airline-marks",name).read_bytes(),include_tone=True)
             for name in P["approved_asset_names"](CAT,"airline-marks")}
    (META / P["INK_INDEX"]).write_bytes(P["ink_table"]({key:v[2] for key,v in decoded.items()}))
    (META / P["TONE_INDEX"]).write_bytes(P["tone_table"]({key:v[3] for key,v in decoded.items()}))
    Q["INDEX"].write_bytes(P["table"](Q["HEADER"],quality))
    notices=["Supplemental airline marks: referential flight identification only.",
             "PNG derivatives: transparent-padding crop and proportional resize, no endorsement.",""]
    for row in entries:
        notices += [row["name"]+" — "+row["author"],row["source_page"],row["license"],row["license_url"] or "No third-party licence asserted",""]
    credits=("\n".join(notices)+"\n").encode()
    (CAT/"airline-extra-credits.txt").write_bytes(credits)
    (META/"AIRLINE_EXTRA_CREDITS.txt").write_bytes(credits)
    P["check_installed"](True)
    Q["check"]()
    print("MARKET RESULT",len(imported),"new source-qualified marks",",".join(imported),flush=True)


if __name__=="__main__":
    main()
