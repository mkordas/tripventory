# Poland aerial imagery research (GUGiK / Geoportal)

**Ticket:** TV-1221
**Checked date:** 2026-12-24
**Contract:** [EARTH_PREVIEW.md — Imagery](../../architecture/EARTH_PREVIEW.md#imagery)
**Downstream consumers:** TV-1225 (source registry allowlist), TV-1235 (local region preparation from authorized files)

## Summary

GUGiK publishes Polish aerial orthophotomap imagery through two legally and technically distinct paths that must not be conflated:

1. **Downloadable PZGIK open-data sheets (`opendata.geoportal.gov.pl`):** Free of charge without fee or licence under *Prawo geodezyjne i kartograficzne* art. 40a ust. 2 pkt 1 lit. e. Highest current Kraków coverage checked on 2026-12-24 is **0.05 m/px RGB** (`2025-04-28` capture, `PL-1992` / `EPSG:2180`, ~648 MiB–1 GB per sheet). Best suited for **offline local region preparation** (TV-1235). No CORS header (`Content-Disposition: attachment`).
2. **Live OGC viewing services (`mapy.geoportal.gov.pl`):**
   - `WMTS/StandardResolution` is the **only** checked service exposing `EPSG:3857` pre-tiled matrices (`EPSG:3857:0`–`EPSG:3857:19`, 256×256 JPEG, `Access-Control-Allow-Origin: *`). However, its `Fees` clause requires unrestricted acceptance of the Geoportal Regulamin (which GUGiK may amend unilaterally at any time under § 4(2)), rate limits are unpublished (**unknown**), and tile matrix widths/heights are clipped to Poland's bounds (`TileMatrixLimits`). Status: **conditional / downloads-preferred pending owner confirmation of Regulamin acceptance**.
   - `WMTS/HighResolution` does **not** expose `EPSG:3857` (only `EPSG:2180` and `EPSG:4326`, 512×512 JPEG) and explicitly prohibits automated harvesting. Status: **technically unsupported for direct Web Mercator tiles; disabled**.
   - `WMS/StandardResolution` exposes `EPSG:3857` and `Access-Control-Allow-Origin: *` (also `Access-Control-Allow-Credentials: true`), but is dynamic WMS (not pre-tiled) and explicitly prohibits automated harvesting. Status: **denied for caching/packs; not selected over WMTS**.
   - `WMS/TrueOrtho` lists `EPSG:3857` on the root service wrapper only; its actual `PrawdziwaOrtofotomapa` and `Skorowidze` layers advertise `EPSG:2180` only. WMS child layers inherit parent CRS declarations by [OGC WMS 1.3.0 §7.2.4.6.7 and Annex E](https://docs.ogc.org/is/06-042/06-042.pdf). Therefore Web Mercator GetMap is advertised by inheritance but was not actually probed; status: **unknown / disabled for the current tiled implementation**, not a proven CRS rejection.
   - `WFS/Skorowidze` (sheet index) sends **no** `Access-Control-Allow-Origin` header. Tooling/metadata lookup only.

Per [EARTH_PREVIEW.md](../../architecture/EARTH_PREVIEW.md#imagery), absent explicit permission or with unknown terms, the corresponding live use remains disabled. Do not scrape WMS or WMTS into an offline pack.

## Authoritative sources checked (2026-12-24)

| Source URL | Role | Key supported fact |
|---|---|---|
| `https://www.geoportal.gov.pl/pl/dane/ortofotomapa-orto/` | GUGiK Orthophotomap product page | Urban classical ortho at 0.05 m/px (2-year cycle), rural 0.10 m/px (5-year cycle), ARiMR 0.25 m/px (2-year cycle). Lists WMS/WMTS/WFS/WCS endpoints. States orthophotomap is free to download and usable for any purpose (*"bezpłatnie do pobrania i możliwa do dowolnego wykorzystania"*). |
| `https://www.geoportal.gov.pl/pl/usluga/uslugi-przegladania-wms-i-wmts/` | GUGiK WMS/WMTS service catalogue | Lists `StandardResolution`, `HighResolution`, `StandardResolutionTime`, `TrueOrtho`, `SkorowidzeWgAktualnosci`, `SkorowidzeWgRozdzielczosci`, `SkorowidzePrawdziwejOrtofotomapy`. |
| `https://www.geoportal.gov.pl/pl/o-geoportalu/regulamin/` | Geoportal Terms (effective 2024-07-08) | § 3(1) cites art. 4 ust. 2 of the Polish Copyright Act (excluded from copyright protection). § 3(2) allows publication of Service materials provided the source of origin is stated (*"pod warunkiem umieszczenia informacji o źródle pochodzenia"*). § 3(3)–(4), § 4(4) disclaim accuracy and liability. § 4(2) allows unilateral amendment without notice. |
| `https://www.gov.pl/web/gugik/dane-udostepniane-bez-platnie-do-pobrania-z-serwisu-wwwgeoportalgovpl` | GUGiK open-data notice | Orthophotomap (ORTO) is provided free of charge without submitting an application, pursuant to art. 40a ust. 2 of *Prawo geodezyjne i kartograficzne*. |
| `https://eli.gov.pl/api/acts/DU/2026/1389/text.pdf` | Current statutory consolidated text (*Prawo geodezyjne i kartograficzne*, Dz.U. 2026 poz. 1389, legal status 2026-09-17) | Art. 40a ust. 2 pkt 1 lit. e exempts orthophotomap datasets from fees (p. 33); art. 40c ust. 5 exempts these materials from licence issuance and ust. 3 requires source credit in published works (p. 35). |
| `https://mapy.geoportal.gov.pl/wss/service/PZGIK/ORTO/WMTS/StandardResolution?SERVICE=WMTS&REQUEST=GetCapabilities` | Live WMTS GetCapabilities | Layer `ORTOFOTOMAPA`, `image/jpeg`, `EPSG:3857` (20 matrices `0`–`19`, 256×256), `EPSG:2180`, `EPSG:4326` (512×512). `WGS84BoundingBox`: `13.800 48.800` → `24.400 55.000`. |
| `https://mapy.geoportal.gov.pl/wss/service/PZGIK/ORTO/WMTS/HighResolution?SERVICE=WMTS&REQUEST=GetCapabilities` | Live WMTS GetCapabilities | Layer `ORTOFOTOMAPA`, `image/jpeg`, `EPSG:2180` and `EPSG:4326` only (512×512). **No `EPSG:3857`.** Explicitly bans harvesting. |
| `https://mapy.geoportal.gov.pl/wss/service/PZGIK/ORTO/WMS/StandardResolution?SERVICE=WMS&REQUEST=GetCapabilities` | Live WMS GetCapabilities | Layer `Raster`, supports `EPSG:3857`, `EPSG:2180`, `EPSG:4326`, `CRS:84`, `EPSG:2176`–`2179`. Explicitly bans harvesting. |
| `https://mapy.geoportal.gov.pl/wss/service/PZGIK/ORTO/WMS/TrueOrtho?SERVICE=WMS&REQUEST=GetCapabilities` | Live WMS GetCapabilities | Data layer `PrawdziwaOrtofotomapa` and index `Skorowidze` explicitly list `EPSG:2180`; parent CRS declarations are inherited. Actual Web Mercator GetMap remains untested. |
| `https://mapy.geoportal.gov.pl/wss/service/PZGIK/ORTO/WFS/Skorowidze?SERVICE=WFS&REQUEST=GetCapabilities` | Live WFS GetCapabilities | 49 FeatureTypes through `gugik:SkorowidzOrtofomapy2026`, default CRS `urn:ogc:def:crs:EPSG::2180`. |
| `https://mapy.geoportal.gov.pl/wss/service/PZGIK/ORTO/WMS/SkorowidzeWgAktualnosci?SERVICE=WMS&REQUEST=GetCapabilities` | Live sheet-index WMS | Exposes `SkorowidzeOrtofotomapy2026`, `2025`, `2024`, `Starsze` (and matching `Zasiegi` layers). `GetFeatureInfo` returns sheet ID, capture date (`aktualnosc`), PZGIK acceptance date (`dt_pzgik`), pixel size, CRS, and download URL. |

## Data reuse vs. embedding the service

| Dimension | Downloaded open-data GeoTIFF sheets (`opendata.geoportal.gov.pl`) | Live viewing services (`mapy.geoportal.gov.pl`) |
|---|---|---|
| Legal basis | *Prawo geodezyjne i kartograficzne* art. 40a ust. 2 pkt 1 lit. e (no fee, no licence issued) | Geoportal Regulamin (2024-07-08) + per-service `GetCapabilities` `Fees` / `AccessConstraints` |
| Harvesting / bulk fetch | Direct per-sheet open-data download is the intended distribution path | **Explicitly prohibited** in `WMTS/HighResolution` and `WMS/StandardResolution` `AccessConstraints` (*"z wyłączeniem automatycznego pobierania i kolekcjonowania obrazów … (tzw. harvesting)"*). `WMTS/StandardResolution` states `brak ograniczeń` in XML but binds users to the Regulamin. |
| Required credit | Source attribution required when publishing materials (art. 40c ust. 3; *Regulamin* § 3(2)): e.g. `Źródło: Główny Urząd Geodezji i Kartografii (geoportal.gov.pl)` | Same source attribution (*Regulamin* § 3(2)). Exact verbatim format is not mandated (**unknown**). |
| CORS (`Origin: https://example.com`) | **Absent** (no `Access-Control-Allow-Origin` header; `Content-Disposition: attachment`) | `WMTS/StandardResolution`: `*` · `WMTS/HighResolution`: `*` · `WMS/StandardResolution`: `*` + `Access-Control-Allow-Credentials: true` · `WMS/TrueOrtho`: `*` · `WFS/Skorowidze`: **absent** |
| Cookies / WAF headers | Sets `TS01a5e83e` cookie on `.opendata.geoportal.gov.pl` | Sets `gahLaQu1eeYooCu` (`HttpOnly; Secure`) and `TS017e0801` on `.mapy.geoportal.gov.pl`. Clients must not forward cookies, user IDs, or account headers. |
| Rate limits | **Unknown** (not published) | **Unknown** (not published) |
| SLA / uptime / unilateral change | No accuracy/availability warranty | Regulamin § 4(2) permits unilateral changes without notice; no SLA published |

## Service technical details & CORS probe (2026-12-24)

| Endpoint | CRS / TileMatrixSet | Format / tile size | Bounds (WGS84) | Max scale / resolution | `Access-Control-Allow-Origin` | `AccessConstraints` (summary) |
|---|---|---|---|---|---|---|
| `.../ORTO/WMTS/StandardResolution` | `EPSG:3857` (20 levels: `0`–`19`), `EPSG:2180` (17), `EPSG:4326` (17) | `image/jpeg`, 256×256 (`EPSG:3857`); 512×512 (`2180`/`4326`) | `13.800, 48.800` → `24.400, 55.000` | `EPSG:3857:19`: SD `1066.3648` (~0.299 m/px equator; ~0.192 m/px at 50.06°N) | `*` | `brak ograniczeń`; `Fees` requires accepting Geoportal Regulamin |
| `.../ORTO/WMTS/HighResolution` | `EPSG:2180` (17), `EPSG:4326` (17) — **no `EPSG:3857`** | `image/jpeg`, 512×512 | `13.800, 48.800` → `24.400, 55.000` | `EPSG:2180:16`: SD `236.2356` (~0.066 m/px) | `*` | Free, **no automated harvesting**; compilation/derived info allowed |
| `.../ORTO/WMS/StandardResolution` | `CRS:84`, `EPSG:4326`, `EPSG:2180`, `EPSG:2176`–`2179`, `EPSG:3857` | Dynamic WMS (`Raster`) | Poland | Source-dependent | `*` (+ `Access-Control-Allow-Credentials: true`) | Free, **no automated harvesting**; compilation/derived info allowed |
| `.../ORTO/WMS/TrueOrtho` | Root: `2180`/`4326`/`3857`; `PrawdziwaOrtofotomapa`: explicitly `2180`, inherits parent CRS; actual 3857 GetMap untested | Dynamic WMS | Poland (selected areas) | **Unknown** (not checked per sheet) | `*` | `NONE` |
| `.../ORTO/WFS/Skorowidze` | Default `EPSG:2180` | WFS 2.0.0 GML | Poland | N/A (index) | **None** | N/A (index) |

`WMTS/StandardResolution` `EPSG:3857` matrix origin and clipping notes:

- `TopLeftCorner`: `-20037508.342787 20037508.342787` (standard Web Mercator origin).
- `MatrixWidth` / `MatrixHeight` are **not** global `2^z × 2^z`; they are clipped to Poland's upper-right edge (`MaxTileCol + 1`, `MaxTileRow + 1`), e.g.:
  - `EPSG:3857:0`: Grid `1×1`, limits row `0..0`, col `0..0`
  - `EPSG:3857:1`: Grid `2×1`, limits row `0..0`, col `1..1`
  - `EPSG:3857:17`: Grid `74531×45062`, limits row `41531..45061`, col `70565..74530`
  - `EPSG:3857:18`: Grid `149062×90123`, limits row `83063..90122`, col `141131..149061`
  - `EPSG:3857:19`: Grid `298124×180246`, limits row `166126..180245`, col `282263..298123`
- Note for TV-1226: tile coordinate indices (`TileRow`/`TileCol`) use the standard global Web Mercator numbering, restricted to `TileMatrixLimits`.

## Sheet-index inspection (real footprints and unavailable cases)

Inspected on **2026-12-24** via `WFS/Skorowidze` (`WFS 2.0.0 GetFeature`) and `WMS/SkorowidzeWgAktualnosci` (`WMS 1.1.1 GetFeatureInfo` for exact `aktualnosc` / `dt_pzgik` dates and `EPSG:4326` bounding boxes).

Coordinate order matters: the documented EPSG:4326 footprint boxes use **longitude, latitude**, as returned by the WMS 1.1.1 inspection, while the WFS 2.0.0 query with `urn:ogc:def:crs:EPSG::4326` below uses **latitude, longitude** in BBOX. EPSG:2180 envelopes below use **northing (x), easting (y)** in metres, as defined for PL-1992 in the [Polish spatial reference system regulation (consolidated 2024)](https://eli.gov.pl/api/acts/DU/2024/342/text.html). Convert deliberately when handing these to a conventional GIS easting/northing API; do not transpose the recorded metadata itself. See also [OGC WMS 1.3.0 §6.7.3](https://docs.ogc.org/is/06-042/06-042.pdf) for CRS axis order.

### 1. Real footprint — KRK (Kraków John Paul II International Airport, Balice)

- **Query point:** `50.0777° N, 19.7848° E`
- **2025 sheet (latest available):**
  - `godlo`: `M-34-64-D-c-1-2`
  - **Capture date (`aktualnosc`):** `2025-04-28` (`dt_pzgik`: `2025-11-07`)
  - **Native resolution:** `0.05` m/px (`RGB`, digital aerial photo, archive module `1:5000`, `nr_zglosz`: `GK-FOTO.6201.5.2025`)
  - **Native CRS:** `PL-1992` (`EPSG:2180`)
  - **EPSG:4326 footprint box:** `19.781250, 50.062500` → `19.812500, 50.083334`
  - **EPSG:2180 footprint envelope:** `244207.66, 555875.98` → `246547.21, 558136.18`
  - **Download URL:** `https://opendata.geoportal.gov.pl/ortofotomapa/83139/83139_1483325_M-34-64-D-c-1-2.tif`
  - **File size:** index lists `1039` MB; HTTP `HEAD` returned `Content-Length: 679276890` bytes (~647.8 MiB), `Last-Modified: Sat, 30 May 2026 01:15:54 GMT`, `Content-Disposition: attachment`, no `Access-Control-Allow-Origin` header.
- **2024 sheets (fallback / earlier cycle):**
  - `M-34-64-D-c-1-2`, `aktualnosc`: `2024-07-30` (`dt_pzgik`: `2025-04-14`), `0.25` m/px, `RGB` (43 MB listed) and `CIR` (44 MB listed), `nr_zglosz`: `DFT.7201.014.2024`.
- **2026 sheet:** unavailable (`numberReturned="0"`).

### 2. Real footprint — Kraków attraction (Wawel Royal Castle)

- **Query point:** `50.0540° N, 19.9354° E`
- **2025 sheet (latest available):**
  - `godlo`: `M-34-64-D-d-1-4`
  - **Capture date (`aktualnosc`):** `2025-04-28` (`dt_pzgik`: `2025-11-07`)
  - **Native resolution:** `0.05` m/px (`RGB`, digital aerial photo, archive module `1:5000`, `nr_zglosz`: `GK-FOTO.6201.5.2025`)
  - **Native CRS:** `PL-1992` (`EPSG:2180`)
  - **EPSG:4326 footprint box:** `19.906250, 50.041666` → `19.937500, 50.062500`
  - **EPSG:2180 footprint envelope:** `241992.96, 564844.11` → `244336.24, 567109.13`
  - **Download URL:** `https://opendata.geoportal.gov.pl/ortofotomapa/83139/83139_1483340_M-34-64-D-d-1-4.tif`
  - **File size:** index lists `1072` MB (HTTP `HEAD` not probed for this sheet; size on disk **unknown**).
- **2024 sheets (fallback / earlier cycle):**
  - `M-34-64-D-d-1-4`, `aktualnosc`: `2024-06-21` (`dt_pzgik`: `2025-04-14`), `0.25` m/px, `RGB` (45 MB listed) and `CIR` (47 MB listed), `nr_zglosz`: `DFT.7201.014.2024`.
- **2026 sheet:** unavailable (`numberReturned="0"`).

### 3. Unavailable cases

1. **Outside Poland — Bratislava Airport (`BTS`, `48.1702° N, 17.2127° E`):**
   - `WFS/Skorowidze` returned `numberReturned="0"` for `gugik:SkorowidzOrtofomapy2026`, `2025`, and `2024`.
   - `WMS/SkorowidzeWgAktualnosci` `GetFeatureInfo` returned empty results (no sheet records) for all three layers.
2. **2026 vintage in Kraków (KRK & Wawel):**
   - `gugik:SkorowidzOrtofomapy2026` returned `numberReturned="0"` for both KRK and Wawel as of 2026-12-24.
3. **`WMTS/HighResolution` direct Web Mercator (`EPSG:3857`) display:**
   - Not advertised in `WMTS/HighResolution` `GetCapabilities` (`EPSG:2180` and `EPSG:4326` only).

## Permission matrix per use

Per [EARTH_PREVIEW.md — Imagery](../../architecture/EARTH_PREVIEW.md#imagery), `unknown` or `denied` disables that use.

| Use | Downloaded open-data sheets (`opendata.geoportal.gov.pl`) | `WMTS/StandardResolution` (live) | `WMTS/HighResolution` / `WMS/StandardResolution` (live) |
|---|---|---|---|
| **display** (direct online viewing) | N/A (offline files) | **Unknown / conditional** — technically fits `EPSG:3857` + CORS `*`, but requires accepting unilaterally changeable Regulamin; rate limits unknown | **Disabled for current tiled implementation** (`HighResolution`: no 3857 matrices; `WMS/StandardResolution`: dynamic WMS not selected). This is a technical choice, not a blanket legal display prohibition. |
| **3D sampling** (local texture) | **Permitted** with source credit (`art. 40a ust. 2 pkt 1 lit. e`, Regulamin § 3(2)) | **Disabled** (no offline extraction / pack right confirmed) | **Unknown / disabled** (no live imagery-texture harvesting) |
| **memory** (in-session LRU cache) | **Permitted** (local asset) | **Conditional** (only if online display is enabled; default no disk) | **Unknown / disabled** (ordinary transient cache permission has not been independently established) |
| **disk** (persistent cache / download) | **Permitted** (intended download flow; keep bulk files outside Git) | **Disabled** (default no disk; no explicit persistent-cache grant) | **Denied** (harvesting prohibited) |
| **region** (clipped pack in TV-1235) | **Permitted** (reproject `PL-1992` → `EPSG:3857` offline, retain credit) | **Denied** (never scrape WMTS/WMS into a pack) | **Denied** (harvesting prohibited) |
| **modified video** (export with credit) | **Permitted** with attribution per GUGiK page + Regulamin § 3(2); verify final commercial/editorial credit text before release | **Disabled** (no fetching tiles while rendering; no explicit video-export grant for live service tiles) | **Unknown / disabled** (no explicit live tile-video grant; harvesting prohibited) |

## Recommendation for TV-1225 and TV-1235

- **TV-1225 (source registry):** Treat GUGiK as **downloads-only** by default for now. Do **not** enable `WMTS/HighResolution`, `WMS/StandardResolution`, or `WMS/TrueOrtho` in the current direct tiled display pipeline. This preserves the default denial without claiming that all WMS display is legally prohibited. Only enable `WMTS/StandardResolution` online if the owner explicitly accepts Geoportal's Regulamin (§ 4(2) unilateral change clause) and the unpublished rate-limit risk; otherwise leave online Polish aerial viewing pending and fall back to installed imagery / Atlas or an authorized local region pack.
- **TV-1235 (local region preparation):** Consume downloaded `PL-1992` (`EPSG:2180`) GeoTIFF sheets from `opendata.geoportal.gov.pl` (e.g., `M-34-64-D-c-1-2` for KRK and `M-34-64-D-d-1-4` for Wawel, 2025 `0.05 m/px RGB`), clip to the target AOI, reproject to `EPSG:3857`, preserve credit `Źródło: Główny Urząd Geodezji i Kartografii (geoportal.gov.pl)`, and keep all downloaded files and generated packs outside Git.

## Reproducible metadata checks

All probes used bounded read-only metadata/header requests (no GeoTIFF downloads):

```bash
# CORS + GetCapabilities (WMTS StandardResolution)
curl -sS -D - -o /dev/null --max-time 15 -H "Origin: https://example.com" \
  "https://mapy.geoportal.gov.pl/wss/service/PZGIK/ORTO/WMTS/StandardResolution?SERVICE=WMTS&REQUEST=GetCapabilities"

# Sheet index WFS query for KRK (2025): BBOX south,west,north,east (lat,lon)
curl -sS --max-time 20 \
  "https://mapy.geoportal.gov.pl/wss/service/PZGIK/ORTO/WFS/Skorowidze?SERVICE=WFS&VERSION=2.0.0&REQUEST=GetFeature&TYPENAMES=gugik:SkorowidzOrtofomapy2025&BBOX=50.0772,19.7843,50.0782,19.7853,urn:ogc:def:crs:EPSG::4326&COUNT=5"

# Open-data GeoTIFF header check (CORS + Content-Length only, no body download)
curl -sS -I --max-time 15 -H "Origin: https://example.com" \
  "https://opendata.geoportal.gov.pl/ortofotomapa/83139/83139_1483325_M-34-64-D-c-1-2.tif"
```

## Unknowns left unverified

- Published rate limits / quotas for `mapy.geoportal.gov.pl` and `opendata.geoportal.gov.pl`.
- Exact verbatim attribution string template beyond Regulamin § 3(2)'s *"informacja o źródle pochodzenia"*.
- Actual HTTP `Content-Length` of Wawel's 2025 GeoTIFF (`83139_1483340_M-34-64-D-d-1-4.tif`).
- `WMS/TrueOrtho` coverage specifically over KRK and Wawel (not queried; inherited `EPSG:3857` is advertised but real availability is untested).
- Whether GUGiK's live `WMTS/StandardResolution` tiles accept cross-origin anonymous browser requests without WAF challenges at sustained interactive pan rates.

## Independent metadata review (2026-12-25 UTC+01)

- Independently reopened both GUGiK orthophotomap product and open-data notice pages (HTTP 200); confirmed the stated free download/reuse and statutory basis citations.
- Re-read the current Geoportal terms and two live WMTS capability documents: both HTTP 200/CORS `*`; StandardResolution lists 2180/4326/3857 with no access constraint stated, HighResolution lists only 2180/4326 and explicitly prohibits harvesting.
- Replayed bounded 2025 WFS index point searches using the documented query parameters: KRK returned exactly one sheet `M-34-64-D-c-1-2` at 0.05 m/px; Wawel one `M-34-64-D-d-1-4` at 0.05 m/px; BTS returned zero. No map tiles or GeoTIFFs were fetched.
- Corrected the distinction between WMS CRS inheritance, current implementation compatibility, and permission to reuse imagery. No live service was enabled; unknown uses remain disabled.
