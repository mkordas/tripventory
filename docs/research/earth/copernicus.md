# Copernicus local mosaic and height input research (Sentinel-2 & GLO-30)

**Ticket:** TV-1223
**Checked date:** 2026-12-25
**Contract:** [EARTH_PREVIEW.md — Imagery](../../architecture/EARTH_PREVIEW.md#imagery)
**Downstream consumers:** TV-1234 (portable imagery manifest), TV-1235 (local region preparation from authorized files)

## Summary

Both Copernicus inputs are qualified for **offline local region preparation only** using operator-supplied downloads or user-owned CDSE credentials outside the app. Neither dataset is qualified for anonymous live browser/client tiling or airport-scale HD display, and **no shared user credentials** may be bundled, committed, or embedded in Tripventory.

1. **Sentinel-2 Level 3 Quarterly Mosaics (`GLOBAL-MOSAICS` / `S2MSI_L3__MCQ`, STAC `sentinel-2-global-mosaics`):**
   - Cloud-masked first-quartile composites from three months of Sentinel-2 L2A reflectance (`B02`, `B03`, `B04`, `B08` + `observations`), delivered as `10008×10008` px `int16` Cloud-Optimized GeoTIFFs at **10 m GSD** in UTM/WGS84.
   - Latest published edition verified on 2026-12-25 is **`2026_Q3`** (`2026-07-01` → `2026-09-30`, published `2026-10-20`/`2026-10-21`).
   - No-data value is **`-32768`** for reflectance bands (`B02`/`B03`/`B04`/`B08`) and **`0`** for `observations`.
   - Derivative credit: `Contains modified Copernicus Sentinel data [Year]`.
2. **Copernicus DEM GLO-30 (`COP-DEM_GLO-30-DGED`, `productType: SAR_DGE_30_A4AD`):**
   - Global **Digital Surface Model (DSM)** from TanDEM-X (`WorldDEM™`, 2011–2015 acquisitions, older infilling back to 2001). Represents top-reflective surface **including buildings, infrastructure, and vegetation** — **not** a bare-earth DTM and **no claim of 3D building geometry**.
   - Latest published delivery verified on 2026-12-25 is **`2024_1`** (July 2024; Spain tiles infilling).
   - Vertical datum is **EGM2008 (`EPSG:3855`)** orthometric heights in **metres** (`WGS84-G1150` / `EPSG:4326` horizontal, `1°×1°` geocells, `1.0"` latitude spacing).
   - Note on no-data: Product Handbook i6.1 lists `-32,767` as **EEA-10 only**. Pure ocean / missing GLO-30 geocells are **absent** from OData (verified on `N35_W040`: count `0`); Sentinel Hub APIs synthesize `0` with `dataMask=0` where source tiles are absent.
   - Since **2026-08-25**, the CDSE `COPERNICUS_30` View Service requires CCM registration (default changed to `COPERNICUS_90`). Download of GLO-30/GLO-90 under the Full, Free & Open licence remains free for registered general-public users.
   - Derivative credit: `produced using Copernicus WorldDEM-30 © DLR e.V. 2010-2014 and © Airbus Defence and Space GmbH 2014-2018 provided under COPERNICUS by the European Union and ESA; all rights reserved.`

Per [EARTH_PREVIEW.md](../../architecture/EARTH_PREVIEW.md#imagery), unknown or denied uses remain disabled, and bulk raster assets stay outside Git.

## Authoritative sources checked (2026-12-25)

| Source URL | Role | Key supported fact |
|---|---|---|
| `https://documentation.dataspace.copernicus.eu/Data/SentinelMissions/Sentinel2.html` | CDSE Sentinel-2 docs | Defines L3 Quarterly Mosaics: 3 months of L2A, bands `B02`/`B03`/`B04`/`B08` + `observations`, SCL invalid mask (`1,3,7,8,9,10`), first quartile × `10000`, nodata `-32768` (`0` for `observations`), BYOC ID `byoc-5460de54-082e-473a-b6ea-d5cbe3c17cca`. |
| `https://dataspace.copernicus.eu/news/2026-3-16-clear-skies-zero-clouds-weve-processed-full-sentinel-archive-seamless-monthly-s1-and` | CDSE archive completion notice (2026-03-16) | Full Sentinel-2 quarterly archive processed from 2015 onwards; released within the following month after the quarter. Warns earliest mosaics may have gaps from incomplete imagery coverage. |
| `https://dataspace.copernicus.eu/news/2024-2-27-exploring-new-frontier-sentinel-cloudless-mosaics-copernicus-data-space-ecosystem` | CDSE methodology blog (2024-02-27) | Based on Collection 1 L2A. Documents no-data/patchy composites in persistently cloudy regions (e.g. NW Ireland, Sumatra) and bright radiometric-correction artefacts on very steep slopes. |
| `https://documentation.dataspace.copernicus.eu/notebook-samples/sentinelhub/getting_started/cloudless_process_api.html` | CDSE Process API guide | Documents `2500×2500` px maximum output per Process API request for cloudless mosaics. |
| `https://sentinels.copernicus.eu/documents/247904/690755/Sentinel_Data_Legal_Notice` | Sentinel Data Legal Notice | Free, full and open access under Regulation (EU) No 377/2014 & 1159/2013. Allows reproduction, distribution, communication, adaptation/combination. Requires unmodified/modified source notices. |
| `https://dataspace.copernicus.eu/terms-and-conditions` | CDSE Portal Terms | § 3 confirms Sentinel data is governed by the Sentinel Data Legal Notice; portal web content is non-commercial. |
| `https://dataspace.copernicus.eu/explore-data/data-collections/copernicus-contributing-missions/collections-description/COP-DEM` | CDSE COP-DEM collection page | DSM (includes buildings, infrastructure, vegetation), `2019_1`–`2024_1` deliveries, ~149 M km² coverage for GLO-30/90, maintained until 2026, vertical datum EGM2008 (`EPSG:3855`), accuracy specs, licence notices, DOI `https://doi.org/10.5270/ESA-c5d3d65`. |
| `https://dataspace.copernicus.eu/sites/default/files/media/files/2026-10/geo1988-copernicusdem-spe-002_producthandbook_i6.1.pdf` | Copernicus DEM Product Handbook i6.1 (2026-10-09) | Table 1 & §1.2: DGED (`float32` GeoTIFF), DTED (`int16`), `1°×1°` tiles, `WGS84-G1150` (`EPSG:4326`), `EGM2008` (`EPSG:3855`), metres, NoData `-32,767 (EEA-10 only)`. |
| `https://documentation.dataspace.copernicus.eu/APIs/SentinelHub/Data/DEM.html` | CDSE Sentinel Hub DEM API docs | `COPERNICUS_30` uses GLO-30 Public infilled with GLO-90 where 30 m tiles are unreleased; returns `0` with `dataMask=0` where source tiles are absent (e.g. oceans). `egm` option converts orthometric to WGS84 ellipsoidal heights (`FALSE` default). Notes CCM registration requirement. |
| `https://dataspace.copernicus.eu/news/2026-8-25-copernicus-dem-30m-view-service-update` | CDSE View Service update (2026-08-25) | `COPERNICUS_30` View Service restricted to CCM-registered users; default switched to `COPERNICUS_90`. |
| `https://documentation.dataspace.copernicus.eu/APIs/SentinelHub/Data/DEM/resources/license/License-COPDEM-30.pdf` | COP-DEM-GLO-30-F Licence | Free worldwide reproduction, distribution, communication, adaptation/combination. Article 6 mandates source credit, derivative notice, liability disclaimer, and non-endorsement. |
| `https://documentation.dataspace.copernicus.eu/Data/Others/CCM.html` | CDSE CCM catalogue docs | Maps `COP-DEM_GLO-30-DGED` → `SAR_DGE_30_A4AD` and `COP-DEM_GLO-30-DTED` → `SAR_DTE_30_615C`; documents OData `dataset` and `gridId` filters. |
| `https://documentation.dataspace.copernicus.eu/Quotas.html` | CDSE Quotas & Limitations | Full General User limits for S3/OData/STAC, Data Workspace, openEO, Sentinel Hub APIs, and direct HTTP COG access. |
| `https://catalogue.dataspace.copernicus.eu/odata/v1/Products` | Live CDSE OData API | Anonymous read-only metadata queries verified HTTP `200` + `Access-Control-Allow-Origin: *` for both test locations and the ocean gap check. |
| `https://stac.dataspace.copernicus.eu/v1/collections/sentinel-2-global-mosaics` | Live CDSE STAC API | Verified collection metadata (`license: other`, `temporal: ["2020-01-01T00:00:00.000Z", null]`) and item `proj:epsg`, `gsd`, `data_type`, `nodata`, and `proj:shape`. |

## Sentinel-2 Level 3 Quarterly Mosaics

| Attribute | Value |
|---|---|
| **CDSE collection / product type** | `GLOBAL-MOSAICS` / `S2MSI_L3__MCQ` (STAC: `sentinel-2-global-mosaics`; BYOC: `byoc-5460de54-082e-473a-b6ea-d5cbe3c17cca`) |
| **Latest verified edition** | `2026_Q3` (`2026-07-01T00:00:00Z` → `2026-09-30T23:59:59Z`, published `2026-10-20` / `2026-10-21`) |
| **Archive span** | CDSE docs & March 2026 news state **Jul 2015 – Present**; STAC collection metadata header reports `2020-01-01T00:00:00.000Z` → open. Verify target AOI before assuming pre-2020 availability. |
| **Bands** | `B02` (Blue, 0.49 µm), `B03` (Green, 0.56 µm), `B04` (Red, 0.665 µm), `B08` (NIR, 0.842 µm), `observations` (valid pixel count) |
| **Format & tile geometry** | `int16` COG (`image/tiff; application=geotiff; profile=cloud-optimized`), `10008×10008` px at **10 m GSD**, UTM/WGS84 (`EPSG:326xx`) |
| **Scaling** | First quartile of valid SCL-masked L2A reflectance × `10000` (digital number) |
| **SCL excluded classes** | `1` (saturated/defective), `3` (cloud shadow), `7` (cloud low proba / unclassified), `8` (cloud medium proba), `9` (cloud high proba), `10` (thin cirrus) |
| **No-data values** | **`-32768`** for `B02`, `B03`, `B04`, `B08` (verified in docs and live STAC item assets); **`0`** for `observations` |
| **Coverage gaps & caveats** | Earliest mosaics may have gaps from incomplete acquisitions. Persistently cloudy regions (e.g. NW Ireland, Sumatra) can retain `-32768` no-data pixels or patchy multi-date composites. Steep mountain slopes can show bright radiometric-overcorrection artefacts. Not suitable for airport-scale HD enlargement. |
| **Required credit (unmodified)** | `Copernicus Sentinel data [Year]` |
| **Required credit (derivative)** | `Contains modified Copernicus Sentinel data [Year]` |
| **Credentials** | OData/STAC catalogue metadata is anonymous; downloading product bytes or calling Process API requires user-owned CDSE authentication. **No shared credentials.** |

## Copernicus DEM GLO-30

| Attribute | Value |
|---|---|
| **Dataset IDs** | `COP-DEM_GLO-30-DGED` (`SAR_DGE_30_A4AD`, GeoTIFF `float32`) · `COP-DEM_GLO-30-DTED` (`SAR_DTE_30_615C`, DT2 `int16`) |
| **Model type** | **Digital Surface Model (DSM)** — includes buildings, infrastructure, and vegetation. **Not** a bare-earth DTM; **no claim of 3D buildings**. |
| **Source acquisitions** | TanDEM-X (`WorldDEM™`), 2011–2015 (infilled locally with older DEMs back to 2001: ASTER, SRTM90/30/30plus, GMTED2010, TerraSAR-X Radargrammetric DEM, ALOS World 3D-30m, Norway/Spanish National DEMs). |
| **Deliveries / editions** | `2019_1` (Dec 2019), `2019_2` (Mar 2021 licence update), `2020_1` (Nov 2020), `2020_2` (Mar 2021 licence update), `2021_1` (Jul 2021 negative values fix), `2022_1` (Dec 2022 Norway/Pyrenees infilling), `2023_1` (Dec 2023 free & open release of Armenia, Azerbaijan, Moldova), **`2024_1` (Jul 2024, latest — Spain tiles infilling)**. |
| **Tile extent & grid** | `1°×1°` latitude/longitude geocells, `1.0"` latitude spacing (~30 m at equator; variable longitude spacing), `RasterPixelIsPoint` |
| **Horizontal CRS** | `WGS84-G1150` (`EPSG:4326`) |
| **Vertical datum & unit** | **EGM2008 (`EPSG:3855`)** orthometric heights in **metres** (`egm=FALSE` default in Sentinel Hub API; `egm=TRUE` adds geoid undulation to produce WGS84 ellipsoidal heights) |
| **Accuracy (excluding Antarctica & Greenland)** | Absolute vertical `< 4 m` (90% LE) · Relative vertical `< 2 m` (slope ≤ 20%) / `< 4 m` (slope > 20%) · Absolute horizontal `< 6 m` (90% CE) |
| **No-data values** | Product Handbook i6.1 Table 1 specifies **`-32,767` (EEA-10 only)**. Pure-ocean / missing GLO-30 geocells are **absent** from the OData catalogue (verified on `N35_W040`: count `0`). Sentinel Hub `COPERNICUS_30`/`90` APIs return **`0`** (`dataMask=0`) where source tiles do not exist. Local preparation (TV-1235) must handle absent geocells, negative real terrain below sea level, and auxiliary `WBM`/`EDM`/`FLM`/`HEM` masks explicitly. |
| **Quality auxiliary layers** | `EDM` (Editing Mask, `uint8`), `FLM` (Filling Mask, `uint8`), `HEM` (Height Error Mask, `float32`), `WBM` (Water Body Mask, `uint8`), Source Data & Accuracy KMLs |
| **Coverage gaps & caveats** | Pure ocean geocells omitted (~149 M km² land coverage). Snow/ice radar penetration affects Antarctica and Greenland. Some tiles previously excluded from GLO-30 Public fall back to GLO-90 in `COPERNICUS_30`. CDSE collection page states datasets "will be maintained until 2026". |
| **Required credit (unmodified)** | `© DLR e.V. 2010-2014 and © Airbus Defence and Space GmbH 2014-2018 provided under COPERNICUS by the European Union and ESA; all rights reserved` |
| **Required credit (derivative)** | `produced using Copernicus WorldDEM-30 © DLR e.V. 2010-2014 and © Airbus Defence and Space GmbH 2014-2018 provided under COPERNICUS by the European Union and ESA; all rights reserved.` |
| **Required liability notice** | `The organisations in charge of the Copernicus programme by law or by delegation do not incur any liability for any use of the Copernicus WorldDEM-30` (COP-DEM-GLO-30-F Licence Art. 6(c)) |
| **Research citation DOI** | `https://doi.org/10.5270/ESA-c5d3d65` |
| **Credentials / access** | OData metadata is anonymous. Download of GLO-30/GLO-90 requires a registered free CDSE account; `COPERNICUS_30` View Service requires CCM registration (since 2026-08-25). **No shared credentials.** |

## CDSE download limits and quotas (General Users)

Verified from [`https://documentation.dataspace.copernicus.eu/Quotas.html`](https://documentation.dataspace.copernicus.eu/Quotas.html) on **2026-12-25**:

| Interface | Limit | Value |
|---|---|---|
| **S3, OData, STAC (IAD)** | Rolling 30-day transfer limit | **12 TB** (exceeding drops bandwidth to `1 MB/s` and `1` concurrent connection) |
| **S3, OData, STAC (IAD)** | Concurrent connections / bandwidth per connection | **4** connections / **20 MB/s** |
| **S3** | Requests per minute | **2 000** |
| **S3, OData, STAC** | Active sessions / access token TTL | **100** sessions / **10 min** (refreshable within **60 min**) |
| **Data Workspace (DAD/offline)** | Rolling 30-day transfer / concurrent orders | **0.1 TB** / **1** order (`25` processed products/month, `2` concurrent) |
| **Sentinel Hub APIs** | Monthly / per-minute requests & PU | **10 000** req/month, **300** req/min, **10 000** PU/month, **300** PU/min, **10** OAuth clients |
| **Sentinel Hub Process API** | Max output pixels per request (mosaic guide) | **2 500 × 2 500 px** |
| **openEO API** | Rate / concurrency / monthly credits | **12** req/min (1 req / 5 s), **2** concurrent, **10 000** credits/month (temporary boost) |
| **Direct HTTP access to COGs** | Monthly requests | **50 000** req/month |

## Live metadata checks: coast and mountain (2026-12-25)

All queries ran anonymously against `catalogue.dataspace.copernicus.eu` and `stac.dataspace.copernicus.eu` (no product bytes downloaded, no credentials used). Both endpoints returned HTTP `200`, `application/json`, and `Access-Control-Allow-Origin: *`.

### 1. Coast — Alicante, Spain (`38.3452° N, 0.4810° W`, DEM grid `N38_W001`)

- **Sentinel-2 Quarterly Mosaic (`S2MSI_L3__MCQ` / STAC `sentinel-2-global-mosaics`):**
  - Latest item: `Sentinel-2_mosaic_2026_Q3_30SYH_0_0` (OData ID `d485c1d7-44e7-4b8b-b0ef-7c5fc06271f1`)
  - Window: `2026-07-01T00:00:00Z` → `2026-09-30T23:59:59Z` (published `2026-10-20T21:03:22Z`)
  - Size: `641 637 674` bytes (~611.9 MiB), `Online: true`
  - STAC asset `B04`: `EPSG:32630`, `10 m` GSD, `10008×10008` px, `int16` COG, `nodata: -32768`, host `eodata`
  - Also returned: `2026_Q2_30SYH_0_0` (`659 707 181` B) and `2026_Q1_30SYH_0_0` (`597 376 807` B)
- **Copernicus DEM GLO-30 (`COP-DEM_GLO-30-DGED/2024_1`, `gridId: N38_W001`):**
  - Product: `DEM1_SAR_DGE_30_20110605T175750_20140825T175852_ADS_000000_B1x5_967c0508.DEM` (OData ID `038be746-34b6-4028-9846-778199bd8d38`)
  - Size: `109 446 899` bytes (~104.4 MiB), `Online: true`, `productType: SAR_DGE_30_A4AD`
  - Published: `2024-08-09T03:43:45Z` (modified `2026-12-17T11:14:01Z`); reflects `2024_1` Spain infilling update (differs from `2023_1` `zjYQ` product at `109 467 859` bytes).

### 2. Mountain — Matterhorn, Swiss/Italian Alps (`45.9766° N, 7.6585° E`, DEM grid `N45_E007`)

- **Sentinel-2 Quarterly Mosaic (`S2MSI_L3__MCQ` / STAC `sentinel-2-global-mosaics`):**
  - Latest item: `Sentinel-2_mosaic_2026_Q3_32TLR_0_0` (OData ID `e0b9d746-6a81-4143-8713-9a2fc3ddc8d2`)
  - Window: `2026-07-01T00:00:00Z` → `2026-09-30T23:59:59Z` (published `2026-10-21T17:53:55Z`)
  - Size: `793 321 973` bytes (~756.6 MiB), `Online: true`
  - STAC asset `B04`: `EPSG:32632`, `10 m` GSD, `10008×10008` px, `int16` COG, `nodata: -32768`, host `eodata`
  - Also returned: `2026_Q2_32TLR_0_0` (`832 241 542` B) and `2026_Q1_32TLR_0_0` (`874 782 540` B)
- **Copernicus DEM GLO-30 (`COP-DEM_GLO-30-DGED/2024_1`, `gridId: N45_E007`):**
  - Product: `DEM1_SAR_DGE_30_20110126T172440_20140913T171753_ADS_000000_rZF5_77e9e0ca.DEM` (OData ID `356ef386-b7be-40e5-ab51-f4c3c98fce95`)
  - Size: `110 349 043` bytes (~105.2 MiB), `Online: true`, `productType: SAR_DGE_30_A4AD`
  - Published: `2024-08-08T17:44:53Z` (modified `2025-04-17T09:43:49Z`); same `rZF5` source token and byte length as `2023_1` / `2022_1`.

### 3. Coverage-gap check — Pure ocean (`N35_W040`)

- `COP-DEM_GLO-30-DGED/2024_1` with `gridId eq 'N35_W040'` returned **`0` products** (HTTP `200`), confirming ocean geocells are omitted from the archive rather than shipped as empty tiles.

## Permission matrix per use

Per [EARTH_PREVIEW.md — Imagery](../../architecture/EARTH_PREVIEW.md#imagery), `unknown` or `denied` disables that use.

| Use | Sentinel-2 L3 Quarterly Mosaic (local download) | Copernicus DEM GLO-30 (`2024_1`, local download) | Live client-to-CDSE API calls |
|---|---|---|---|
| **display** (direct online viewing) | N/A (offline files) | N/A (offline files) | **Disabled** (requires user credentials; no shared keys) |
| **3D sampling** (local texture / heightfield) | **Permitted** with credit (`Sentinel Data Legal Notice`) | **Permitted** as DSM with credit + liability notice (`COP-DEM-GLO-30-F` Art. 6); **no bare-earth / 3D building claim** | **Disabled** |
| **memory** (in-session LRU cache) | **Permitted** (local asset) | **Permitted** (local asset) | **Disabled** |
| **disk** (local build / user download) | **Permitted** (keep bulk files outside Git) | **Permitted** (keep bulk files outside Git) | **Disabled** (no caching via shared account) |
| **region** (clipped pack in TV-1235) | **Permitted** (reproject UTM → `EPSG:3857` offline, preserve `-32768` no-data & credit) | **Permitted** (reproject/resample offline, preserve `EGM2008` datum & credit) | **Denied** (no scraping) |
| **modified video** (export with credit) | **Permitted** with `Contains modified Copernicus Sentinel data [Year]` | **Permitted** with `produced using Copernicus WorldDEM-30 …` + liability notice | **Disabled** (no fetching tiles while rendering) |

## Reproducible metadata checks

All commands are read-only, anonymous, and require no credentials or bulk downloads:

```bash
# 1. Coast (Alicante, Spain) — Sentinel-2 L3 Quarterly Mosaic (STAC, 2026 Q3)
curl -sS --max-time 20 \
  "https://stac.dataspace.copernicus.eu/v1/collections/sentinel-2-global-mosaics/items?bbox=-0.491,38.3352,-0.471,38.3552&datetime=2026-07-01T00:00:00Z/2026-12-31T23:59:59Z&limit=2"

# 2. Coast (Alicante, Spain) — Copernicus DEM GLO-30 DGED 2024_1 (OData, N38_W001)
curl -sS --max-time 20 -G \
  --data-urlencode "\$filter=Attributes/OData.CSC.StringAttribute/any(att:att/Name eq 'dataset' and att/Value eq 'COP-DEM_GLO-30-DGED/2024_1') and Attributes/OData.CSC.StringAttribute/any(att:att/Name eq 'gridId' and att/Value eq 'N38_W001')" \
  --data-urlencode "\$expand=Attributes" \
  "https://catalogue.dataspace.copernicus.eu/odata/v1/Products"

# 3. Mountain (Matterhorn) — Sentinel-2 L3 Quarterly Mosaic (STAC, 2026 Q3)
curl -sS --max-time 20 \
  "https://stac.dataspace.copernicus.eu/v1/collections/sentinel-2-global-mosaics/items?bbox=7.6485,45.9666,7.6685,45.9866&datetime=2026-07-01T00:00:00Z/2026-12-31T23:59:59Z&limit=2"

# 4. Mountain (Matterhorn) — Copernicus DEM GLO-30 DGED 2024_1 (OData, N45_E007)
curl -sS --max-time 20 -G \
  --data-urlencode "\$filter=Attributes/OData.CSC.StringAttribute/any(att:att/Name eq 'dataset' and att/Value eq 'COP-DEM_GLO-30-DGED/2024_1') and Attributes/OData.CSC.StringAttribute/any(att:att/Name eq 'gridId' and att/Value eq 'N45_E007')" \
  --data-urlencode "\$expand=Attributes" \
  "https://catalogue.dataspace.copernicus.eu/odata/v1/Products"

# 5. Coverage gap check — Pure ocean GLO-30 DGED 2024_1 (OData, N35_W040 -> 0 results)
curl -sS --max-time 20 -G \
  --data-urlencode "\$filter=Attributes/OData.CSC.StringAttribute/any(att:att/Name eq 'dataset' and att/Value eq 'COP-DEM_GLO-30-DGED/2024_1') and Attributes/OData.CSC.StringAttribute/any(att:att/Name eq 'gridId' and att/Value eq 'N35_W040')" \
  "https://catalogue.dataspace.copernicus.eu/odata/v1/Products"
```

## Recommendations for TV-1234 and TV-1235

- **TV-1234 (manifest format):** Include explicit fields for `edition` (e.g. `2026_Q3`, `2024_1`), `crs` (`EPSG:326xx` / `EPSG:4326`), `verticalDatum` (`EPSG:3855` EGM2008 for height inputs), `noDataValue` (`-32768` for S2 mosaic reflectance, `0` for `observations`, absent-geocell/WBM handling for GLO-30), `surfaceModel` (`DSM` for GLO-30 so callers cannot mistake it for DTM/3D buildings), and full verbatim derivative `credit` + liability notice.
- **TV-1235 (local region preparation):** Consume operator-downloaded local GeoTIFFs/COGs only. Do not embed shared CDSE credentials. Preserve alpha/no-data masks explicitly (`-32768` → transparent/masked; absent GLO-30 geocells → unknown, never fabricated land height).

## Unknowns left unverified

- Whether CDSE will publish a post-`2024_1` Copernicus DEM delivery after the collection page's stated 2026 maintenance horizon.
- Exact per-tile `NODATA` GeoTIFF header tag inside downloaded `COP-DEM_GLO-30-DGED` files (Handbook i6.1 explicitly assigns `-32,767` to EEA-10 only; no GLO-30 GeoTIFF bytes were downloaded in this metadata-only pass).
- Exact discrepancy cause between Sentinel-2 docs (`Jul 2015 – Present`) and STAC collection metadata (`2020-01-01T00:00:00.000Z` start) for pre-2020 quarterly mosaics.
