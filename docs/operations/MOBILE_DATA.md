# Mobile data in Tripventory

## What works locally

Open `#/country/ISL`, scroll to Mobile data and choose Polish SIM. Switch to an onboard network. Return to the land network and check the arrival view. A counted flight landing today or yesterday in local time can also show the panel. Onboard status only lives in memory. The SIM country and alternative tariff flag use the account-partitioned local cache. Reset removes the selection. Balances, device answers, dates and manual stops stay in memory. Confirm the network after leaving a ferry or aircraft. A country checklist entry uses the existing account endpoint. It records preparation for that country, without verifying a purchase or installation.

Public English and Polish profiles render neutral guidance. The client stores the last successfully parsed rules under `country_roaming_v1`. Recheck the sources and dates before 2027-03-31. Update `country/roaming.tsv`, the inclusive review deadline in each TSV row and the coverage test together. Revert a bad catalogue in source control and redistribute the corrected bundle. An installed offline copy cannot be remotely revoked.

The day count includes the first day of use. An allowance ending on day three covers three days if the balance recorded today is sufficient. An unknown balance, an old reading or an earlier expiry requires confirmation. A sufficient allowance suppresses the seller comparison. The map manager shows an independent reminder for saved countries of upcoming flights. Map readiness alone proves nothing about connectivity.

