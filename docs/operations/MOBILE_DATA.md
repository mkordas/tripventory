# Mobile data in Tripventory

## Campaign attribution

Apply the campaign migration before upgrading the API. Register static non-personal codes via TRIPVENTORY_MOBILE_CAMPAIGNS, for example `AIRALO/WEB_TEST,MOBIMATTER/IOS_TEST`. Only register a code already present in an independently approved partner link, confirmed in the partner report. Never reuse a code for a different placement. Keep historical approvals for late reports. No changes are made to outbound URLs.

An optional eighth statement column `campaign` (or its mapped header) assigns net commission automatically on import. The seven-column format still works. A missing or unknown code alone leaves net revenue unattributed. A valid code on a later revision or replay attaches to the same partner, transaction and item, including corrections. Conflicting approved codes reject the transaction. The dashboard separates attributed and unattributed net by partner and currency. No visitor identifier, click history, report download or pixel is involved. Campaign totals are partner-reported, not proof of an individual click.

## Campaign performance

In Affiliate Revenue expand Campaign performance. Use one programme, currency, channel, placement, territory and period at a time after the partner attribution and correction windows close. Record eligibility before exposure. Keep public visits separate from trips. Enter gross approved commission and positive reversals in minor units. Zero means measured zero. Leave missing counts or adjustments blank. The calculator does not infer a campaign from unattributed settlement, collect visitor data or persist the inputs. A trusted source of cohort totals is still required.

## What works locally

Open `#/country/ISL`, scroll to Mobile data and choose Polish SIM. Switch to an onboard network. Return to the land network and check the arrival view. A counted flight landing today or yesterday in local time can also show the panel. Onboard status only lives in memory. The SIM country and alternative tariff flag use the account-partitioned local cache. Reset removes the selection. Balances, device answers, dates and manual stops stay in memory. Confirm the network after leaving a ferry or aircraft. A country checklist entry uses the existing account endpoint. It records preparation for that country, without verifying a purchase or installation.

Public English and Polish profiles render neutral guidance. The client stores the last successfully parsed rules under `country_roaming_v1`. Recheck the sources and dates before 2027-03-31. Update `country/roaming.tsv`, the inclusive review deadline in each TSV row and the coverage test together. Revert a bad catalogue in source control and redistribute the corrected bundle. An installed offline copy cannot be remotely revoked.

The day count includes the first day of use. An allowance ending on day three covers three days if the balance recorded today is sufficient. An unknown balance, an old reading or an earlier expiry requires confirmation. A sufficient allowance suppresses the seller comparison. The map manager shows an independent reminder for saved countries of upcoming flights. Map readiness alone proves nothing about connectivity.

