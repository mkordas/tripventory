# Country Profile Coverage Report (Full 270 Deep Matrix)

Generated: `2026-12-24` by `scripts/country_profile/build_country_profile_data.py`

Total canonical destinations: **270** (249 ISO 3166-1 + 21 curated units).
Epistemic policy: **Verified**, **Not Applicable**, and **Unknown (Gap)** are tracked separately. No values are fabricated, inferred from GDP/continent, or replaced with blanket defaults. High-stakes entry rules and drinking-water guidance strictly require reviewed direct official evidence with expiration dates; unreviewed destinations stay explicitly `UNKNOWN`.

## Field Coverage Matrix (All 270 Canonical Destinations)

| Field | Verified | Not Applicable | Unknown (Gap) | Accounted |
|---|---:|---:|---:|---:|
| IANA time zones (`zone1970.tab` + curated) | 270 | 0 | 0 | 100.0% |
| Currency (ISO 4217) | 270 | 0 | 0 | 100.0% |
| Calling prefix (ITU E.164) | 266 | 4 | 0 | 100.0% |
| Emergency numbers (direct official service evidence) | 257 | 7 | 6 | 97.8% |
| Atlas total area (km²) | 270 | 0 | 0 | 100.0% |
| Atlas highest point (m) | 270 | 0 | 0 | 100.0% |
| Editorial headline & sourced fact | 270 | 0 | 0 | 100.0% |
| Population (existing repo) | 270 | 0 | 0 | 100.0% |
| Travel safety (existing repo) | 173 | 0 | 97 | 64.1% |
| Driving side | 261 | 9 | 0 | 100.0% |
| Power socket reference values (not all independently verified) | 264 | 6 | 0 | 100.0% |
| Power nominal values with direct authority | 173 | 0 | 97 | 64.1% |
| Measurement systems | 270 | 0 | 0 | 100.0% |
| Official languages & script | 267 | 3 | 0 | 100.0% |
| Entry rules — PL citizens (direct official evidence) | 116 | 0 | 154 | 43.0% |
| Tap water guidance (direct official evidence) | 240 | 7 | 23 | 91.5% |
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

## Entry Rules Pending Direct Official Evidence (`UNKNOWN`, 154)

`ABKHAZIA`, `AFG`, `AIA`, `ALA`, `AND`, `ARG`, `ARM`, `ATA`, `ATF`, `ATG`, `AZE`, `BDI`, `BEN`, `BES`, `BHR`, `BIH`, `BLM`, `BMU`, `BOL`, `BONAIRE`, `BRA`, `BRB`, `BRN`, `BTN`, `BVT`, `BWA`, `CAF`, `CHL`, `CIV`, `CMR`, `COK`, `COL`, `COM`, `CPV`, `CUB`, `CYM`, `DMA`, `DOM`, `DZA`, `ECU`, `EGY`, `ERI`, `ESH`, `FLK`, `FRO`, `FSM`, `GGY`, `GHA`, `GIB`, `GIN`, `GLP`, `GMB`, `GNB`, `GNQ`, `GRD`, `GRL`, `GTM`, `GUERNSEY_ISLAND`, `GUF`, `GUM`, `GUY`, `HKG`, `HMD`, `HND`, `HTI`, `IOT`, `IRN`, `ISR`, `JAM`, `KAZ`, `KEN`, `KGZ`, `KHM`, `KIR`, `KNA`, `KOSOVO`, `LBR`, `LBY`, `LCA`, `LKA`, `LSO`, `MAC`, `MAF`, `MDA`, `MDG`, `MHL`, `MLI`, `MNP`, `MOZ`, `MRT`, `MTQ`, `MUS`, `MWI`, `MYS`, `MYT`, `NER`, `NFK`, `NIC`, `NIU`, `NORTHERN_CYPRUS`, `NPL`, `NRU`, `PAN`, `PCN`, `PER`, `PLW`, `PRI`, `PRK`, `PRY`, `PSE`, `PYF`, `SABA`, `SAU`, `SDN`, `SEN`, `SGS`, `SHN`, `SJM`, `SLV`, `SMR`, `SOM`, `SOMALILAND`, `SOUTH_OSSETIA`, `SPM`, `SRB`, `SSD`, `STP`, `SUR`, `SVALBARD`, `SWZ`, `SYC`, `SYR`, `TCA`, `TJK`, `TKM`, `TON`, `TRANSNISTRIA`, `TTO`, `TUN`, `TUV`, `TWN`, `UKR`, `UMI`, `URY`, `UZB`, `VAT`, `VEN`, `VGB`, `VIR`, `VUT`, `YEM`, `ZAF`, `ZMB`, `ZWE`

