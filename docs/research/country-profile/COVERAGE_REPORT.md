# Country Profile Coverage Report (Full 270 Honest Matrix)

Generated: `2026-12-24` by `scripts/country_profile/build_country_profile_data.py`

Total canonical destinations: **270** (249 ISO 3166-1 + 21 curated units).
Epistemic policy: **Verified**, **Not Applicable**, and **Unknown (Gap)** are tracked separately. No values are fabricated, inferred from GDP/continent, or replaced with blanket defaults.

## Field Coverage Matrix (All 270 Canonical Destinations)

| Field | Verified | Not Applicable | Unknown (Gap) | Accounted |
|---|---:|---:|---:|---:|
| IANA time zones (`zone1970.tab` + curated) | 270 | 0 | 0 | 100.0% |
| Currency (ISO 4217) | 270 | 0 | 0 | 100.0% |
| Calling prefix (ITU E.164) | 266 | 4 | 0 | 100.0% |
| Atlas total area (km²) | 270 | 0 | 0 | 100.0% |
| Atlas highest point (m) | 270 | 0 | 0 | 100.0% |
| Population (existing repo) | 270 | 0 | 0 | 100.0% |
| Travel safety (existing repo) | 173 | 0 | 97 | 64.1% |
| Driving side | 261 | 8 | 1 | 99.6% |
| Power sockets / voltage / Hz | 264 | 6 | 0 | 100.0% |
| Measurement systems | 270 | 0 | 0 | 100.0% |
| Official languages & script | 267 | 3 | 0 | 100.0% |
| Entry rules — PL citizens (`gov.pl`) | 260 | 0 | 10 | 96.3% |
| Tap water guidance | 260 | 6 | 4 | 98.5% |
| Card vs cash (ordinal, no fake %) | 256 | 7 | 7 | 97.4% |
| English practicality (1–5 band) | 223 | 6 | 41 | 84.8% |
| Destination Score v1.0 (calibrated) | 54 | 0 | 216 | 20.0% |
| 12-month seasonality normals | 2 | 0 | 268 | 0.7% |
| Offline essential phrases | 6 | 0 | 264 | 2.2% |

## Regional Summary

| Continent | Total | Full Curated Anchors | Reference-Populated | Rated (v1.0) |
|---|---:|---:|---:|---:|
| AF | 60 | 5 | 55 | 5 |
| AN | 1 | 1 | 0 | 1 |
| AS | 51 | 16 | 35 | 16 |
| CURATED_OTHER | 21 | 0 | 21 | 0 |
| EU | 51 | 21 | 30 | 21 |
| NA | 41 | 3 | 38 | 3 |
| OC | 29 | 4 | 25 | 4 |
| SA | 16 | 4 | 12 | 4 |

## Explicit `NOT_APPLICABLE` Entries

- `ATF` (French Southern Territories): non-civilian / uninhabited — utilities, road traffic, and card/cash marked `NOT_APPLICABLE`.
- `BVT` (Bouvet Island): non-civilian / uninhabited — utilities, road traffic, and card/cash marked `NOT_APPLICABLE`.
- `HMD` (Heard & McDonald Islands): non-civilian / uninhabited — utilities, road traffic, and card/cash marked `NOT_APPLICABLE`.
- `IOT` (British Indian Ocean Territory): non-civilian / uninhabited — utilities, road traffic, and card/cash marked `NOT_APPLICABLE`.
- `JAN_MAYEN` (Jan Mayen): no public motor vehicle road network — driving side marked `NOT_APPLICABLE`.
- `SARK` (Sark): no public motor vehicle road network — driving side marked `NOT_APPLICABLE`.
- `SGS` (South Georgia & South Sandwich Islands): non-civilian / uninhabited — utilities, road traffic, and card/cash marked `NOT_APPLICABLE`.
- `UMI` (U.S. Outlying Islands): non-civilian / uninhabited — utilities, road traffic, and card/cash marked `NOT_APPLICABLE`.

## Disputed / Uncertain PL Entry Rules (`UNKNOWN`, 10)

`ABKHAZIA`, `ASM`, `BLR`, `ESH`, `NORTHERN_CYPRUS`, `PCN`, `PSE`, `SOMALILAND`, `SOUTH_OSSETIA`, `TRANSNISTRIA`

## Unrated Destination Scores (`UNKNOWN`, 216 / 270)

Calibrated scoring is complete for the 54 anchor destinations in `CALIBRATION_V1.md`. The remaining destinations remain explicitly `UNKNOWN` pending dedicated editorial research (never zero or averaged).