Italy keeps the normal country verdict. Near Como the user is prompted to check for a Swiss network and consult [Play’s Swiss roaming terms](https://www.play.pl/roaming/szwajcaria) (checked 2027-01-01). No serving network is inferred from coordinates.

## Evidence checked 2027-01-01

The denominator is the 270 distinct map keys in `catalogue/country-profile/essentials-core.tsv`. On that day, a Polish SIM on a terrestrial network with no reported exception yields these results.

| Result | Keys | Evidence and limits |
| --- | ---: | --- |
| Usually included | 37 | 26 EU members outside Poland, 3 EEA partners, Ukraine and Moldova, 6 French outermost regions represented separately |
| Check plan | 34 | Includes UK subdivisions, Western Balkans and territories with uncertain local treatment |
| Extra charges possible | 190 | 12 OCT keys plus 178 explicit destinations outside the published RLAH area for Polish lines. Verify individual allowances |
| Unknown | 9 | Includes aggregate BES and domestic Poland. Domestic service is excluded from a roaming purchase. No inference from sovereign or neighbouring islands |
| Conflicting records identified | 0 | No comprehensive tariff conflict audit yet |

The OUTSIDE list is a conservative exposure warning based on the [EU coverage summary](https://europa.eu/youreurope/citizens/consumers/internet-telecoms/mobile-roaming-costs/index_en.htm) reviewed on 2027-01-01, applicable from that date. It does not assert a charge, available mobile service or eSIM coverage. Unknown keys never inherit this classification. No individual operator tariff or checkout SKU has been certified. Border geometries and carrier exceptions remain incomplete.

- [EU membership](https://european-union.europa.eu/principles-countries-history/eu-countries_en), [Commission roaming policy](https://digital-strategy.ec.europa.eu/en/policies/roaming) and [Your Europe](https://europa.eu/youreurope/citizens/consumers/internet-telecoms/mobile-roaming-costs/index_en.htm) cover general eligibility, fair use and satellite networks. EU reciprocity with Ukraine and Moldova starts on 2026-01-01. The Commission describes negotiations with Western Balkan countries. Negotiations do not establish coverage.
- [Outermost regions](https://regions-and-cities.ec.europa.eu/policy/themes/outermost-regions_en) include French Saint-Martin. [Overseas countries and territories](https://international-partnerships.ec.europa.eu/countries/overseas-countries-and-territories_en) lists Saba, Sint Eustatius, Bonaire, Aruba, Curaçao, Sint Maarten and Saint Barthélemy separately. The [Saba country page](https://international-partnerships.ec.europa.eu/countries-obsolete/saba_en) gives background only.
- [Orange](https://www.orange.pl/view/roaming), [Play](https://www.play.pl/roaming), [Plus](https://roaming.plus.pl/) and [T-Mobile](https://www.t-mobile.pl/roaming) provided accessible roaming pages. Plus warns about cross-border network selection. Requests for the Polish foreign ministry’s Cyprus, Greece, Italy and Spain pages returned HTTP 503. On 2027-01-01 [Play Greece](https://www.play.pl/roaming/grecja) explicitly warned about the Turkish network near Kos and Chios. [Play Cyprus](https://www.play.pl/roaming/cypr) identified separate rates for Turkish networks in the north. These warnings do not establish radio boundaries. Signal boundaries near Como, in the Alps and along the Spanish coast opposite Morocco remain unverified. The Orange terms PDF returned HTTP 503. The [Plus terms](https://www.plus.pl/binaries/content/assets/plus/roaming/regulaminy-i-cenniki/20260701_regulamin_pakietow_roamingowych.pdf) dated 2026-07-01 apply to prepaid and MIX customers with additional conditions. No exception was applied to the entire brand.
- [Airalo Saba](https://www.airalo.com/saba-esim) explicitly displayed a local data package of 1 GB for 3 days with Telcell N.V. as primary network. No verified affiliate destination, checkout price or regional or global SKU. The direct MobiMatter Saba page probe returned 404. This leaves coverage unknown. Never turn NL, BQ or a regional label into SABA.
- [Airalo affiliate](https://www.airalo.com/m/resources/airalo-affiliate-program/) and [v3 packages](https://developers.partners.airalo.com/v3/list-packages-48872532e0) distinguish recommended retail and account cost. [MobiMatter affiliate](https://mobimatter.com/affiliate-partner), [API introduction](https://docs.mobimatter.com/docs/intro) and [product guide](https://docs.mobimatter.com/docs/guides/getting-products) describe merchant pricing and availability. API access alone grants no confirmed right to publish a retail quote.

## Partner controls and costs

No supplier calls or paid spend are enabled by default. Rendering, manual refresh, changing SIM, route optimization and click verification use no supplier API. Statement imports are manual and have a separate zero network budget.

### Optional catalogue staging

Use backend environment variables on every production replica. The local and geonames-import profiles have no scheduler. Keep the following defaults until the programme confirms free page calls and permission to store availability hints. Never put a real secret into a manifest, test or client.

| Variable suffix after `TRIPVENTORY_MOBILE_AIRALO_` or `TRIPVENTORY_MOBILE_MOBIMATTER_` | Default | Authorized example |
| --- | --- | --- |
| `AUTHORIZED` | false | true only with written permission |
| `FREE` | 0 | 4 free requests per UTC day for Airalo, 2 for MobiMatter |
| `KEY` | empty | secret manager reference to Airalo bearer token or MobiMatter API key |
| `MERCHANT` | empty | MobiMatter merchant ID only |
| `PAGES` | empty | Airalo 2, maximum 50 and no more than FREE. MobiMatter uses one response |
| `TIMEOUT` | 10 | 1–15 seconds per page |
| `STAGED` | false | true to require a recent matched SKU as well as manual approval |
| `HINTS` | empty | `TEST=BQ,OTHER=NL\|PL` in sorted code order, synthetic only |

Every 15 minutes each deployment checks for due work. PostgreSQL admits one lease per partner per 12 h. Each page reserves against the shared UTC budget before I/O, including failed requests. No immediate retries or token acquisition. Three consecutive failures open the circuit with delayed probes. Backoff starts at 12 h and rises to 96 h with jitter and Retry-After. A failed fetch preserves the previous complete stage. Each response is limited to 4,000,000 bytes. Monitor `sources` at the authenticated status endpoint for FAILED, OPEN, a stale RUNNING lease, no recent success or calls reaching the daily limit. Rotate credentials separately. Stop fetching by setting AUTHORIZED=false on all replicas. Use Stop all offers first for an immediate retail shutdown.

In the example, 2 runs × 2 Airalo pages × 1 market × 0 PLN = 0 PLN, capped at 4 reservations per UTC day. MobiMatter has 2 runs × 1 page × 1 market × 0 PLN = 0 PLN, capped at 2. Both caps default to zero. The server does not buy calls or verify billing terms. The local integration test simulates 1 success and 1 throttled response for each programme and races the final free reservation across replicas.

The stage contains only SKU and country hints. With STAGED=true a missing SKU, changed hint or stage older than 24 h prevents listing and click verification. Check stagingBlocked before publication. A hint can never prove island coverage. Availability and rate data still require a separately approved import. No affiliate traffic, order endpoint or tracking pixel is used by staging.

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

Approve the **entire row** against a separate record containing the market, channel, exact SKU and islands, voucher terms, price if authorized, evidence date, URL and expirations. Never generate approvals from an unreviewed feed. On a private workstation prepare an independent review CSV from the contract and evidence, with the same 16 columns followed by `reviewRef,linkApproved,priceApproved,repeatApproved`. Use a nonsecret record ID and explicit yes/no decisions for that partner, SKU and channel. For example, append `,EXAMPLE,yes,no,no` for an approved link without price or repeat rights after removing all quote fields in both files. Never auto-fill decisions from a supplier feed. Link approval requires the comparison and consent conditions above.

```sh
umask 077
python3 scripts/test_mobile_approvals.py
python3 scripts/mobile_approvals.py /private/candidate.csv /private/review.csv /private/controls.env
```

The offline check compares every field, including the original URL bytes, evidence references and exclusive deadlines (use UTC seconds ending in Z). It writes a new disabled configuration, without URLs or access credentials. Keep this file separate from the publication directory. The tool cannot verify contracts or authenticate a reviewer. Backend preview is still required for final URI, currency and staging checks. Every change requires fresh approval. Tests use synthetic data with a fixed clock.

Configure the approval lists first. With catalogue-write scope, send a JSON object with `csvText` to `POST /api/v1/admin/reference/mobile-offers/preview`. Inspect additions, removals, changed entries and price permissions. This operation never publishes a file. Use a staging deployment and check `GET /api/v1/admin/reference/mobile-offers`. Only after approval, switch the file and enable the server configuration. Restart all replicas for environment changes. For file-only updates, stage a complete file on the same filesystem and atomically rename it over the configured path. The existing Spring scheduler reads at most 1,000,001 bytes on each enabled replica, first at startup and then 60 seconds after each check. It makes no supplier requests. A missing, oversized or malformed file clears the live snapshot on that replica at the next check. Inspect the admin response for INVALID, a missing or stalled lastCheckEpochSeconds when enabled, and unexpected channel counts. Restore the last reviewed file by atomic rename. Restart only if approval lists also changed. Block SABA to suppress every affected SKU, including regional products. Block lists are read at startup. Previously opened sheets may still display an offer. Each outbound action rechecks the full product against the server using `verify=true`. This reads the mounted file independently of the periodic snapshot. A changed product, expired price, missing record, offline mode or timeout cancels the action. The partner receives no request during verification.

### Administration

The protected page is `GET /api/v1/admin/reference/mobile`. Use the existing catalogue OIDC scope for the page and all same-origin requests. Ordinary Tripventory accounts cannot grant it. An authenticated admin browser environment that supplies that bearer header is required. Never paste a token into the page or put it in a URL. The controller is unavailable under the local and geonames-import profiles. The page displays the last check, per-channel counts, previews, publication controls and settlement totals. It does not implement a new sign-in mechanism.

With management enabled, mount a dedicated private directory for the writer. All readers must see the same atomically replaced file. Set permissions so the file created by the writer can be read by those replicas. Use `POST /api/v1/admin/reference/mobile-offers/update` and a JSON object. Use `{"action":"publish","csvText":"..."}` after preview. Use `{"action":"disable","key":"SABA"}` to remove even regional products for that island or specify an exact product, channel or partner. Use `{"action":"stop"}` for all products. The empty file state is STOPPED. Other replicas see the change on the next scheduled check and recheck before opening a link. The previous valid file, including an explicit empty stop, is saved as `.previous`. Before using `{"action":"rollback"}`, independently verify that all restored products remain permitted. A rollback can restore a previously disabled island. The same row and URL approvals apply. A revoked contractual approval must also be removed from the independently maintained configuration.

At zero traffic an enabled replica reads up to 1,000,001 bytes at startup and once per 60 seconds after completion, at most 1,440 scheduled reads per day. Each verification adds at most 1,000,001 bytes. A normal list reads the manifest from memory. Staged products add one SQL query per required partner. Non-PLN prices add two batched local cache queries for both FX directions. Test coverage includes 10,000 list calls and a second reader observing a revocation. No cap on the number of incoming verification requests is claimed. The default supplier-call budget is zero for each partner.

On the country card select a Polish SIM, confirm eSIM compatibility and request a comparison. The app asks the existing backend for all approved offers for the channel. Data requirements, line choice, itinerary and dates stay on the device. Filters operate on the in-memory result. Click only an approved sandbox destination during testing. The existing checklist records readiness independently of clicks. Publication requires review. Campaign attribution runs on statement import. Individual click attribution is disabled.

## Preview a normalized statement

The existing reference data controller exposes `POST /api/v1/admin/reference/affiliate-revenue/preview` outside the local and geonames-import profiles. It requires `SCOPE_tripventory.catalogue.write`. Supply JSON containing `csvText` and optionally `columns`, a mapping from canonical names to source headers. Remove extra columns and personal information first. This v1 format is internal. It accepts both AIRALO and MOBIMATTER.

```csv
partner,transaction,item,revision,stage,minor,currency
AIRALO,SYNTH,TEST,1,APPROVED,800,PLN
AIRALO,SYNTH,TEST,1,APPROVED,800,PLN
AIRALO,SYNTH,TEST,2,PAID,800,PLN
AIRALO,SYNTH,TEST,3,REVERSED,300,PLN
```

Submit a full history or append revisions to earlier imports. A payment or reversal received before the earlier approval stays in the ledger. The dashboard and CSV report the item under unresolvedItems and exclude it from financial totals until the missing approval arrives. Reimporting the same revision is idempotent. Inspect the normalized statement if this count remains positive. Preview includes previously saved events and does not commit them. Changing the CSV or mapping requires another preview. Filter the summary by partner or currency and export aggregate minor units only. PENDING and APPROVED set amounts. REJECTED closes a pending amount. PAID and REVERSED are positive deltas. A duplicate revision with different content invalidates the batch. The fixture yields 500 minor units net and 800 paid. Outstanding is −300. The preview groups by partner and currency and writes nothing. Import normalized events through `POST /api/v1/admin/reference/affiliate-revenue/import` with the same body. The summary is `GET /api/v1/admin/reference/affiliate-revenue`. The transaction uses a PostgreSQL advisory lock and rejects conflicting revisions. Approval revisions must precede payments and reversals in the statement chronology, regardless of file arrival order. Only opaque nonpersonal statement keys are permitted. There is no subID attribution or cohort denominator.

Spring Flyway installs `backend/src/main/resources/db/migration/V20270101__mobile_commissions_and_staging.sql` under the approved date exception. Keep out-of-order migrations enabled for later ticket-numbered versions. Run the normal backend deployment on staging first. Check flyway_schema_history for version 20270101 and success, then confirm the protected summary responds and a repeated import does not change totals. Roll back application code without dropping the ledger. Import and catalogue change audit entries in connect_audit_log contain action, outcome and request correlation only. They contain no CSV or statement identifiers.

The test suite migrates an isolated PostGIS database, validates a second migration run, races duplicate imports, reads committed balances from two independent JVMs and checks protected Spring endpoints separately. This does not restart the complete web application.

Only allow multiple purchases when the contract expressly permits them. Add the independently approved row digest to `TRIPVENTORY_MOBILE_REPEATABLE` as a comma-separated list. Approval remains mandatory. Each purchase is shown against its own stops. The comparison uses cached PLN reference rates retrieved in the last 12 h, with publication dates within four calendar days. Mixed currencies require a single publication date and complete quotes for eligible priced offers. Prices in the original currency remain visible. Missing or expired quotes leave parallel choices. No live FX lookup occurs here.

## Verification

```sh
./gradlew -Ptripventory.webOnly=true :shared:jvmTest --tests 'io.tripventory.shared.connect.*'
./gradlew -Ptripventory.webOnly=true :backend:test --tests 'io.tripventory.roaming.*'
./gradlew -Ptripventory.webOnly=true :composeApp:compileKotlinWasmJs
TRIPVENTORY_E2E_INCLUDE_TAGS=smoke bash scripts/run-web-e2e.sh --tests '*CountryProfileWebE2ETest.Saba requires*'
bash scripts/screenshots.sh --registry country-profile-mobile
```

For a missing plan the comparison can show an approved, single-territory destination link separately from the price total. Only one link per seller and territory appears, even on repeat visits. These links never fill a coverage gap, satisfy a hotspot requirement or trigger additional supplier requests. A Polish SIM in Poland shows domestic guidance on land and keeps the separate onboard warning.

For a single uncovered stop, two more approved offers in the same currency can be selected below the primary action. Switching offers does not call either partner. Only a signed-off, unchanged product can open after backend verification. A change to an indicative currency estimate alone does not invalidate the seller's original terms.

The shared route selector takes prevalidated plans and one data requirement per stop. Flight times use UTC seconds for package expiry, so a stay from 10:40 to 10:40 the following day fits a 24-hour plan. Local dates still determine inclusive allowance days. Actual times take precedence, followed by scheduled instants and local timestamps with their offset or zone.

Use the existing checklist for the first country where present. Flight and road details support an in-memory readiness flag. In Trip and data, mark each additional stop separately. Marking a stop leaves its dates intact and prevents purchasing data for that stop. Editing the requirement clears its flag. Shifting dates also clears dependent undated stops. These flags never imply a confirmed order and are not sent to sellers. Only first-use plans are admitted. The engine supports repeatable purchases when explicitly enabled. Published products default to one purchase. The country profile and planned flight details use available planned flight dates, an exact country name match and linked airports. A same-airport connection of six hours or less is skipped. This heuristic cannot resolve every transit override. The final stop defaults to three editable days. Manually appended undated stops are consecutive. Click Trip and data to edit dates, packages and demand offline. A change of airports in the same resolved country counts as a stay. The road trip detail page uses dated non-transit city stops with unambiguous directory matches, coalesces consecutive stays in one country and retains return visits. Past days are excluded at the UTC date boundary. Missing dates, ambiguous places or overlapping sequences disable the automatic proposal. GPS geometry is never used to infer a network or coverage. Recheck that expired prices disappear, expired coverage removes the plan and an island with no exact evidence remains a gap. The fixture for Uganda and Rwanda uses synthetic PLN prices. No customer prices are bundled.
