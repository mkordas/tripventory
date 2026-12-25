# Spain aerial imagery research (IGN / CNIG / PNOA)

**Ticket:** TV-1222
**Checked date:** 2026-12-25
**Contract:** [EARTH_PREVIEW.md — Imagery](../../architecture/EARTH_PREVIEW.md#imagery)
**Downstream consumers:** TV-1225 (source registry allowlist), TV-1235 (local region preparation from authorized files)

## Summary

Spain's Instituto Geográfico Nacional (IGN) and Centro Nacional de Información Geográfica (CNIG) publish PNOA Máxima Actualidad (PNOA MA) aerial orthophotomaps through two distinct channels that must be qualified separately:

1. **Downloadable PNOA Máxima Actualidad COG sheets (`centrodedescargas.cnig.es`, product series `02211`):**
   - Free of charge under **Orden FOM/2807/2015** (BOE 2015-12-26) and the **IGN licence of use** (`Condiciones_licenciaUso_IGN.pdf`), explicitly compatible with **CC BY 4.0**, subject to mandatory source attribution (`PNOA 2024 CC-BY 4.0 scne.es` for unmodified data; `Obra derivada de PNOA 2024 CC-BY 4.0 scne.es` for derived works).
   - Distributed per official **MTN25 (1:25,000)** sheet in **COG (Cloud Optimized GeoTIFF)** format alongside `.XML` metadata and `.ZIP` footprint shapefile (recording per-pixel capture date and geometric resolution), in **ETRS89 / UTM zone 30N (`EPSG:25830`)** for mainland Alicante (peninsula, Balearics, Ceuta, Melilla use ETRS89; Canaries use REGCAN95).
   - **Comunitat Valenciana (including ALC and Alicante city):** published **2026-02-16** from **2024** flights at **0.25 m/px** native resolution.
   - Exact MTN25 sheets: **`0893-2` (El Altet)** for ALC Airport (`38.2822° N, 0.5582° W`) and **`0872-3` (Alicante/Alacant)** for Alicante city center (`38.3452° N, 0.4810° W`).
   - Best suited for **offline local region preparation** (TV-1235). Direct byte-level COG headers (`Content-Length`, internal IFD/overviews, day-level `.ZIP` dates) could **not** be fetched from this environment (`HTTP=000` on CNIG `buscar.do`) and remain **unknown** until retrieved locally in TV-1235.

2. **Live OGC viewing services (`www.ign.es`):**
   - **WMTS (`https://www.ign.es/wmts/pnoa-ma`):**
     - **Layer:** `OI.OrthoimageCoverage` (`image/jpeg`, `image/png`, 256×256 tiles).
     - **Projection:** exposes both `EPSG:3857` (21 levels: `0`–`20`) and `GoogleMapsCompatible` (plus `EPSG:4326`, `EPSG:4258`, `InspireCRS84Quad`, `EPSG:25828`–`25831`, `EPSG:32628`).
     - **Scale & native resolution:** Sentinel-2 (10 m/px, semi-annual) below ~1:70,000; PNOA MA (`0.25 m/px` over ALC and Alicante city; `0.50 m/px` in some regions) above ~1:70,000. Tiles are pre-generated in JPEG up to level **19** (~1:1,000; ~0.234 m/px at 38.28°N); level 20 is declared in the matrix set and returned dynamically (`last-modified` matched request time).
     - **Terms & attribution:** `Fees: No se aplican condiciones`; `AccessConstraints: CC BY 4.0 scne.es`. **Exception flagged:** WMTS `Abstract` notes **Melilla** uses *Pléiades Neo © Airbus DS (2022)* — do **not** assume CC BY 4.0 covers Melilla without separate verification.
     - **CORS & cookies:** `Access-Control-Allow-Origin: *`, Cloudflare CDN (`cache-control: public, max-age=31536000`), **no `Set-Cookie`** on GetCapabilities or GetTile probes.
     - **Outside-Spain behavior (important):** requesting a tile over Bratislava (`BTS`, z=16) returned **`HTTP/2 200` `image/jpeg` (1,240 bytes)**, not `404`/`204`. Callers must clip requests to Spain's coverage bounds (`-19.00, 27.00` → `5.00, 44.00` or finer polygon) rather than relying on HTTP errors to detect missing coverage.
     - **Rate limits / SLA:** unpublished (**unknown**).
     - **Status:** **qualified for anonymous online 2D Web Mercator viewing (`EPSG:3857`)** with mandatory visible attribution (`CC BY 4.0 scne.es` / `PNOA 2024 CC-BY 4.0 scne.es`), coverage-bounds clipping, max zoom cap at level 19, and no disk caching / no bulk harvesting into offline packs (per [EARTH_PREVIEW.md](../../architecture/EARTH_PREVIEW.md#imagery)).
   - **WMS-INSPIRE (`https://www.ign.es/wms-inspire/pnoa-ma`):**
     - Exposes `OI.OrthoimageCoverage`, `OI.MosaicElement` (acquisition-date & resolution polygons via `GetFeatureInfo`), and `fondo` (NASA MODIS global background).
     - `Access-Control-Allow-Origin: *`, **no `Set-Cookie`**, `Fees: No se aplican condiciones`, `AccessConstraints: CC BY 4.0 scne.es`.
     - Dynamic WMS is **not** selected for direct tiled display (WMTS is strictly preferred for caching/tiling), but `OI.MosaicElement` `GetFeatureInfo` is useful for metadata inspection.

Per [EARTH_PREVIEW.md](../../architecture/EARTH_PREVIEW.md#imagery), absent explicit permission or with unknown terms, the corresponding use remains disabled. Do not scrape WMS or WMTS into an offline pack.

## Authoritative sources checked (2026-12-25)

| Source URL | Role | Key supported fact |
|---|---|---|
| `https://pnoa.ign.es/pnoa-imagen/ortofotos-pnoa-maxima-actualidad` | PNOA MA product page | Triennial national cycle; most recent definitive orthophotos published as COG on MTN25 (1:25,000) sheets via CNIG Centro de Descargas and via WMS/WMTS. Urban areas with published *Ortoimágenes Verdaderas* replace standard PNOA MA in web services. |
| `https://pnoa.ign.es/pnoa-imagen/visualizadores-y-servicios-web` | PNOA web services catalogue | `pnoa-ma` serves Sentinel-2 below 1:70,000 and PNOA MA above; JPEG tiles pre-generated up to level 19 (~1:1,000) in `EPSG:3857`. Lists WMS, WMTS, provisional WMS, historical WMS, and 3D Tiles endpoints. |
| `https://centrodedescargas.cnig.es/CentroDescargas/politica-datos` | CNIG data policy | Governed by *Orden FOM/2807/2015* (State holds IP; implicit acceptance on use of products, services, and derivatives). Implemented via IGN licence compatible with **CC BY 4.0**; free for any legitimate purpose with mandatory origin/ownership attribution. |
| `https://www.ign.es/resources/licencia/Condiciones_licenciaUso_IGN.pdf` | IGN licence PDF (Orden FOM/2807/2015) | Authorizes CC BY 4.0 reuse (`creativecommons.org/licenses/by/4.0/`). Clause 1: unmodified format `<product> <date> CC-BY 4.0 <producer>`. Clause 2: unmodified services use coupled-data formula or `<AccessConstraints>`. Clause 3 *Cuarto*: abbreviated `CC-BY 4.0 <producer> <date>`. Clause 4: derived works prefix `Obra derivada de `. Clauses 5–6: modified datasets/services must also include attribution in `abstract`, `lineage`, and `AccessConstraints` / `otherConstraints`. |
| `https://www.scne.es/tablaProductos.php` | SCNE official attribution table | PNOA 2024 row lists product ID `PNOA`, date `2024`, unmodified credit `PNOA 2024 CC-BY 4.0 scne.es`, producers including *Instituto Geográfico Nacional, Fondo Español de Garantía Agraria, Comunidad Autónoma de Canarias, Comunidad Autónoma de Cataluña, Comunitat Valenciana y O.A. Centro Nacional de Información Geográfica*. |
| `https://centrodedescargas.cnig.es/CentroDescargas/novedades?codSerie=02211` | CNIG PNOA MA release log | **2026-02-16:** PNOA MA **2024** published for **Comunidad Valenciana** on MTN25 sheets in COG format. (2025 flights published later in 2026 cover Murcia, Extremadura, and Andalucía only — not Comunitat Valenciana.) |
| `https://www.ign.es/wmts/pnoa-ma?request=GetCapabilities&service=WMTS` | Live WMTS GetCapabilities | HTTP/2 200, `CORS: *`, no `Set-Cookie`. Layer `OI.OrthoimageCoverage`, `image/jpeg` + `image/png`, 256×256, `EPSG:3857` (levels `0`–`20`), `Fees: No se aplican condiciones`, `AccessConstraints: CC BY 4.0 scne.es`. Notes Melilla uses Pléiades Neo © Airbus DS (2022). |
| `https://www.ign.es/wms-inspire/pnoa-ma?Request=GetCapabilities&Service=WMS` | Live WMS-INSPIRE GetCapabilities | HTTP/2 200, `CORS: *`, no `Set-Cookie`. Layers `OI.MosaicElement`, `OI.OrthoimageCoverage` (`EX_GeographicBoundingBox`: `-19.00, 27.00` → `5.00, 44.00`), and `fondo` (NASA MODIS). GFI formats include `application/json`. |
| `https://www.idee.es/csw-codsi-idee/srv/api/records/spaignPNOA2025` | IDEE CSW record (2025 scope check) | Confirms 2025 PNOA MA covers Murcia, Extremadura (0.25 m/px), and Andalucía (0.15 m/px) only — confirming Comunitat Valenciana remains on the 2024 cycle as of 2026-12-25. |
| `https://www.libreriadesnivel.com/mapas/872-alicantealacant/2267/` and `.../893894-elcheelx/2287/` | MTN50/MTN25 sheet index cross-check | Confirms MTN50 `0872` quadrant `0872-3` = *Alicante/Alacant* and MTN50 `0893` quadrant `0893-2` = *El Altet*. |

## Data reuse vs. embedding the service

| Dimension | Downloadable PNOA MA COG sheets (`centrodedescargas.cnig.es`, series `02211`) | Live viewing services (`www.ign.es`) |
|---|---|---|
| Legal basis | Orden FOM/2807/2015 + `Condiciones_licenciaUso_IGN.pdf` (CC BY 4.0 compatible) | Same licence; `GetCapabilities` states `Fees: No se aplican condiciones`, `AccessConstraints: CC BY 4.0 scne.es` |
| Harvesting / bulk fetch | Per-sheet MTN25 COG download is the intended distribution path | Do **not** scrape WMTS/WMS into an offline pack (contract rule in [EARTH_PREVIEW.md](../../architecture/EARTH_PREVIEW.md#imagery)) |
| Required credit (unmodified) | `PNOA 2024 CC-BY 4.0 scne.es` (abbreviated: `CC-BY 4.0 scne.es 2024`) | Same, or `<AccessConstraints>` (`CC BY 4.0 scne.es`) plus date/resolution when known |
| Required credit (derived) | `Obra derivada de PNOA 2024 CC-BY 4.0 scne.es` (plus metadata `abstract`/`lineage`/`AccessConstraints` per Clauses 5–6) | Same if any derivative is authorized; **not** applicable to scraped tiles |
| CORS (`Origin: https://example.com`) | **Unknown** (direct download endpoint unreachable via `curl` in this environment) | **WMTS:** `*` · **WMS-INSPIRE:** `*` |
| Cookies / WAF | **Unknown** (CNIG download endpoint unreachable via `curl`) | **No `Set-Cookie`** on GetCapabilities or single-tile probes; served via Cloudflare CDN |
| Rate limits | **Unknown** (not published) | **Unknown** (not published) |
| SLA / uptime | No published SLA (**unknown**) | No published SLA (**unknown**) |
| Third-party insets | Verify per sheet metadata (`.XML`) | **Melilla:** *Pléiades Neo © Airbus DS (2022)*; global `fondo`: NASA MODIS; <1:70k: Copernicus Sentinel-2 |

## Service technical details & header probes (2026-12-25)

| Endpoint | CRS / TileMatrixSet | Format / tile size | Bounds (WGS84) | Max pre-generated level / resolution | `Access-Control-Allow-Origin` | `Set-Cookie` |
|---|---|---|---|---|---|---|
| `https://www.ign.es/wmts/pnoa-ma` | `EPSG:3857` (21 levels: `0`–`20`), `GoogleMapsCompatible` (21), `EPSG:4326` (20), `EPSG:4258` (20), `InspireCRS84Quad` (18), `EPSG:25828`–`25831` (20), `EPSG:32628` (7) | `image/jpeg`, `image/png`, 256×256 | Layer omits `WGS84BoundingBox`; WMS sibling gives `-19.00, 27.00` → `5.00, 44.00` | Pre-generated JPEG to level **19** (SD `1066.3647917764465`, ~0.234 m/px at 38.28°N); source PNOA **0.25 m/px** over Alicante | `*` | `False` |
| `https://www.ign.es/wms-inspire/pnoa-ma` | 21 CRSs including `EPSG:3857`, `EPSG:25830`, `EPSG:4258`, `EPSG:4326` | Dynamic WMS | `OI.OrthoimageCoverage` & `OI.MosaicElement`: `-19.00, 27.00` → `5.00, 44.00`; `fondo`: global | Source-dependent (0.25 m/px over Alicante) | `*` | `False` |

**`TileMatrixLimits` quirk (important for TV-1225 / TV-1226):**
- Prefer `TILEMATRIXSET=EPSG:3857` over `GoogleMapsCompatible`:
  - `EPSG:3857` keeps `MaxTileCol` within `[0, 2^z - 1]` (e.g., `z=0`: `0..0`, `z=19`: col `21815..518162`, row `6508..423385`; `z=20`: col `43630..1036324`, row `13017..846771`).
  - `GoogleMapsCompatible` declares `MaxTileCol` slightly past `2^z - 1` (e.g., `z=0`: `0..1`, `z=19`: `524301 > 524287`).
- Cap client requests at **zoom 19** (`~0.234 m/px` at Alicante, matching the 0.25 m/px native source and IGN's pre-generated JPEG ceiling). Avoid zoom 20 (which triggers dynamic rendering and >2× upsampling).

**Single-tile header probes (`EPSG:3857`, `Origin: https://example.com`):**

| Probe | Tile (`z/x/y`) | HTTP | Content-Type | Content-Length | `Last-Modified` | `Cache-Control` | `ACAO` |
|---|---|---|---|---|---|---|---|
| ALC Airport (`38.2822, -0.5582`) | `16/32666/25213` | 200 | `image/jpeg` | 11,723 B | `Wed, 04 Feb 2026 09:39:50 GMT` | `public, max-age=31536000` | `*` |
| ALC Airport (`38.2822, -0.5582`) | `19/261331/201710` | 200 | `image/jpeg` | 7,898 B | `Thu, 05 Feb 2026 14:45:46 GMT` | `public, max-age=31536000` | `*` |
| ALC Airport (`38.2822, -0.5582`) | `20/522662/403420` | 200 | `image/jpeg` | 5,775 B | `Fri, 25 Dec 2026 01:14:40 GMT` | `public, max-age=31536000` | `*` |
| BTS Bratislava (`48.1702, 17.2127`, outside Spain) | `16/35901/22734` | 200 | `image/jpeg` | 1,240 B | `Fri, 25 Dec 2026 01:14:42 GMT` | `public, max-age=31536000` | `*` |

## Sheet & live mosaic inspection (ALC and Alicante city)

### 1. ALC — Alicante–Elche Miguel Hernández Airport

- **Query point:** `38.2822° N, 0.5582° W` (`-0.5582° E`)
- **MTN25 sheet (1:25,000):** **`0893-2` (El Altet)** (MTN50 `0893` *Elche/Elx*, quadrant 2)
- **Expected COG naming pattern:** `PNOA-MA-OF-ETRS89-HU30-H25-0893-2.TIF` (plus `.XML` metadata and `.ZIP` footprint shapefile; exact file casing, byte size, and internal IFD tags **unverified** — see *Unknowns left unverified*).
- **Native CRS / projection:** `ETRS89 / UTM zone 30N` (`EPSG:25830`)
- **Live mosaic `OI.MosaicElement` `GetFeatureInfo` (2026-12-25):**
  - `Fecha`: **`2024-06`**
  - `Resolucion`: **`0.25`** m/px
- **CNIG release date:** `2026-02-16` (Comunidad Valenciana PNOA MA 2024 batch)
- **2025 cycle status:** not applicable to Comunitat Valenciana (2025 PNOA flights covered Murcia, Extremadura, and Andalucía only).

### 2. Alicante city center

- **Query point:** `38.3452° N, 0.4810° W` (`-0.4810° E`)
- **MTN25 sheet (1:25,000):** **`0872-3` (Alicante/Alacant)** (MTN50 `0872` *Alicante/Alacant*, quadrant 3)
- **Expected COG naming pattern:** `PNOA-MA-OF-ETRS89-HU30-H25-0872-3.TIF` (plus `.XML` and `.ZIP`; exact byte-level COG metadata **unverified**).
- **Native CRS / projection:** `ETRS89 / UTM zone 30N` (`EPSG:25830`)
- **Live mosaic `OI.MosaicElement` `GetFeatureInfo` (2026-12-25):**
  - `Fecha`: **`2024-06`**
  - `Resolucion`: **`0.25`** m/px
- **CNIG release date:** `2026-02-16` (Comunidad Valenciana PNOA MA 2024 batch)

### 3. Unavailable case — outside Spain (Bratislava Airport, `BTS`)

- **Query point:** `48.1702° N, 17.2127° E`
- **`OI.MosaicElement` `GetFeatureInfo`:** HTTP `200`, empty body (no Spanish orthophoto coverage).
- **WMTS `GetTile` (`z=16`, `x=35901`, `y=22734`):** HTTP `200`, `image/jpeg`, `1,240` bytes (blank/background fallback JPEG — not a `404`).

## Permission matrix per use (3D sampling & modified video qualified independently of 2D viewing)

Per [EARTH_PREVIEW.md — Imagery](../../architecture/EARTH_PREVIEW.md#imagery), `unknown` or `denied` disables that use.

| Use | Downloadable PNOA MA COG sheets (`centrodedescargas.cnig.es`) | Live WMTS (`www.ign.es/wmts/pnoa-ma`) | Live WMS-INSPIRE (`www.ign.es/wms-inspire/pnoa-ma`) |
|---|---|---|---|
| **2D display** (direct online viewing) | N/A (offline files) | **Permitted** (anonymous, `EPSG:3857`, `CORS: *`, no `Set-Cookie`, CC BY 4.0) with visible attribution `CC BY 4.0 scne.es` (or `PNOA 2024 CC-BY 4.0 scne.es`), coverage clipping, max zoom 19. Exclude Melilla pending Airbus DS verification. | **Disabled for current tiled implementation** (dynamic WMS not selected over pre-tiled WMTS). Technically CC BY 4.0, `CORS: *`. |
| **3D sampling** (local texture / globe / DEM drape) | **Permitted** independently under Orden FOM/2807/2015 + CC BY 4.0 (Clause 4 derived-work grant) with mandatory credit `Obra derivada de PNOA 2024 CC-BY 4.0 scne.es` and metadata provenance. | **Disabled** (never extract/harvest live service tiles into a 3D texture pack or offline asset). | **Disabled** (same — no harvesting live WMS into textures). |
| **memory** (in-session LRU cache) | **Permitted** (local asset, subject to shared image budget) | **Permitted** (in-session volatile cache only; default no disk) | **Disabled** (service not selected for display) |
| **disk** (persistent cache / download) | **Permitted** (intended download flow; keep bulk files outside Git) | **Disabled** (default no disk; do not persist live tile cache) | **Disabled** (no harvesting / persistent cache) |
| **region** (clipped offline pack in TV-1235) | **Permitted** (reproject `EPSG:25830` → `EPSG:3857` offline, preserve derivative credit and metadata fields) | **Denied** (never scrape WMTS/WMS into a pack) | **Denied** (never scrape WMS into a pack) |
| **modified video** (editorial / export with credit) | **Permitted** independently under CC BY 4.0 (adapt, transform, build upon for any purpose including commercial) with readable credit `Obra derivada de PNOA 2024 CC-BY 4.0 scne.es` for the required duration and in output metadata. | **Disabled** (no fetching tiles while rendering per [EARTH_PREVIEW.md — Film](../../architecture/EARTH_PREVIEW.md#film); render from approved local COG-derived assets only). | **Disabled** (same — no live tile fetches during export). |

*Note on Melilla:* The `Pléiades Neo © Airbus DS (2022)` inset declared in the WMTS `Abstract` is **unknown** for 3D sampling, region packs, and modified video and must remain **disabled** until its separate licence terms are verified.

## Recommendation for TV-1225 and TV-1235

- **TV-1225 (source registry):**
  - Qualify `https://www.ign.es/wmts/pnoa-ma` (`LAYER=OI.OrthoimageCoverage`, `TILEMATRIXSET=EPSG:3857`, `FORMAT=image/jpeg`, `maxZoom=19`) as an eligible anonymous **2D online display** source for Spain (excluding Melilla until Airbus DS terms are checked), **only** with:
    - visible credit (`CC BY 4.0 scne.es` / `PNOA 2024 CC-BY 4.0 scne.es` + native resolution/date where known);
    - explicit coverage-bounds clipping (do **not** rely on HTTP 404 outside Spain);
    - default no disk cache and no automated harvesting / pack generation;
    - rate-limit respect (`Retry-After`, no retries beyond contract).
  - Keep `wms-inspire/pnoa-ma` **disabled** for tile rendering (use `OI.MosaicElement` `GetFeatureInfo` for metadata checks only).
- **TV-1235 (local region preparation):**
  - Download the official MTN25 **COG** sheets from CNIG Centro de Descargas (series `02211`): **`0893-2` (El Altet)** for ALC and **`0872-3` (Alicante/Alacant)** for Alicante city, plus their companion `.XML` metadata and `.ZIP` footprint shapefiles.
  - Verify exact file size, internal IFDs/overviews, and day-level capture dates locally before clipping to the AOI and reprojecting `EPSG:25830` → `EPSG:3857`.
  - Preserve `Obra derivada de PNOA 2024 CC-BY 4.0 scne.es` visibly and in pack/video metadata (`abstract`, `lineage`, `AccessConstraints`). Keep all downloaded COGs and packs outside Git.

## Reproducible metadata checks

All probes used bounded read-only metadata/header requests (no full tile bodies or COGs downloaded):

```bash
# WMTS GetCapabilities + CORS check
curl -sS -D - -o /dev/null --max-time 25 -H "Origin: https://example.com" \
  "https://www.ign.es/wmts/pnoa-ma?request=GetCapabilities&service=WMTS"

# Single WMTS GetTile header probe (ALC z=16, EPSG:3857)
curl -sS -D - -o /dev/null --max-time 15 -H "Origin: https://example.com" \
  "https://www.ign.es/wmts/pnoa-ma?SERVICE=WMTS&REQUEST=GetTile&VERSION=1.0.0&LAYER=OI.OrthoimageCoverage&STYLE=default&TILEMATRIXSET=EPSG:3857&TILEMATRIX=16&TILEROW=25213&TILECOL=32666&FORMAT=image/jpeg"

# WMS-INSPIRE OI.MosaicElement GetFeatureInfo (ALC Airport)
curl -sS --max-time 20 -H "Origin: https://example.com" \
  "https://www.ign.es/wms-inspire/pnoa-ma?SERVICE=WMS&VERSION=1.1.1&REQUEST=GetFeatureInfo&LAYERS=OI.MosaicElement&QUERY_LAYERS=OI.MosaicElement&STYLES=&SRS=EPSG:4326&BBOX=-0.5632,38.2772,-0.5532,38.2872&WIDTH=101&HEIGHT=101&X=50&Y=50&INFO_FORMAT=application/json&FEATURE_COUNT=5"
```

## Unknowns left unverified

- Byte-level COG metadata (`Content-Length`, exact `.TIF` filename casing, internal tiling/overviews/compression, `.XML` metadata sidecar, and day-level capture dates inside `.ZIP` shapefile) for sheets `0893-2` and `0872-3`, because CNIG's `buscar.do` returned `HTTP=000` from this environment. Verify locally during TV-1235.
- Published rate limits / quotas and uptime SLA for `www.ign.es` and `centrodedescargas.cnig.es`.
- Whether Cloudflare enforces bot/WAF challenges on `www.ign.es/wmts/pnoa-ma` under sustained interactive pan rates (single-tile probes returned `HTTP/2 200` with no `Set-Cookie`).
- Whether *Ortoimágenes Verdaderas* (true ortho) has replaced standard PNOA MA specifically in Alicante city (`OI.MosaicElement` returned `Fecha: 2024-06`, `Resolucion: 0.25` with no true-ortho indicator).
- Separate licence terms for Melilla's `Pléiades Neo © Airbus DS (2022)` imagery referenced in the WMTS `Abstract` (keep Melilla disabled until verified).
