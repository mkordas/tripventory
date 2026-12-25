# NASA GIBS free overview imagery research

**Ticket:** TV-1220
**Checked date:** 2026-12-25
**Contract:** [EARTH_PREVIEW.md — Imagery](../../architecture/EARTH_PREVIEW.md#imagery)
**Downstream consumer:** TV-1225 (source registry allowlist)

## Summary

NASA's Global Imagery Browse Services (`https://gibs.earthdata.nasa.gov`) publishes static, cloud-free global Blue Marble imagery over an anonymous, standards-compliant OGC WMTS 1.0.0 endpoint in Web Mercator (`EPSG:3857`) with `Access-Control-Allow-Origin: *`, `Fees: none`, and `AccessConstraints: none`.

The primary candidate layer is **`BlueMarble_NextGeneration`** (`Title: Blue Marble (MODIS)`), a **static** layer (no `time` dimension and no daily cloud cover dependency) served in `GoogleMapsCompatible_Level8` (zoom levels `0`–`8`, 256×256 `image/jpeg`). At maximum level `8`, the scale denominator is `2183915.093862179` (~`611.50 m/px` at the equator; ~`392.57 m/px` at `50.06°N`). Two sibling static layers share the exact same projection, matrix set, bounds, and format: `BlueMarble_ShadedRelief` and `BlueMarble_ShadedRelief_Bathymetry`.

Key findings for TV-1225:

1. **No raster tiles were fetched in this check.** Per the ticket stop rule (*"Stop before tile access if terms are unclear"*), only `WMTSCapabilities.xml` and official NASA documentation pages were read. Tile-level response headers, actual JPEG byte sizes, and runtime CORS behavior on tile URLs remain **unknown** until authorized runtime/owner confirmation.
2. **Avoid duplicate detail against installed NASA art.** The bundled `files/globe/blue-marble.webp` (`4096 × 2048` equirectangular, derived from July 2004 BMNG `5400 × 2700`) already matches GIBS **`z=4`** (`9,783.94 m/px` at the equator). If loaded at `2048 × 1024` under the one-image memory budget, it matches GIBS **`z=3`** (`19,567.88 m/px` at the equator). Never request `z=0..4` (or `z=0..3` at half resolution) from GIBS.
3. **Interactive per-IP rate limits are unpublished (**unknown**).** NASA publishes a bulk-download coordination threshold (`> 1,000,000` tiles per 24 hours requires 48 h advance notice to `earthdata-support@nasa.gov`), but does **not** publish a hard per-client interactive quota.
4. **Commercial interactive use requires non-endorsement & existing owner sign-off.** Earthdata Data Use Guidance states NASA-led mission data are CC0 unless restricted; NASA Brand Center states NASA content is generally not subject to copyright *within the United States* (and explicitly notes imagery is not described as worldwide public domain, while NASA insignia is protected). `DATA_SOURCES.md` already requires owner acceptance of NASA's terms before commercial release.

## Authoritative sources checked (2026-12-25)

| Source URL | Role | Key supported fact |
|---|---|---|
| `https://gibs.earthdata.nasa.gov/wmts/epsg3857/best/1.0.0/WMTSCapabilities.xml` | Live WMTS 1.0.0 GetCapabilities | `HTTP/2 200`, `6,477,927` bytes, `1,337` layers. `Fees: none`, `AccessConstraints: none`. Exposes static `BlueMarble_NextGeneration`, `BlueMarble_ShadedRelief`, and `BlueMarble_ShadedRelief_Bathymetry` in `GoogleMapsCompatible_Level8`. |
| `https://nasa-gibs.github.io/gibs-api-docs/access-basics/` | GIBS Access Basics | GIBS visualizations are served via public standards-compliant web services on `https://gibs.earthdata.nasa.gov` (WMTS REST/KVP, WMS, TWMS, generic XYZ/TMS). |
| `https://nasa-gibs.github.io/gibs-api-docs/access-advanced-topics/` | GIBS Advanced Topics | Notes Web Mercator (`EPSG:3857`) tiles are **not stored natively**; they are reprojected on-the-fly from Geographic (`EPSG:4326`) sources. Lists `GoogleMapsCompatible_Level8` as 611.496 m/px min resolution. Documents domain-sharding aliases `gibs-a`/`b`/`c.earthdata.nasa.gov` (note: live server now serves HTTP/2 via CloudFront). |
| `https://nasa-gibs.github.io/gibs-api-docs/map-library-usage/` | GIBS Map Library Usage & Bulk Downloading | Defines bulk downloading as `> 1,000,000` tiles within 24 hours; requests 48 h advance coordination via `earthdata-support@nasa.gov` with purpose, POC, layers, zoom levels, dates, expected load profile, and source IPs. Guidelines: `50 Mbps` sustained (~350k JPEG tiles/hr or ~150k PNG tiles/hr), max `500` concurrent threads, evenly distributed. |
| `https://www.earthdata.nasa.gov/engage/open-data-services-software/earthdata-developer-portal/gibs-api` | NASA Earthdata GIBS API portal | Provides the requested acknowledgment string: *"We acknowledge the use of imagery provided by services from NASA's Global Imagery Browse Services (GIBS), part of NASA's Earth Science Data and Information System (ESDIS)."* |
| `https://www.earthdata.nasa.gov/engage/open-data-services-software-policies/data-use-guidance` | NASA Earthdata Data Use and Citation Guidance | Unless marked with a use restriction or license, data provided from a NASA-led mission are licensed as Creative Commons Zero (CC0). Generally not copyrighted in the U.S.; factual use without implied endorsement needs no explicit permission; no false copyright claim; no liability/indemnification; NASA should be acknowledged. |
| `https://www.nasa.gov/nasa-brand-center/images-and-media/` | NASA Images and Media Usage Guidelines (updated 2026-10-27) | States NASA imagery is not described as public domain; NASA Insignia/Logotype/identifiers are protected by law. Generally not subject to copyright in the U.S.; editorial/factual commercial use allowed if it does not imply NASA endorsement. Non-U.S. copyright status and commercial release acceptance remain explicit caveats. Includes **Super Intelligence (SI)** rules prohibiting direct attribution to NASA for SI-generated outputs and prohibiting NASA insignia in SI imagery/training. |
| `https://science.nasa.gov/earth/earth-observatory/blue-marble-next-generation/` | Blue Marble: Next Generation product page (updated 2025-12-19) | Produced by Reto Stöckli, NASA Earth Observatory (NASA Goddard Space Flight Center). Monthly composites for 2004 at `500 m/px` global spatial resolution (cloud-free MODIS compositing). Requests credit: *"NASA Earth Observatory."* |

## Endpoint, layer, projection, and matrix details

### Service metadata (`WMTSCapabilities.xml`)

- **Capabilities URL:** `https://gibs.earthdata.nasa.gov/wmts/epsg3857/best/1.0.0/WMTSCapabilities.xml`
- **Service type / version:** `OGC WMTS` `1.0.0`
- **Title:** `NASA Global Imagery Browse Services for EOSDIS`
- **Provider:** `National Aeronautics and Space Administration` (`https://earthdata.nasa.gov/gibs/`)
- **Fees:** `none`
- **AccessConstraints:** `none`
- **Authentication:** None required (anonymous public endpoint)
- **Total layers advertised:** `1,337`

### Allowlisted response headers (`WMTSCapabilities.xml`, 2026-12-25)

Probed with `Origin: https://example.com` (no tile image fetched):

```text
HTTP/2 200
content-type: text/xml; charset=UTF-8
content-length: 6477927
date: Fri, 25 Dec 2026 01:14:11 GMT
strict-transport-security: max-age=31536000; includeSubDomains; preload
server: ServerTokens ProductOnly
vary: Accept-Encoding
access-control-allow-origin: *
cache-control: public, max-age=1800
x-cache: Miss from cloudfront
via: 1.1 d9e9226e7f1bd505e314379bb60fd416.cloudfront.net (CloudFront)
x-amz-cf-pop: WAW51-P3
```

Notes:
- No rate-limit headers (`x-ratelimit-*` or `retry-after`) were present on the capabilities response.
- Although the older GIBS Advanced Topics documentation states GIBS does not support HTTP/2, the live CloudFront edge responded with `HTTP/2 200`. Do not assume HTTP/1.1 domain sharding (`gibs-a`/`b`/`c`) is required, and follow `EARTH_PREVIEW.md`'s cap of `4` concurrent requests regardless.
- Individual tile response headers (`Content-Type`, `Cache-Control`, `Access-Control-Allow-Origin`, `Content-Length`) were **not probed** because no tile was requested.

### Static Blue Marble layers (`EPSG:3857`)

| Layer ID | Title | Time dimension | Format | TileMatrixSet | WGS84 bounds (`lon lat`) |
|---|---|---|---|---|---|
| **`BlueMarble_NextGeneration`** | `Blue Marble (MODIS)` | None (static) | `image/jpeg` | `GoogleMapsCompatible_Level8` | `-180 -85.051129` → `180 85.051129` |
| `BlueMarble_ShadedRelief` | `Blue Marble Shaded Relief (MODIS)` | None (static) | `image/jpeg` | `GoogleMapsCompatible_Level8` | `-180 -85.051129` → `180 85.051129` |
| `BlueMarble_ShadedRelief_Bathymetry` | `Blue Marble Shaded Relief and Bathymetry (MODIS)` | None (static) | `image/jpeg` | `GoogleMapsCompatible_Level8` | `-180 -85.051129` → `180 85.051129` |

Notes on sibling/other layers:
- `VIIRS_Black_Marble` is also advertised in `GoogleMapsCompatible_Level8` but carries a `time` dimension (`dims=1`), unlike the three static Blue Marble layers (`dims=0`).
- **REST tile URL template** (row **before** column; standard WMTS order):
  - `https://gibs.earthdata.nasa.gov/wmts/epsg3857/best/BlueMarble_NextGeneration/default/{TileMatrixSet}/{TileMatrix}/{TileRow}/{TileCol}.jpeg`
  - Alternate template also advertised in XML: `https://gibs.earthdata.nasa.gov/wmts/epsg3857/best/BlueMarble_NextGeneration/default/default/{TileMatrixSet}/{TileMatrix}/{TileRow}/{TileCol}.jpeg`
- **Native CRS bounds (`EPSG:3857`):** `-20037508.34278925 -20037508.34278925` → `20037508.34278925 20037508.34278925`.
- **Vintage / acquisition interval:** Static mosaic. Per NASA Earth Observatory, Blue Marble: Next Generation represents **2004** monthly composites; **which specific month or composite** GIBS serves in `BlueMarble_NextGeneration` is **unknown** from `WMTSCapabilities.xml` alone (not declared in XML metadata).

### TileMatrixSet: `GoogleMapsCompatible_Level8`

- **SupportedCRS:** `urn:ogc:def:crs:EPSG:6.18:3:3857`
- **WellKnownScaleSet:** `urn:ogc:def:wkss:OGC:1.0:GoogleMapsCompatible`
- **TopLeftCorner:** `-20037508.34278925 20037508.34278925`
- **Tile size:** `256 × 256` px (`image/jpeg`)
- **Resolution formula:** `ScaleDenominator × 0.00028 m` (WMTS 1.0.0 standard pixel size) at the equator; multiply by `cos(lat)` for Web Mercator ground resolution at latitude `lat` (e.g. `50.06°N`, Kraków).

| Matrix ID (`TileMatrix`) | `ScaleDenominator` | Matrix grid (`W × H` tiles) | Full mosaic (`W × H` px) | Equator (`m/px`) | At `50.06°N` (`m/px`) | vs installed NASA art |
|---:|---:|---:|---:|---:|---:|---|
| `0` | `559082264.0287178` | `1 × 1` | `256 × 256` | `156,543.03` | `100,498.29` | Coarser — **skip** |
| `1` | `279541132.0143589` | `2 × 2` | `512 × 512` | `78,271.52` | `50,249.14` | Coarser — **skip** |
| `2` | `139770566.0071794` | `4 × 4` | `1,024 × 1,024` | `39,135.76` | `25,124.57` | Coarser — **skip** |
| `3` | `69885283.00358972` | `8 × 8` | `2,048 × 2,048` | `19,567.88` | `12,562.29` | Matches `2048 × 1024` budget load — **skip** |
| `4` | `34942641.50179486` | `16 × 16` | `4,096 × 4,096` | `9,783.94` | `6,281.14` | Matches bundled `4096 × 2048` — **skip if full-res loaded** |
| `5` | `17471320.75089743` | `32 × 32` | `8,192 × 8,192` | `4,891.97` | `3,140.57` | **Sharper** than bundled `4096 × 2048` (`2×`) and original `5400 × 2700` |
| `6` | `8735660.375448715` | `64 × 64` | `16,384 × 16,384` | `2,445.98` | `1,570.29` | **Sharper** (`4×` bundled) |
| `7` | `4367830.187724357` | `128 × 128` | `32,768 × 32,768` | `1,222.99` | `785.14` | **Sharper** (`8×` bundled) |
| `8` | `2183915.093862179` | `256 × 256` | `65,536 × 65,536` | **`611.50`** | **`392.57`** | **Max native** (`16×` bundled; close to 500 m/px BMNG source) |

## Comparison against installed NASA art

From [GLOBE_RENDERING_ENGINE.md — Bundled imagery](../../architecture/GLOBE_RENDERING_ENGINE.md#bundled-imagery) and [DATA_SOURCES.md](../../legal/DATA_SOURCES.md):

| Asset | Dimensions (equirectangular) | Size on disk | Equator (`m/px`) | Lon at `50.06°N` (`m/px`) | GIBS equivalent level |
|---|---:|---:|---:|---:|---|
| Source file `world.topo.bathy.200407.3x5400x2700.jpg` (not bundled) | `5400 × 2700` | n/a | `7,421.30` | `4,764.36` | Between `z=4` and `z=5` |
| Bundled `files/globe/blue-marble.webp` (full decode) | `4096 × 2048` | `399,050 B` | `9,783.94` | `6,281.14` | **`z=4`** |
| Bundled `files/globe/blue-marble.webp` (one-image budget downscale) | `2048 × 1024` | `399,050 B` | `19,567.88` | `12,562.29` | **`z=3`** |

Operational rules to avoid redundant requests:

- **When `blue-marble.webp` is decoded at `4096 × 2048`:** Do **not** request GIBS `z=0..4`. Only `z=5..8` are sharper than the installed texture.
- **When `blue-marble.webp` is decoded at `2048 × 1024`** (per the [one image budget](../../architecture/EARTH_PREVIEW.md#imagery)): Do **not** request GIBS `z=0..3`. `z=4` provides `2×` sharper overview detail, and `z=5..8` provide `4×`–`32×` sharper detail.
- **Hard ceiling:** Stop requesting child tiles above `z=8` (`GoogleMapsCompatible_Level8`). Per `EARTH_PREVIEW.md`, at `>2×` native magnification indicate limited detail and offer Atlas / local fallback; never enlarge `611 m/px` overview imagery to airport scale.

## Required credit & attribution

- **Service acknowledgment** (per NASA Earthdata GIBS API portal):
  > We acknowledge the use of imagery provided by services from NASA's Global Imagery Browse Services (GIBS), part of NASA's Earth Science Data and Information System (ESDIS).
- **Dataset credit** (per NASA Earth Observatory Blue Marble: Next Generation page):
  > Blue Marble: Next Generation — NASA Earth Observatory (Reto Stöckli, NASA Goddard Space Flight Center)
- **Endorsement rule:** Do not imply NASA endorses Tripventory. Do not display NASA insignia (Meatball, Worm, or Seal).
- **Attribution visibility:** Show whenever the layer is active (Settings → About already carries the bundled NASA attribution; any live GIBS layer must surface the GIBS acknowledgment).

## Quotas, rate limits, and availability

- **Interactive per-IP / per-app rate limits:** **Unknown** (not published in `WMTSCapabilities.xml` or GIBS docs; no `X-RateLimit-*` headers returned).
- **Bulk download policy** (published in `map-library-usage/`): `> 1,000,000` tiles within 24 hours requires 48 h advance coordination via `earthdata-support@nasa.gov`. Recommended ceilings for coordinated bulk jobs: `50 Mbps` sustained (~350k JPEG tiles/hr or ~150k PNG tiles/hr), max `500` concurrent threads, evenly distributed.
- **SLA / uptime:** **Unknown** (no uptime SLA published; client must handle timeouts, 429 `Retry-After`, and 401/403 session disables per `EARTH_PREVIEW.md`).
- **Client concurrency:** Follow Tripventory's stricter cap of **`4` concurrent requests**, visible tiles only, no speculative prefetch, no automatic retries.

## Permission matrix per use

Per [EARTH_PREVIEW.md — Imagery](../../architecture/EARTH_PREVIEW.md#imagery), `unknown` or `denied` disables that use.

| Use | `BlueMarble_NextGeneration` (live WMTS) | Basis & caveats |
|---|---|---|
| **display** (direct online interactive viewing) | **Unknown / conditional** — *allowed in principle* under U.S. copyright rules / CC0 guidance with attribution and no implied endorsement, **pending** owner acceptance of NASA's terms for commercial release (per `DATA_SOURCES.md`), non-U.S. copyright check, and live tile-level CORS/header verification. | `WMTSCapabilities.xml`: `Fees: none`, `AccessConstraints: none`. Brand Center limits its statement to *"generally not subject to copyright in the United States"* and prohibits implied endorsement. Earthdata Data Use Guidance states NASA-led mission data are CC0 unless restricted. |
| **3D sampling** (local/runtime texture map) | **Allow (data)** / **conditional (live service)** — NASA Media Guidelines and Data Use Guidance explicitly permit *"texture maps"* for 3D models with credit and no endorsement; live tile sampling depends on the same commercial/non-U.S. acceptance as `display`. | Already used locally via bundled `blue-marble.webp` (July 2004 BMNG). |
| **memory** (in-session LRU cache) | **Conditional** (only when `display` is enabled; subject to the shared 48/64 MiB one-image budget). | Standard transient viewing cache; no persistent storage implied. |
| **disk** (persistent cache / offline storage) | **Disabled (unknown)** | Default no disk per `EARTH_PREVIEW.md`. Bulk-downloading policy governs planned `>1M` tile fetches (not general mobile persistent caching), and exact HTTP `Cache-Control` on tile responses was not probed. |
| **region** (clipped offline pack) | **Unknown / disabled** — do not scrape live WMTS into packs. If higher-resolution static Blue Marble is ever needed offline, download official source sheets directly rather than scraping GIBS tiles. | Bulk policy asks for coordination at `>1M` tiles/24 h; Tripventory policy forbids scraping WMTS/WMS into packs. |
| **modified video** (export with credit) | **Unknown / disabled** for live tile fetches. | `EARTH_PREVIEW.md` forbids fetching tiles while rendering. If exporting video using NASA imagery, use **local cleared assets** (e.g. bundled `blue-marble.webp`) with readable credit, not live WMTS tiles. Also obey Brand Center's SI rules if any SI/AI-generated content is ever involved. |

## Reproducible metadata checks

All probes used bounded read-only metadata/header requests (zero raster tiles fetched):

```bash
# Capabilities headers (with Origin for CORS) + XML download
curl -sS -D /tmp/gibs_headers.txt -o /tmp/gibs_wmts.xml --max-time 30 \
  -H "Origin: https://example.com" \
  "https://gibs.earthdata.nasa.gov/wmts/epsg3857/best/1.0.0/WMTSCapabilities.xml"

# Inspect allowlisted headers (status, content-type/length, CORS, cache-control, HSTS, CloudFront)
# and extract ServiceIdentification, BlueMarble_* layers, and GoogleMapsCompatible_Level8 matrices
# locally with Python xml.etree.ElementTree (never print raw XML, Set-Cookie, or credentials).
```

*(Note: during this session the temporary files were written under `/private/var/folders/s7/90y9j_ts35l7ylshymg_3w0m0000gn/T/opencode/` and were not added to Git.)*

## Unknowns left unverified

1. **Live tile response headers & sizes:** No raster tile (`*.jpeg`) was fetched in this check, so per-tile `Access-Control-Allow-Origin`, `Cache-Control`, `ETag`, `Content-Type`, and typical byte size remain **unknown**.
2. **Exact Blue Marble composite month/vintage served by GIBS `BlueMarble_NextGeneration`:** Not declared in `WMTSCapabilities.xml` (underlying BMNG dataset spans monthly 2004 composites).
3. **Interactive per-IP / per-app rate limits and throttling behavior:** Not published by NASA GIBS.
4. **Non-U.S. copyright treatment & commercial release sign-off:** NASA Brand Center notes U.S. copyright status specifically; Earthdata Data Use Guidance cites CC0 for NASA-led mission data unless restricted. Owner acceptance of NASA terms before commercial release remains tracked in `docs/legal/DATA_SOURCES.md`.
5. **Whether any NASA third-party component exists inside `BlueMarble_NextGeneration`:** NASA Earth Observatory credits Reto Stöckli / MODIS (NASA-led), but `WMTSCapabilities.xml` itself carries no per-layer licence URL.

## Recommendation for TV-1225

- Register `BlueMarble_NextGeneration` (`GoogleMapsCompatible_Level8`, `EPSG:3857`, `image/jpeg`, `default` style, static/no-time-dimension) as a **candidate overview provider** with:
  - Minimum useful zoom **`z=5`** (when bundled `4096 × 2048` `blue-marble.webp` is loaded) or **`z=4`** (when loaded at `2048 × 1024` under the one-image budget).
  - Maximum native zoom **`z=8`** (`611.50 m/px` equator). Stop requesting children beyond `z=8`.
  - Default **disabled** until owner confirms commercial/non-U.S. terms (aligned with `DATA_SOURCES.md`) and a bounded tile-header check confirms tile CORS/cache headers at runtime.
  - Persistent `disk` cache, `region` packing, and live `modified video` export remain **disabled**.
  - Concurrency cap `4`, visible tiles only, no speculative prefetch, no automatic retries, explicit GIBS + Earth Observatory credit when active.
