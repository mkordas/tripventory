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
| Power socket reference values (not all independently verified) | 264 | 6 | 0 | 100.0% |
| Power nominal values with direct authority | 8 | 0 | 262 | 3.0% |
| Measurement systems | 270 | 0 | 0 | 100.0% |
| Official languages & script | 267 | 3 | 0 | 100.0% |
| Entry rules — PL citizens (direct official evidence) | 56 | 0 | 214 | 20.7% |
| Tap water guidance | 26 | 7 | 237 | 12.2% |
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

## Disputed / Uncertain PL Entry Rules (`UNKNOWN`, 214)

`ABKHAZIA`, `ABW`, `AFG`, `AGO`, `AIA`, `ALA`, `ALDERNEY`, `AND`, `ARE`, `ARG`, `ARM`, `ASCENSION_ISLAND`, `ASM`, `ATA`, `ATF`, `ATG`, `AZE`, `BDI`, `BEN`, `BES`, `BFA`, `BHR`, `BHS`, `BIH`, `BLM`, `BLR`, `BLZ`, `BMU`, `BOL`, `BONAIRE`, `BRA`, `BRB`, `BRN`, `BTN`, `BVT`, `BWA`, `CAF`, `CCK`, `CHL`, `CIV`, `CMR`, `COD`, `COG`, `COK`, `COL`, `COM`, `CPV`, `CRI`, `CUB`, `CUW`, `CXR`, `CYM`, `DJI`, `DMA`, `DOM`, `DZA`, `ECU`, `EGY`, `ERI`, `ESH`, `ETH`, `FLK`, `FRO`, `FSM`, `GAB`, `GGY`, `GHA`, `GIB`, `GIN`, `GLP`, `GMB`, `GNB`, `GNQ`, `GRD`, `GRL`, `GTM`, `GUERNSEY_ISLAND`, `GUF`, `GUM`, `GUY`, `HKG`, `HMD`, `HND`, `HTI`, `IDN`, `IMN`, `IND`, `IOT`, `IRN`, `IRQ`, `ISR`, `JAM`, `JAN_MAYEN`, `JEY`, `JOR`, `KAZ`, `KEN`, `KGZ`, `KHM`, `KIR`, `KNA`, `KOR`, `KOSOVO`, `KWT`, `LAO`, `LBN`, `LBR`, `LBY`, `LCA`, `LKA`, `LSO`, `MAC`, `MAF`, `MDA`, `MDG`, `MDV`, `MEX`, `MHL`, `MKD`, `MLI`, `MMR`, `MNG`, `MNP`, `MOZ`, `MRT`, `MSR`, `MTQ`, `MUS`, `MWI`, `MYS`, `MYT`, `NCL`, `NER`, `NFK`, `NGA`, `NIC`, `NIU`, `NORTHERN_CYPRUS`, `NPL`, `NRU`, `OMN`, `PAK`, `PAN`, `PCN`, `PER`, `PHL`, `PLW`, `PNG`, `PRI`, `PRK`, `PSE`, `PYF`, `QAT`, `REU`, `RUS`, `SABA`, `SAINT_HELENA_ISLAND`, `SARK`, `SAU`, `SDN`, `SEN`, `SGS`, `SHN`, `SINT_EUSTATIUS`, `SJM`, `SLB`, `SLE`, `SLV`, `SMR`, `SOM`, `SOMALILAND`, `SOUTH_OSSETIA`, `SPM`, `SSD`, `STP`, `SUR`, `SVALBARD`, `SWZ`, `SXM`, `SYC`, `SYR`, `TCA`, `TCD`, `TGO`, `THA`, `TJK`, `TKL`, `TKM`, `TLS`, `TON`, `TRANSNISTRIA`, `TRISTAN_DA_CUNHA`, `TTO`, `TUN`, `TUV`, `TWN`, `TZA`, `UKR`, `UMI`, `URY`, `UZB`, `VAT`, `VCT`, `VEN`, `VGB`, `VIR`, `VNM`, `VUT`, `WLF`, `WSM`, `YEM`, `ZAF`, `ZMB`, `ZWE`

## Unrated Destination Scores (`UNKNOWN`, 216 / 270)

Calibrated scoring is complete for the 54 anchor destinations in `CALIBRATION_V1.md`. The remaining destinations remain explicitly `UNKNOWN` pending dedicated editorial research (never zero or averaged).

## Entry and drinking-water evidence limits

Entry rules describe ordinary Polish passports for short tourism. A calendar-month limit is not converted into days. Canada has transport-specific eTA rules; New Zealand cruise visa rules differ, Montenegro ID stays are shorter, Namibia has an annual cap, and document validity in Türkiye and Serbia is not rounded into months. The app directs travellers to the official authority. Bangladesh is narrowly scoped to conditional single-entry tourism at Dhaka with return through the same port. Singapore uses the granted electronic visit pass; no fixed maximum is asserted.
Unknown source fields are not evidence. These records expire after their listed review date until rechecked.
Power: Fiji utility official household socket standard (AS/NZS 3112, 240 V) and EFL nominal system frequency (50 Hz; https://efl.com.fj/wp-content/uploads/2024/01/MR-42-2024-Tender-Specs.pdf) supersede the generic 220 V travel guide. Japan has 50 and 60 Hz regions. Unverified reference values cannot produce a positive compatibility verdict.
