#!/usr/bin/env python3
"""One-time, explicit owner-approved supplemental logo acquisition; no runtime network."""
import csv
import datetime
import hashlib
import html
import io
import json
import pathlib
import re
import runpy
import time
import urllib.parse
import urllib.request
from urllib.error import HTTPError

from PIL import Image, ImageOps, __version__ as PILLOW_VERSION

P = runpy.run_path(str(pathlib.Path(__file__).with_name("prepare-airline-brand-rasters.py")))
META = P["META"]
CAT = P["RESOURCES"] / "files/catalogue"
OWNER = "https://github.com/mkordas/tripventory/pull/239#issuecomment-7717993715"
AIRASIA_PAGE = "https://newsroom.airasia.com/airline-airasia-logo"
AIRASIA_ASSET = "https://images.squarespace-cdn.com/content/v1/5a5dbe4632601eb31977f947/1671769512767-0NFZTG7EO28QS8K8J5V3/AirAsiaX-2022-NEW-LOGO.jpg"
HOSTS = {"commons.wikimedia.org", "upload.wikimedia.org", "thumb.wikimedia.org", "images.squarespace-cdn.com", "apis.airportthai.co.th", "www.shanghaiairport.com", "kos.cambodia-airports.aero", "s.content4travel.com", "www.skytaxi.aero", "jetstory.com", "www.amcaviation.eu", "www.warsawcargo.com", "aircat.dk", "irp.cdn-website.com", "bartoliniair.com", "www.flylili.com", "bonaireisland.com", "www.visitmontserrat.com", "www.airports.co.za", "cookislands.travel", "www.capeair.com", "www.aeroports.cci.nc", "cdn.prod.website-files.com", "tahiti-aeroports.com", "www.air-caledonie.nc", "samoaairways.com"}
UA = "Tripventory-Airline-Mark-Import/1.0 (https://github.com/mkordas/tripventory; one-time source review)"
# These lower bounds refer to explicit source dates; otherwise use the exact uploaded file timestamp.
KNOWN_DATES = {"9C": "2021-10-02", "F3": "2024-01-03", "U6": "2018-01-01",
               "OU": "2024-01-01", "QG": "2012-07-06", "D7": "2022-12-23", "XJ": "2022-12-23"}
MAX_BYTES = 8 * 1024 * 1024
Image.MAX_IMAGE_PIXELS = 25_000_000


def allowed(url):
    u = urllib.parse.urlsplit(url)
    return u.scheme == "https" and u.hostname in HOSTS and not u.username and not u.password


class SafeRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        if not allowed(newurl):
            raise ValueError("Disallowed redirect")
        return super().redirect_request(req, fp, code, msg, headers, newurl)


OPENER = urllib.request.build_opener(SafeRedirect())


def get(url):
    if not allowed(url):
        raise ValueError("Disallowed source host")
    for attempt in range(3):
        try:
            request = urllib.request.Request(url, headers={"User-Agent": UA, "Accept": "*/*"})
            with OPENER.open(request, timeout=25) as response:
                data = response.read(MAX_BYTES + 1)
            if not data or len(data) > MAX_BYTES:
                raise ValueError("Empty or oversized source")
            return data
        except HTTPError as exc:
            if exc.code not in (429, 500, 502, 503, 504) or attempt == 2:
                raise
            time.sleep(max(15, min(90, int(exc.headers.get("Retry-After", "15")) if exc.headers.get("Retry-After", "").isdigit() else 15)))


