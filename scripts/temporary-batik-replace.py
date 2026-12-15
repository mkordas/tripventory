"""One-time qualified replacement of the exact reviewed OD artwork."""
import csv
import hashlib
import io
import pathlib
import runpy
import sys
import tempfile
from PIL import Image, __version__ as pillow_version

ROOT = pathlib.Path(__file__).resolve().parents[1]
META = ROOT / "catalogue-art/airlines"
CAT = ROOT / "composeApp/src/commonMain/composeResources/files/catalogue"
ARCHIVE = META / "archive"
OLD = "e397a224eff5a7421855f2804bbd282abec19f8c"
NEW = "5513bd985027ffa5c597c2dc1da4f29d8462f9ef"
SOURCE_SHA256 = "e83e8a6af4266e68fe54b28c108845b8b78254bc17a13ed17028410d6a269f14"
URL = "https://cms-cdn.batikair.com/66472e6388f4647bd5f90f87/assets/custom_images/OD-logo.png"
PAGE = "https://dev-cas.batikair.com.my/login/"
NARITA = "https://www.narita-airport.jp/files/9a81ad1c2aa32f3c27427862c16067776db76d7216476ab399a98f36e86246ba"

def sha256(data):
    return hashlib.sha256(data).hexdigest()

def replace_once(path, old, new):
    data = path.read_text(encoding="utf-8")
    if data.count(old) != 1:
        raise ValueError(f"Unexpected replacement context: {path}")
    path.write_text(data.replace(old, new), encoding="utf-8")

def read(path):
    with path.open(encoding="utf-8", newline="") as stream:
        return list(csv.DictReader(stream, delimiter="\t"))

raw = pathlib.Path(sys.argv[1]).read_bytes()
assert hashlib.sha1(raw).hexdigest() == NEW and sha256(raw) == SOURCE_SHA256
with Image.open(io.BytesIO(raw)) as im:
    assert im.format == "PNG" and im.mode == "RGBA" and im.size == (632, 173)
    assert im.getchannel("A").getextrema() == (0, 255)
    assert im.getchannel("A").getbbox() == (0, 0, 632, 173)

# The exact official carrier URL is allowlisted, not the entire CDN.
pfile = ROOT / "scripts/prepare-airline-brand-rasters.py"
replace_once(pfile, 'or not (current and current["asset_url"] and row["source_url"] == current["asset_url"] or row["source_url"].startswith(',
    'or not (current and current["asset_url"] and row["source_url"] == current["asset_url"]\n'
    '                        or (row["icao"] == "MXD" and row["source_url"] == "' + URL + '")\n'
    '                        or row["source_url"].startswith(')
qfile = ROOT / "scripts/prepare-airline-quality.py"
replace_once(qfile, 'NATIVE_LIMITS = {"42476497422489fc9d0a221129fa79f2966fb0b1", "' + OLD + '"}',
    'NATIVE_LIMITS = {"42476497422489fc9d0a221129fa79f2966fb0b1"}')
replace_once(qfile, "# Exact airport-directory JPEGs with only 249px native long edge. Runtime never upscales.",
    "# Exact airport-directory JPEG with only 249px native long edge. Runtime never upscales.")

P = runpy.run_path(str(pfile))
Q = runpy.run_path(str(qfile))
S = runpy.run_path(str(ROOT / "scripts/import-airline-extra-marks.py"))
entries = P["supplemental_rows"]()
entry = next(r for r in entries if r["icao"] == "MXD")
assert entry["mark_sha"] == OLD and entry["iata"] == "OD"
assert not any(r["mark_sha"] == NEW for r in entries)
quality = P["read_table"](Q["INDEX"], Q["HEADER"])
old_quality = next(r for r in quality if r["mark_sha"] == OLD)
assert not old_quality["vector_sha256"] and old_quality["hd_sha256"]
old_hd = CAT / "airline-hd" / (OLD + ".png")
old_base = ARCHIVE / "airline-marks" / (OLD + ".png")
assert sha256(old_hd.read_bytes()) == old_quality["hd_sha256"]
assert sha256(old_base.read_bytes()) == entry["png_sha256"]

# Exact source-keyed presentation: preserve the logo colours, use a bright neutral matte.
overrides = META / "airline-badge-overrides.tsv"
override_rows = P["read_table"](overrides, Q["BADGE_HEADER"])
override = next(r for r in override_rows if r["mark_sha"] == OLD)
override.update(mark_sha=NEW, width="128", height="44", padding="4", format="R",
                dark_bg="FFF1F3F7", light_bg="", matte_required="")