## Unrated Destination Scores (`UNKNOWN`, 0 / 270)

None — all 266 accessible destinations carry calibrated v1.0 scores and 4 closed uninhabited reserves are explicitly `NOT_APPLICABLE`.

## Entry and drinking-water evidence limits

Jan Mayen requires advance island-specific permission: official access is restricted during construction through winter 2027/28; no ordinary 90-day visa-free rule. New Caledonia's High Commission confirms EU identity-card/passport eligibility for short stays and separate long-stay rules; no fixed tourism cap is asserted, and carriers/transit may require a passport. Equatorial Guinea and Liberia remain UNKNOWN for Polish passports pending route-specific authority confirmation; British-citizen advice does not establish their entry rule.
Grenada has no single verified national ambulance number; the linked authority gives hospital-specific contacts. Residual leads for 6 emergency, 23 water and 90 power records remain in the research registry, not marked verified. Estimated mains data stay visible as reference only; unknown water and emergency contacts require local confirmation.

Entry rules describe ordinary Polish passports for short tourism. A calendar-month limit is not converted into days. Canada has transport-specific eTA rules; New Zealand cruise visa rules differ, Montenegro ID stays are shorter, Namibia has an annual cap, Angola permits 30 days per entry within 90 days per year with passport validity exceeding six months and an international vaccination certificate if required, and document validity in Türkiye is not rounded into months; Serbia remains an unverified source lead. The app directs travellers to the official authority. Bangladesh is narrowly scoped to conditional single-entry tourism at Dhaka with return through the same port. Singapore uses the granted electronic visit pass; no fixed maximum is asserted. For the UAE, the Polish embassy and UAE MoFA confirm visa-free tourism for ordinary Polish passport holders for 90 days in 180, six months' passport validity at entry, and the Polish embassy explicitly rejects temporary passports for entry.
The 2026-12-25 entry audit directly replayed nine country-specific sources (Thailand, Oman, Qatar, Philippines, Korea, Vietnam, Mexico, Russia, Tanzania). Odyseusz-only research leads remain in the source registry and link to destination guidance but export UNKNOWN without review dates or admission assertions. Guyana’s entry route remains unknown for ordinary Polish passports; its official pre-authorized arrival service is retained only as a research lead. Korea’s verified K-ETA exemption ends 2026-12-31; the rule expires then rather than asserting an unreplayed 2027 extension. Mexico’s migration authority lists Poland as visa-free and specifies a valid document; article 52 limits non-remunerated visitor status to at most 180 days, not a guaranteed grant. Russia’s e-visa route has a 30-day stay cap and designated crossings; Poland advises against travel (https://www.gov.pl/web/dyplomacja/ostrzezenie-przed-podrozami-do-rosji). Tanzania’s ordinary visa has up to 90 days validity, but no guaranteed stay duration is asserted.
Unknown source fields are not evidence. These records expire after their listed review date until rechecked.
Power: Fiji utility official household socket standard (AS/NZS 3112, 240 V) and EFL nominal system frequency (50 Hz; https://efl.com.fj/wp-content/uploads/2024/01/MR-42-2024-Tender-Specs.pdf) supersede the generic 220 V travel guide. Japan has 50 and 60 Hz regions. Unverified reference values cannot produce a positive compatibility verdict.