def clean(text):
    return " ".join(html.unescape(re.sub(r"<[^>]*>", "", text or "")).split())[:1000]


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def source(candidate):
    page = candidate["candidate_source"]
    airport_assets = {
        "ID": ("https://kos.cambodia-airports.aero/airlines/id",
               "https://kos.cambodia-airports.aero/sites/kos.site/files/styles/large/public/2026-03/batik_info.png.webp?itok=UVpLHDjR",
               "Batik Air", "2026-03-01"),
        "OD": ("https://donmueang.airportthai.co.th/service/airport-guide/detail/Airlineinformation_DMK",
               "https://apis.airportthai.co.th/microsite/images/post/ckeditor/OD_MG.jpg",
               "Batik Air Malaysia", "2026-10-25"),
        "FM": ("https://www.shanghaiairport.com/ensh/airlines/index.html",
               "https://www.shanghaiairport.com/uploadfiles/2022/10/20221014170108126.png",
               "Shanghai Airlines", "2022-10-14"),
        "XJ": ("https://donmueang.airportthai.co.th/service/airport-guide/detail/Airlineinformation_DMK",
               "https://apis.airportthai.co.th/microsite/images/post/ckeditor/XJ_MG.jpg",
               "Thai AirAsia X", "2026-10-25"),
    }
    if candidate["iata"] in airport_assets:
        source_page, asset, author, valid = airport_assets[candidate["iata"]]
        raw = get(asset)
        return raw, raw, dict(source_page=source_page, source_url=asset,
            source_revision="Official airport directory; exact bytes retrieved " + datetime.date.today().isoformat(),
            license="Owner-authorized referential use; no third-party licence asserted",
            license_url="", author=author, valid_from=valid)
    if candidate["iata"] == "D7":
        raw = get(AIRASIA_ASSET + "?format=750w")
        return raw, raw, dict(source_page=AIRASIA_PAGE, source_url=AIRASIA_ASSET + "?format=750w",
            source_revision="2022-12-23 official brand publication", license="Owner-authorized referential use; no third-party licence asserted",
            license_url="", author="AirAsia", valid_from=KNOWN_DATES[candidate["iata"]])
    if not page.startswith("https://commons.wikimedia.org/wiki/File:"):
        raise ValueError("No qualified unrestricted source; commercial vendor not copied")
    title = urllib.parse.unquote(page.split("/wiki/")[-1]).replace("_", " ")
    params = {"action": "query", "format": "json", "formatversion": "2", "prop": "imageinfo",
              "titles": title, "iiprop": "url|sha1|timestamp|mime|extmetadata", "iiurlwidth": 640,
              "iiextmetadatafilter": "LicenseShortName|LicenseUrl|Artist|Credit|Copyrighted"}
    result = json.loads(get("https://commons.wikimedia.org/w/api.php?" + urllib.parse.urlencode(params)))
    record = result["query"]["pages"][0]
    info = record["imageinfo"][0]
    meta = info["extmetadata"]
    license = clean(meta.get("LicenseShortName", {}).get("value", ""))
    license_url = clean(meta.get("LicenseUrl", {}).get("value", ""))
    author = clean(meta.get("Artist", {}).get("value", "")) or clean(meta.get("Credit", {}).get("value", ""))
    if not author or not (license.lower() in ("public domain", "cc0", "cc0 1.0") or re.fullmatch(r"CC BY(?:-SA)? [1-4]\.[0-9](?: [A-Z]{2})?", license)):
        raise ValueError("No supported explicit public-domain/CC licence and author evidence")
    if license.startswith("CC ") and not license_url.startswith("https://creativecommons.org/"):
        raise ValueError("Missing CC licence URL")
    raw = get(info["url"])
    expected = info["sha1"]
    digest = hashlib.sha1(raw).hexdigest()
    if int(expected, 36) != int(digest, 16) and expected != digest:
        raise ValueError("Commons source SHA-1 mismatch")
    if info["mime"] == "image/svg+xml":
        # Use the exact Commons-provided rasterization; never execute third-party SVG in app or importer.
        raster = get(info["thumburl"])
    elif info["mime"] in ("image/png", "image/jpeg", "image/webp"):
        raster = raw
    else:
        raise ValueError("Unsupported media type")
    date = KNOWN_DATES.get(candidate["iata"], info["timestamp"][:10])
    return raw, raster, dict(source_page=page, source_url=info["url"],
        source_revision=info["timestamp"], license=license, license_url=license_url, author=author,
        valid_from=date)


def png(raster):
    with Image.open(io.BytesIO(raster)) as image:
        if image.format not in ("PNG", "JPEG", "WEBP"):
            raise ValueError("Expected PNG/JPEG/WebP raster")
        image = ImageOps.exif_transpose(image).convert("RGBA")
    ink = image.getchannel("A").getbbox()
    if ink is None:
        raise ValueError("Empty mark")
    image = image.crop(ink)
    width, height = image.size
    scale = 160 / max(width, height)
    image = image.resize((max(1, round(width * scale)), max(1, round(height * scale))), Image.Resampling.LANCZOS)
    output = io.BytesIO()
    image.save(output, format="PNG", compress_level=9)
    data = output.getvalue()
    P["png_info"](data)
    return data