overrides.write_bytes(P["table"](Q["BADGE_HEADER"], override_rows))
dark_reviews = META / "airline-dark-contrast-review.tsv"
review = dark_reviews.read_text(encoding="utf-8").splitlines()
dark_reviews.write_text("\n".join(line for line in review if not line.startswith(OLD + "\t")) + "\n", encoding="utf-8")

base = S["png"](raw)
_, _, ink = P["png_info"](base)
with tempfile.TemporaryDirectory() as tmp:
    encoded = Q["raster_high"](raw, pathlib.Path(tmp), False)
candidates = [encoded, Q["compact_raster"](encoded, ink, NEW)]
# The original PNG is a supported primary too; keep it if smaller and exact.
try:
    P["png_info"](raw, max_edge=640, require_full=False)
    candidates.append(raw)
except ValueError:
    pass
required = Q["required_pixels"](ink, NEW)
qualified = [d for d in candidates if max(P["png_info"](d, max_edge=640, require_full=False)[2][2:]) >= required - 1]
assert qualified and abs(required - 480) < 0.1, (required, [len(d) for d in qualified])
hd = min(qualified, key=len)
old_bytes = old_hd.stat().st_size
old_hd.unlink()
old_base.unlink()
(ARCHIVE / "airline-marks" / (NEW + ".png")).write_bytes(base)
(CAT / "airline-hd" / (NEW + ".png")).write_bytes(hd)
# Preserve the existing conservative validity boundary and approved use scope.
entry.update(mark_sha=NEW, source_sha256=SOURCE_SHA256, raster_input_sha256=SOURCE_SHA256,
             png_sha256=sha256(base), source_page=PAGE, source_url=URL,
             source_revision="Official OD carrier CDN; exact bytes retrieved 2026-12-15; clean transparent 632x173 logo; visually corroborated by Narita Airport 2022-11-28 release " + NARITA,
             renderer=f"Pillow {pillow_version} (RGBA, aspect-preserving resize)")
P["EXTRA_APPROVALS"].write_bytes(P["table"](P["EXTRA_HEADER"], entries))
coverage = META / "coverage-follow-up.tsv"
rows = read(coverage)
candidate = next(r for r in rows if r["icao"] == "MXD")
candidate.update(candidate_source=PAGE, next_check="Exact official transparent OD source and output hashes verified; current UI visual review required")
coverage.write_bytes(P["table"](tuple(rows[0]), rows))
old_quality.update(mark_sha=NEW, hd_sha256=sha256(hd))
quality.sort(key=lambda r:r["mark_sha"])
Q["INDEX"].write_bytes(P["table"](Q["HEADER"], quality))
decoded = {pathlib.Path(name).stem: P["png_info"](P["approved_asset"](CAT, "airline-marks", name).read_bytes(), include_tone=True)
           for name in P["approved_asset_names"](CAT, "airline-marks")}
(META / P["INK_INDEX"]).write_bytes(P["ink_table"]({key: value[2] for key, value in decoded.items()}))
(META / P["TONE_INDEX"]).write_bytes(P["tone_table"]({key: value[3] for key, value in decoded.items()}))
notices = ["Supplemental airline marks: referential flight identification only.",
           "PNG derivatives: transparent-padding crop and proportional resize, no endorsement.", ""]
for row in entries:
    notices += [row["name"] + " — " + row["author"], row["source_page"], row["license"],
                row["license_url"] or "No third-party licence asserted", ""]
credits = ("\n".join(notices) + "\n").encode()
(CAT / "airline-extra-credits.txt").write_bytes(credits)
(META / "AIRLINE_EXTRA_CREDITS.txt").write_bytes(credits)

replace_once(ROOT / "e2eTest/src/test/kotlin/io/tripventory/e2e/FlightsWebE2ETest.kt",
    "airline-hd/" + OLD + ".png", "airline-hd/" + NEW + ".png")
replace_once(META / "README.md", "Two source-native 249px airport assets are explicitly limited; no artificial upsampling.",
    "One source-native 249px airport asset is explicitly limited; no artificial upsampling.")
with (META / "README.md").open("a", encoding="utf-8") as f:
    f.write("\nBatik Air Malaysia (OD/MXD): official transparent 632×173 PNG from the carrier login/CDN; exact source hash and URL in supplemental approval ledger. The airport Narita 2022-11-28 press release corroborates the logo; the existing validity interval is not broadened. Replaced the patterned airport JPEG with one primary PNG.\n")

runpy.run_path(str(ROOT / "scripts/prepare-airline-reference.py"))["write"]()
Q["project_runtime"]()
P["check_installed"](True)
Q["check"]()
print("REPLACED BATIK", OLD, "=>", NEW, "ink", ink, "required", required, "primary", P["png_info"](hd, max_edge=640, require_full=False)[:2], "bytes", old_bytes, "=>", len(hd), flush=True)
