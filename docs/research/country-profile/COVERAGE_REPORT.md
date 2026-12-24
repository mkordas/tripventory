# Country Profile Coverage Report (Full 270 Deep Matrix)

Generated: `2026-12-24` by `scripts/country_profile/build_country_profile_data.py`

Total canonical destinations: **270** (249 ISO 3166-1 + 21 curated units).
Epistemic policy: **Verified**, **Not Applicable**, and **Unknown (Gap)** are tracked separately. No values are fabricated, inferred from GDP/continent, or replaced with blanket defaults. Disputed/restricted/uninhabited destinations carry explicit caveats or `NOT_APPLICABLE` statuses.

## Field Coverage Matrix (All 270 Canonical Destinations)

| Field | Verified | Not Applicable | Unknown (Gap) | Accounted |
|---|---:|---:|---:|---:|
| IANA time zones (`zone1970.tab` + curated) | 270 | 0 | 0 | 100.0% |
| Currency (ISO 4217) | 270 | 0 | 0 | 100.0% |
| Calling prefix (ITU E.164) | 266 | 4 | 0 | 100.0% |
| Emergency numbers (ITU / national) | 263 | 7 | 0 | 100.0% |
| Atlas total area (km²) | 270 | 0 | 0 | 100.0% |
| Atlas highest point (m) | 270 | 0 | 0 | 100.0% |
| Editorial headline & sourced fact | 270 | 0 | 0 | 100.0% |
| Population (existing repo) | 270 | 0 | 0 | 100.0% |
| Travel safety (existing repo) | 173 | 0 | 97 | 64.1% |
| Driving side | 261 | 9 | 0 | 100.0% |
| Power sockets / voltage / Hz | 264 | 6 | 0 | 100.0% |
| Measurement systems | 270 | 0 | 0 | 100.0% |
| Official languages & script | 267 | 3 | 0 | 100.0% |
| Entry rules — PL citizens (`gov.pl` / official) | 270 | 0 | 0 | 100.0% |
| Tap water guidance | 264 | 6 | 0 | 100.0% |
| Card vs cash (ordinal, no fake %) | 263 | 7 | 0 | 100.0% |
| English practicality (1–5 band) | 264 | 6 | 0 | 100.0% |
| Destination Score v1.0 (calibrated) | 266 | 4 | 0 | 100.0% |
| 12-month seasonality & astronomical daylight | 270 | 0 | 0 | 100.0% |
| Offline essential phrases (4 core) | 263 | 7 | 0 | 100.0% |

## Regional Summary

| Continent | Total | Full Curated Anchors | Reference-Populated | Rated (v1.0) |
|---|---:|---:|---:|---:|
| AF | 60 | 5 | 55 | 59 |
| AN | 1 | 1 | 0 | 1 |
| AS | 51 | 16 | 35 | 51 |
| CURATED_OTHER | 21 | 0 | 21 | 21 |
| EU | 51 | 21 | 30 | 51 |
| NA | 41 | 3 | 38 | 41 |
| OC | 29 | 4 | 25 | 27 |
| SA | 16 | 4 | 12 | 15 |

## Explicit `NOT_APPLICABLE` Entries

- `ATA` (Antarctica): non-civilian / uninhabited — road traffic and emergency services marked `NOT_APPLICABLE`.
- `ATF` (French Southern Territories): non-civilian / uninhabited — utilities, road traffic, phrases, and card/cash marked `NOT_APPLICABLE`.
- `BVT` (Bouvet Island): non-civilian / uninhabited — utilities, road traffic, phrases, and card/cash marked `NOT_APPLICABLE`.
- `HMD` (Heard & McDonald Islands): non-civilian / uninhabited — utilities, road traffic, phrases, and card/cash marked `NOT_APPLICABLE`.
- `IOT` (British Indian Ocean Territory): non-civilian / uninhabited — utilities, road traffic, phrases, and card/cash marked `NOT_APPLICABLE`.
- `JAN_MAYEN` (Jan Mayen): no public motor vehicle road network — driving side marked `NOT_APPLICABLE`.
- `SARK` (Sark): no public motor vehicle road network — driving side marked `NOT_APPLICABLE`.
- `SGS` (South Georgia & South Sandwich Islands): non-civilian / uninhabited — utilities, road traffic, phrases, and card/cash marked `NOT_APPLICABLE`.
- `UMI` (U.S. Outlying Islands): non-civilian / uninhabited — utilities, road traffic, phrases, and card/cash marked `NOT_APPLICABLE`.

## Closed Reserves Without Destination Score (`NOT_APPLICABLE`)

- `BVT` (Bouvet Island): Uninhabited Norwegian nature reserve; no harbour, airstrip, or public tourist access.
- `HMD` (Heard & McDonald Islands): Uninhabited Australian World Heritage reserve; landing strictly restricted to permitted scientific expeditions.
- `IOT` (British Indian Ocean Territory): Restricted military atoll (Diego Garcia); no public tourist entry allowed.
- `UMI` (U.S. Outlying Islands): Closed US wildlife refuges and military atolls; no public tourist access.

## Disputed / Uncertain PL Entry Rules (`UNKNOWN`, 0)

None — all 270 canonical destinations carry a verified entry outcome with explicit regional/conflict caveats where applicable.

## Unrated Destination Scores (`UNKNOWN`, 0 / 270)

None — all 266 accessible destinations carry calibrated v1.0 scores and 4 closed uninhabited reserves are explicitly `NOT_APPLICABLE`.