def main():
    previous = P["supplemental_rows"]()
    runpy.run_path(str(pathlib.Path(__file__).with_name("prepare-airline-reference.py")))["write"]()
    P["check_installed"](True)
    with (META / "coverage-follow-up.tsv").open(encoding="utf-8", newline="") as stream:
        reader = csv.DictReader(stream, delimiter="\t")
        columns = tuple(reader.fieldnames)
        candidates = list(reader)
    entries, images, failures = list(previous), {}, []
    previous_count = len(entries)
    for candidate in candidates:
        if candidate["status"] == "IMPORTED":
            continue
        try:
            raw, raster, provenance = source(candidate)
            data = png(raster)
            sha = hashlib.sha1(raw).hexdigest()
            if sha in images and images[sha] != data:
                raise ValueError("Inconsistent shared-source raster")
            images[sha] = data
            slug = "extra-" + candidate["icao"].lower()
            entries.append(dict(slug=slug, name=candidate["name"], iata=candidate["iata"], icao=candidate["icao"],
                mark_sha=sha, source_sha256=sha256(raw), raster_input_sha256=sha256(raster),
                png_sha256=sha256(data), renderer=f"Pillow {PILLOW_VERSION} (RGBA, aspect-preserving resize)",
                approved_on=datetime.date.today().isoformat(), owner_evidence=OWNER, scope=P["REVIEW_SCOPE"], **provenance))
            candidate["candidate_source"] = provenance["source_page"]
            candidate["status"] = "IMPORTED"
            candidate["next_check"] = "Exact source and output hashes in supplemental approval ledger; visual review required"
            print(f"IMPORTED {candidate['iata']} {candidate['name']}: {len(data)} bytes")
        except Exception as error:
            candidate["status"] = "BLOCKED"
            candidate["next_check"] = clean(str(error))[:300] or type(error).__name__
            failures.append(candidate["iata"])
            print(f"BLOCKED {candidate['iata']} {candidate['name']}: {candidate['next_check']}")
        time.sleep(3)
    if len(entries) == previous_count:
        raise ValueError("No additional assets acquired; do not mutate resources")
    entries.sort(key=lambda r: r["slug"])
    existing = P["approvals"](P["source_rows"]())
    if any(P["approved_asset"](CAT, "airline-marks", key + ".png").exists() for key in images):
        raise ValueError("Source hash collision with original pack")
    for key, data in images.items():
        (CAT / "airline-marks" / (key + ".png")).write_bytes(data)
    (META / "coverage-follow-up.tsv").write_bytes(P["table"](columns, candidates))
    P["EXTRA_APPROVALS"].write_bytes(P["table"](P["EXTRA_HEADER"], entries))
    (META / P["EXTRA_IDENTITIES"]).write_bytes(P["supplemental_identities"](entries))
    (META / P["RASTER_INDEX"]).write_bytes(P["table"](P["RASTER_HEADER"],
        sorted(existing + P["supplemental_rasters"](entries), key=lambda r: r["slug"])))
    decoded = {pathlib.Path(name).stem: P["png_info"](P["approved_asset"](CAT, "airline-marks", name).read_bytes(), include_tone=True) for name in P["approved_asset_names"](CAT, "airline-marks")}
    (META / P["INK_INDEX"]).write_bytes(P["ink_table"]({key: value[2] for key, value in decoded.items()}))
    (META / P["TONE_INDEX"]).write_bytes(P["tone_table"]({key: value[3] for key, value in decoded.items()}))
    # Bundled human-readable credit for each asset. The derivative PNG is resized, not a new trademark.
    notices = ["Supplemental airline marks: referential flight identification only.",
               "PNG derivatives: transparent-padding crop and proportional resize, no endorsement.", ""]
    for row in entries:
        notices += [row["name"] + " — " + row["author"], row["source_page"], row["license"],
                    row["license_url"] or "No third-party licence asserted", ""]
    (CAT / "airline-extra-credits.txt").write_text("\n".join(notices) + "\n", encoding="utf-8")
    (META / "AIRLINE_EXTRA_CREDITS.txt").write_bytes((CAT / "airline-extra-credits.txt").read_bytes())
    P["check_installed"](True)
    print(f"SUPPLEMENTAL RESULT: {len(entries)} identities, {len(images)} marks; blocked: {', '.join(failures) or 'none'}")


if __name__ == "__main__":
    main()
