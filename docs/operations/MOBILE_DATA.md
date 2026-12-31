# Mobile data in Tripventory

## What works locally

Open `#/country/ISL`, scroll to Mobile data and choose Polish SIM. Switch to an onboard network. Return to the land network and check the arrival view. A counted flight landing today can also show the panel. The selection is in memory and expires with the screen. A country checklist entry uses the existing account endpoint. It records preparation for that country, without verifying a purchase or installation.

Public English and Polish profiles render neutral guidance. The client stores the last successfully parsed rules under `country_roaming_v1`. Recheck the sources and dates before 2027-03-31. Update `country/roaming.tsv`, the date bounds in `Roaming.kt` and the coverage test together. Revert a bad catalogue in source control and redistribute the corrected bundle. An installed offline copy cannot be remotely revoked.

## Evidence checked 2026-12-31

The denominator is the 270 distinct map keys in `catalogue/country-profile/essentials-core.tsv`. On that day, a Polish SIM on a terrestrial network with no reported exception yields these results.

| Result | Keys | Evidence and limits |
| --- | ---: | --- |
| Usually included | 38 | 27 EU members including domestic Poland, 3 EEA partners, Ukraine and Moldova, 6 French outermost regions represented separately |
| Check plan | 6 | Switzerland, UK, Monaco, Andorra, San Marino and Vatican City. No assumption about a particular tariff |
| Extra charges possible | 12 | Overseas countries and territories outside the EU. Verify any individual allowance |
| Unknown | 214 | Includes aggregate BES. No inference from sovereign or neighbouring islands |
| Conflicting records identified | 0 | No comprehensive tariff conflict audit yet |

These are classifications, with 50 membership or territory determinations and 6 conditional prompts. No individual operator tariff or checkout SKU has been certified. The 267-byte file is a compact zone index. Per-record validity, border geometries and carrier exceptions are incomplete.

- [EU membership](https://european-union.europa.eu/principles-countries-history/eu-countries_en), [Commission roaming policy](https://digital-strategy.ec.europa.eu/en/policies/roaming) and [Your Europe](https://europa.eu/youreurope/citizens/consumers/internet-telecoms/mobile-roaming-costs/index_en.htm) cover general eligibility, fair use and satellite networks. EU reciprocity with Ukraine and Moldova starts on 2026-01-01. The Commission describes negotiations with Western Balkan countries. Negotiations do not establish coverage.
- [Outermost regions](https://regions-and-cities.ec.europa.eu/policy/themes/outermost-regions_en) include French Saint-Martin. [Overseas countries and territories](https://international-partnerships.ec.europa.eu/countries/overseas-countries-and-territories_en) lists Saba, Sint Eustatius, Bonaire, Aruba, Curaçao, Sint Maarten and Saint Barthélemy separately. The [Saba country page](https://international-partnerships.ec.europa.eu/countries-obsolete/saba_en) gives background only.
- [Orange](https://www.orange.pl/view/roaming), [Play](https://www.play.pl/roaming), [Plus](https://roaming.plus.pl/) and [T-Mobile](https://www.t-mobile.pl/roaming) provided accessible roaming pages. Plus warns about cross-border network selection. Requests for the Polish foreign ministry’s Cyprus, Greece, Italy and Spain pages returned HTTP 503. Specific border warnings remain unverified.
- [Airalo Saba](https://www.airalo.com/saba-esim) explicitly displayed a local data package of 1 GB for 3 days with Telcell N.V. as primary network. No verified affiliate destination, checkout price or regional or global SKU. The direct MobiMatter Saba page probe returned 404. This leaves coverage unknown. Never turn NL, BQ or a regional label into SABA.
- [Airalo affiliate](https://www.airalo.com/m/resources/airalo-affiliate-program/) and [v3 packages](https://developers.partners.airalo.com/v3/list-packages-48872532e0) distinguish recommended retail and account cost. [MobiMatter affiliate](https://mobimatter.com/affiliate-partner), [API introduction](https://docs.mobimatter.com/docs/intro) and [product guide](https://docs.mobimatter.com/docs/guides/getting-products) describe merchant pricing and availability. API access alone grants no confirmed right to publish a retail quote.

## Partner controls and costs

Both adapters are unregistered and default to denying reservations. There is no live scheduler, customer link, order call, pixel, attribution or partner secret configuration. Cost for each partner is zero at present. Zero scheduled runs times any pages plus zero retries and zero authorizations gives zero calls. There is no distributed production meter yet. The Airalo HTTP adapter limits requests to 50 pages. MobiMatter only accepts available new eSIM products. Both yield supplier hints for further review. No operator can enable sales by setting a key in this revision.

Before activation, obtain written approval per market and channel for mobile apps, comparison, deep links, allowed parameters and hosts, exact product coverage, retail rights, refresh frequency, quotas, subID, consent, attribution window, refunds and report corrections. Verify a partner-approved test link in a sandbox without generating commission. Require an audited publication path, shared budgets, explicit island proof, emergency suppression and rollback before enabling any link.

## Preview a normalized statement

The existing reference data controller exposes `POST /api/v1/admin/reference/affiliate-revenue/preview` outside the local and geonames-import profiles. It requires `SCOPE_tripventory.catalogue.write`. Supply JSON containing `csvText` and optionally `columns`, a mapping from canonical names to source headers. Remove extra columns and personal information first. This v1 format is internal. It accepts both AIRALO and MOBIMATTER.

```csv
partner,transaction,item,revision,stage,minor,currency
AIRALO,SYNTH,TEST,1,APPROVED,800,PLN
AIRALO,SYNTH,TEST,1,APPROVED,800,PLN
AIRALO,SYNTH,TEST,2,PAID,800,PLN
AIRALO,SYNTH,TEST,3,REVERSED,300,PLN
```

Submit full histories. PENDING and APPROVED set amounts. REJECTED closes a pending amount. PAID and REVERSED are positive deltas. A duplicate revision with different content invalidates the batch. The fixture yields 500 minor units net and 800 paid. Outstanding is −300. The preview groups by partner and currency and writes nothing. It cannot provide historical KPIs or durable settlement reconciliation.

## Verification

```sh
./gradlew -Ptripventory.webOnly=true :shared:jvmTest --tests 'io.tripventory.shared.connect.*'
./gradlew -Ptripventory.webOnly=true :backend:test --tests 'io.tripventory.roaming.PartnerTest'
./gradlew -Ptripventory.webOnly=true :composeApp:compileKotlinWasmJs
bash scripts/screenshots.sh --registry country-profile-mobile-isl-phone
```

The shared route selector takes prevalidated plans, UTC hour intervals and one data requirement per stop. Each SKU starts on first use and can be purchased once. It has no production offer source or itinerary UI yet. Recheck that expired prices disappear, expired coverage removes the plan and an island with no exact evidence remains a gap. The fixture for Uganda and Rwanda uses synthetic PLN prices. No customer prices are bundled.