Italy keeps the normal country verdict. Near Como the user is prompted to check for a Swiss network and consult [Play’s Swiss roaming terms](https://www.play.pl/roaming/szwajcaria) (checked 2027-01-01). No serving network is inferred from coordinates.

## Evidence checked 2026-12-31

The denominator is the 270 distinct map keys in `catalogue/country-profile/essentials-core.tsv`. On that day, a Polish SIM on a terrestrial network with no reported exception yields these results.

| Result | Keys | Evidence and limits |
| --- | ---: | --- |
| Usually included | 37 | 26 EU members outside Poland, 3 EEA partners, Ukraine and Moldova, 6 French outermost regions represented separately |
| Check plan | 6 | Switzerland, UK, Monaco, Andorra, San Marino and Vatican City. No assumption about a particular tariff |
| Extra charges possible | 12 | Overseas countries and territories outside the EU. Verify any individual allowance |
| Unknown | 215 | Includes aggregate BES and domestic Poland. Domestic service is excluded from a roaming purchase. No inference from sovereign or neighbouring islands |
| Conflicting records identified | 0 | No comprehensive tariff conflict audit yet |

These are classifications, with 49 cross-border membership or territory determinations and 6 conditional prompts. No individual operator tariff or checkout SKU has been certified. The 267-byte file is a compact zone index. Per-record validity, border geometries and carrier exceptions are incomplete.

- [EU membership](https://european-union.europa.eu/principles-countries-history/eu-countries_en), [Commission roaming policy](https://digital-strategy.ec.europa.eu/en/policies/roaming) and [Your Europe](https://europa.eu/youreurope/citizens/consumers/internet-telecoms/mobile-roaming-costs/index_en.htm) cover general eligibility, fair use and satellite networks. EU reciprocity with Ukraine and Moldova starts on 2026-01-01. The Commission describes negotiations with Western Balkan countries. Negotiations do not establish coverage.
- [Outermost regions](https://regions-and-cities.ec.europa.eu/policy/themes/outermost-regions_en) include French Saint-Martin. [Overseas countries and territories](https://international-partnerships.ec.europa.eu/countries/overseas-countries-and-territories_en) lists Saba, Sint Eustatius, Bonaire, Aruba, Curaçao, Sint Maarten and Saint Barthélemy separately. The [Saba country page](https://international-partnerships.ec.europa.eu/countries-obsolete/saba_en) gives background only.
- [Orange](https://www.orange.pl/view/roaming), [Play](https://www.play.pl/roaming), [Plus](https://roaming.plus.pl/) and [T-Mobile](https://www.t-mobile.pl/roaming) provided accessible roaming pages. Plus warns about cross-border network selection. Requests for the Polish foreign ministry’s Cyprus, Greece, Italy and Spain pages returned HTTP 503. On 2027-01-01 [Play Greece](https://www.play.pl/roaming/grecja) explicitly warned about the Turkish network near Kos and Chios. [Play Cyprus](https://www.play.pl/roaming/cypr) identified separate rates for Turkish networks in the north. These warnings do not establish radio boundaries. Signal boundaries near Como, in the Alps and along the Spanish coast opposite Morocco remain unverified. The Orange terms PDF returned HTTP 503. The [Plus terms](https://www.plus.pl/binaries/content/assets/plus/roaming/regulaminy-i-cenniki/20260701_regulamin_pakietow_roamingowych.pdf) dated 2026-07-01 apply to prepaid and MIX customers with additional conditions. No exception was applied to the entire brand.
- [Airalo Saba](https://www.airalo.com/saba-esim) explicitly displayed a local data package of 1 GB for 3 days with Telcell N.V. as primary network. No verified affiliate destination, checkout price or regional or global SKU. The direct MobiMatter Saba page probe returned 404. This leaves coverage unknown. Never turn NL, BQ or a regional label into SABA.
- [Airalo affiliate](https://www.airalo.com/m/resources/airalo-affiliate-program/) and [v3 packages](https://developers.partners.airalo.com/v3/list-packages-48872532e0) distinguish recommended retail and account cost. [MobiMatter affiliate](https://mobimatter.com/affiliate-partner), [API introduction](https://docs.mobimatter.com/docs/intro) and [product guide](https://docs.mobimatter.com/docs/guides/getting-products) describe merchant pricing and availability. API access alone grants no confirmed right to publish a retail quote.

## Partner controls and costs

The automated HTTP adapters remain unregistered and default to denying reservations. Zero scheduled supplier calls, zero retries and zero authorizations give zero supplier calls and zero supplier cost. There is no distributed production meter. Airalo reads at most 50 pages per adapter invocation. MobiMatter accepts available new eSIM products. Both yield hints only. No order endpoint, attribution pixel or automatic checkout is used.

### Publish a manually approved catalogue

The default is disabled. Obtain written authorization separately for mobile apps, comparison, deep links, parameter names, exact coverage, final retail price, refresh window, quotas, consent, attribution, subID, refunds and corrected reports. Only use links approved for a visitor without tracking consent. No identifier is appended. Do not copy API credentials into the catalogue. Confirm legal, store and local advertising requirements before enabling the channel.

Use a read-only private file mounted on the backend. Create a versioned UTF-8 CSV using this exact header. The example uses a reserved domain and synthetic values.

```csv
partner,sku,market,channel,keys,evidence,url,gb,days,hotspot,minor,currency,priceUntil,linkUntil,coverageUntil,availableUntil
AIRALO,TEST,PL,WEB,SABA,TEST/SABA/EXAMPLE,https://airalo.example/test?sig=AB%2FC%3D&lang=pl,1,3,true,1234,PLN,2027-01-02T00:00:00Z,2027-01-05T00:00:00Z,2027-01-04T00:00:00Z,2027-01-06T00:00:00Z
```

Each evidence token refers to an operator-reviewed record for exactly that SKU and map key. Retain the source, explicit product listing, review date and expiry in that record. Separate multiple keys and matching evidence tokens with pipes in the same order. Only approve first-connection plans with one unrestricted shared pool measured in decimal GB and 24-hour days. Exclude KYC-dependent, top-up, daily-limit and uncertain products. Leave GB and days empty together for a verified destination link only. Leave minor, currency and priceUntil empty together for a link without a confirmed price. Deadlines are exclusive ISO instants. Never treat recommended or wholesale prices as checkout prices.

Set Spring properties through backend environment variables. Use comma-separated values without spaces for lists. Replace `AIRALO` with `MOBIMATTER` for the other partner and `WEB` with `ANDROID` or `IOS` only with separate authorization. The only supported sales market is PL.

| Environment variable | Example or meaning |
| --- | --- |
| TRIPVENTORY_MOBILE_ENABLED | `false` until the reviewed release |
| TRIPVENTORY_MOBILE_FILE | `/run/approved/mobile-v1.csv` |
| TRIPVENTORY_MOBILE_HOSTS | `AIRALO.PL.WEB=airalo.example` |
| TRIPVENTORY_MOBILE_PARAMETERS | `AIRALO.PL.WEB=sig,AIRALO.PL.WEB=lang` |
| TRIPVENTORY_MOBILE_DESTINATIONS | `AIRALO.PL.WEB/TEST=<lowercase SHA-256 of exact approved URL bytes>` |
| TRIPVENTORY_MOBILE_MANAGE | `false` by default. Set `true` only on a trusted writer with shared-volume locking and atomic rename support. |
| TRIPVENTORY_MOBILE_APPROVALS | Independent comma-separated SHA-256 digests for every reviewed complete record as described below |
| TRIPVENTORY_MOBILE_PRICES | `AIRALO.PL.WEB/TEST` only with exact retail rights |
| TRIPVENTORY_MOBILE_BLOCK | Any of `PL`, `WEB`, `ANDROID`, `IOS`, `AIRALO`, `MOBIMATTER`, `AIRALO/TEST`, `SABA` |

Approve the **entire row** against a separate record containing the market, channel, exact SKU and islands, voucher terms, price if authorized, evidence date, URL and expirations. Never generate approvals from an unreviewed feed. On the trusted review workstation use the following command on the independently verified CSV. A single change to any field, including the evidence reference or expiry date, requires another approval. Keep the resulting pins separate from the writable publication directory.

```sh
python3 - approved.csv <<'PYTHON'
import csv, hashlib, sys
with open(sys.argv[1], encoding="utf-8-sig", newline="") as source:
    rows = csv.reader(source)
    next(rows)
    for row in rows:
        assert len(row) == 16 and not any("\0" in field for field in row)
        print(hashlib.sha256("\0".join(row).encode()).hexdigest())
PYTHON
```

Obtain a pin from the independently approved URL with `printf %s "$APPROVED_URL" | sha256sum`. Do not use a URL from an unverified supplier import. A changed signature requires reapproval. Configure the approval lists first. With catalogue-write scope, send a JSON object with `csvText` to `POST /api/v1/admin/reference/mobile-offers/preview`. Inspect additions, removals, changed entries and price permissions. This operation never publishes a file. Use a staging deployment and check `GET /api/v1/admin/reference/mobile-offers`. Only after approval, switch the file and enable the server configuration. Restart all replicas for environment changes. For file-only updates, stage a complete file on the same filesystem and atomically rename it over the configured path. The existing Spring scheduler reads at most 1,000,001 bytes on each enabled replica, first at startup and then 60 seconds after each check. It makes no supplier requests. A missing, oversized or malformed file clears the live snapshot on that replica at the next check. Inspect the admin response for INVALID, a missing or stalled lastCheckEpochSeconds when enabled, and unexpected channel counts. Restore the last reviewed file by atomic rename. Restart only if approval lists also changed. Block SABA to suppress every affected SKU, including regional products. Block lists are read at startup. Previously opened sheets may still display an offer. Each outbound action rechecks the full product against the server using `verify=true`. This reads the mounted file independently of the periodic snapshot. A changed product, expired price, missing record, offline mode or timeout cancels the action. The partner receives no request during verification.

### Administration

The protected page is `GET /api/v1/admin/reference/mobile`. Use the existing catalogue OIDC scope for the page and all same-origin requests. Ordinary Tripventory accounts cannot grant it. An authenticated admin browser environment that supplies that bearer header is required. Never paste a token into the page or put it in a URL. The controller is unavailable under the local and geonames-import profiles. The page displays the last check, per-channel counts, previews, publication controls and settlement totals. It does not implement a new sign-in mechanism.

With management enabled, mount a dedicated private directory for the writer. All readers must see the same atomically replaced file. Set permissions so the file created by the writer can be read by those replicas. Use `POST /api/v1/admin/reference/mobile-offers/update` and a JSON object. Use `{"action":"publish","csvText":"..."}` after preview. Use `{"action":"disable","key":"SABA"}` to remove even regional products for that island or specify an exact product, channel or partner. Use `{"action":"stop"}` for all products. The empty file state is STOPPED. Other replicas see the change on the next scheduled check and recheck before opening a link. The previous valid file, including an explicit empty stop, is saved as `.previous`. Before using `{"action":"rollback"}`, independently verify that all restored products remain permitted. A rollback can restore a previously disabled island. The same row and URL approvals apply. A revoked contractual approval must also be removed from the independently maintained configuration.

At zero traffic an enabled replica reads up to 1,000,001 bytes at startup and once per 60 seconds after completion, at most 1,440 scheduled reads per day. Each verification adds at most 1,000,001 bytes. A normal list request reads memory. Test coverage includes 10,000 list calls and a second reader observing a revocation. No cap on the number of incoming verification requests is claimed. The supplier-call budget is zero for each partner in this build.

On the country card select a Polish SIM, confirm eSIM compatibility and request a comparison. The app asks the existing backend for all approved offers for the channel. Data requirements, line choice, itinerary and dates stay on the device. Filters operate on the in-memory result. Click only an approved sandbox destination during testing. The existing checklist records readiness independently of clicks. Automated supplier publication and attribution remain unavailable.

## Preview a normalized statement

The existing reference data controller exposes `POST /api/v1/admin/reference/affiliate-revenue/preview` outside the local and geonames-import profiles. It requires `SCOPE_tripventory.catalogue.write`. Supply JSON containing `csvText` and optionally `columns`, a mapping from canonical names to source headers. Remove extra columns and personal information first. This v1 format is internal. It accepts both AIRALO and MOBIMATTER.

```csv
partner,transaction,item,revision,stage,minor,currency
AIRALO,SYNTH,TEST,1,APPROVED,800,PLN
AIRALO,SYNTH,TEST,1,APPROVED,800,PLN
AIRALO,SYNTH,TEST,2,PAID,800,PLN
AIRALO,SYNTH,TEST,3,REVERSED,300,PLN
```

Submit full histories. PENDING and APPROVED set amounts. REJECTED closes a pending amount. PAID and REVERSED are positive deltas. A duplicate revision with different content invalidates the batch. The fixture yields 500 minor units net and 800 paid. Outstanding is −300. The preview groups by partner and currency and writes nothing. Import normalized events through `POST /api/v1/admin/reference/affiliate-revenue/import` with the same body. The summary is `GET /api/v1/admin/reference/affiliate-revenue`. The transaction uses a PostgreSQL advisory lock and rejects conflicting revisions. Import the approval before a separate reversal file. Only opaque nonpersonal statement keys are permitted. There is no subID attribution or cohort denominator.

The schema is exercised by the isolated test fixture `backend/src/test/resources/fixtures/mobile-ledger.sql`. No Flyway version was assigned. Production summary and import report HTTP 503 until an approved migration is present. Do not install the fixture in production. The test uses separate connections and concurrent writers. It does not restart the whole server.

## Verification

```sh
./gradlew -Ptripventory.webOnly=true :shared:jvmTest --tests 'io.tripventory.shared.connect.*'
./gradlew -Ptripventory.webOnly=true :backend:test --tests 'io.tripventory.roaming.*'
./gradlew -Ptripventory.webOnly=true :composeApp:compileKotlinWasmJs
TRIPVENTORY_E2E_INCLUDE_TAGS=smoke bash scripts/run-web-e2e.sh --tests '*CountryProfileWebE2ETest.Saba requires*'
bash scripts/screenshots.sh --registry country-profile-mobile
```

The shared route selector takes prevalidated plans, UTC hour intervals and one data requirement per stop. Only first-use plans are admitted. The engine supports repeatable purchases when explicitly enabled. Published products default to one purchase. The country profile and planned flight details use available planned flight dates, an exact country name match and linked airports. A same-airport connection of six hours or less is skipped. This heuristic cannot resolve every transit override. The final stop defaults to three editable days. Manually appended undated stops are consecutive. Click Trip and data to edit dates, packages and demand offline. Full trip grouping, nonflight itinerary import, GPS and Flight Pulse are outstanding. Recheck that expired prices disappear, expired coverage removes the plan and an island with no exact evidence remains a gap. The fixture for Uganda and Rwanda uses synthetic PLN prices. No customer prices are bundled.
