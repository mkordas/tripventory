# Airport intelligence data sources

Last reviewed: 5 December 2026.

Tripventory uses separate providers for the airport catalogue, aviation weather and live flight information. They are intentionally not treated as interchangeable.

## Source matrix

| Product data | Preferred source | Cost / licence | Coverage and limitations |
|---|---|---|---|
| Airport identity, IATA/ICAO codes, coordinates, city, country, time zone and official links | [OurAirports data](https://ourairports.com/data/) | Public domain; free to download and reuse | Worldwide community dataset, updated nightly. It includes large hubs and small airfields. OurAirports disclaims accuracy and fitness guarantees. |
| Current observations and forecast | [NOAA Aviation Weather Center API](https://aviationweather.gov/data/api/) | Free; no API key | METAR and TAF products are documented as worldwide. An airport will only show a report when an appropriate reporting station exists and the station identifier resolves. This is not a consumer weather forecast for every airport. |
| Airport departures/arrivals (FIDS), operational status and revised times | [AeroDataBox](https://aerodatabox.com/pricing) | Optional paid API key, disabled by default | Static schedules cover more airports than live updates. Live operational updates are not available at every airport. FIDS responses are limited by plan and provider data coverage. |
| Map link | [OpenStreetMap](https://www.openstreetmap.org/) | Public map website | Opens the airport coordinates in the user's browser; Tripventory does not proxy map tiles. |

## OurAirports catalogue

The importer consumes the worldwide `airports.csv` dump. The source publishes the full dataset nightly and explicitly releases it to the public domain. The current import maps its `ident`, `home_link` and `wikipedia_link` fields into airport reference columns. The `ident` is retained so directory search and profile lookup can work even when no IATA code exists.

The airport catalogue import remains an administrator-operated reference-data import. Refreshing the source file and re-running the existing import is required to receive updated source records. The feature does not introduce an unattended daily downloader.

Source quality must be considered: OurAirports is community-maintained and its terms expressly provide no accuracy guarantee. Treat operational status, weather, terminals and gates as separate time-sensitive data.

## NOAA Aviation Weather

Tripventory requests METAR and TAF by the airport's ICAO code through the backend. The response retains the original METAR/TAF strings and extracts a small subset of fields when present (observation time, temperature, wind, visibility and flight category). A five-minute in-memory cache reduces repeated requests.

The service documentation lists METAR and TAF as worldwide products and asks clients to keep request scope and frequency limited. This does not mean every airport has its own reporting station or that a report is always available. An empty NOAA response is shown as weather unavailable, not as clear weather.

## AeroDataBox FIDS and delay index

The FIDS adapter is disabled by default. TV-720 must approve the commercial plan and the rights to display airport boards before activation. See the [AeroDataBox setup notes](../implementation/status/TV-719.md) for request budgets and credential configuration.

The adapter requests one 12-hour window in airport-local time, from two hours before to ten hours after the request. One request with `direction=Both` retrieves departures and arrivals. The adapter does not retain flight boards. Tripventory calculates the delay signal from that response without calling a separate statistics endpoint.

The optional delay index is a Tripventory-derived, short-window indicator, not AeroDataBox's separate airport delay statistics endpoint and not a historical airport KPI:

- denominator: only flights with an operational status or a revised/estimated time;
- disrupted: cancelled, explicitly delayed, or at least 15 minutes later than the scheduled local time;
- low: below 15% disrupted; moderate: 15–34%; high: 35% or more;
- average delay: mean of positive delay minutes available for the observed flights;
- when no operational signal exists, the delay index is unavailable. Scheduled-only records are not treated as on-time.

The vendor states that static schedules are available more broadly than live data, and that live updates currently cover only a subset of airports. Therefore the flight board is never promised for every airport in the directory. Even an enabled provider may return no live data for a small or unsupported airport.

### Current pricing guidance

There are two distinct ways to avoid a fixed monthly fee: the vendor offers a **free direct plan conditional on contributing ADS-B data**, which earns non-expiring API credits, and marketplace trials. The pricing page lists the contribution-based plan at 5,000 units and 1 request/second. This is not a no-strings free tier: it requires operating a data feed.

For a small integration trial, the API.Market Basic tier is a **7-day trial with 400 units**. The currently listed API.Market plans are **US$7.50/month** for Pro (5,000 API units) and **US$15/month** for Pro 2 (15,000 units). The direct Starter plan is listed at **US$19/month** with 40,000 units, although the pricing page labels direct subscriptions as coming soon, so verify availability before choosing that channel.

FIDS is Tier 2, or **2 API units per call** on the listed marketplace/direct tier table. Since Tripventory requests arrivals and departures together in one `direction=Both` call, these quotas correspond to theoretical ceilings of about 2,500 FIDS refreshes/month on Pro, 7,500 on Pro 2, and 20,000 on direct Starter, before any other API calls. Repeat visits and refreshes each use another request. API units are not the same as request count; endpoint tiers determine the charge.

The vendor separates ordinary commercial use from commercial B2B derived-work sublicensing. Displaying the resulting airport board to app users is distinct from reselling or sublicensing raw/derived feed data to another business. Confirm the plan's exact rights for Tripventory's intended distribution model.

Important licensing detail: the pricing page distinguishes ordinary commercial use from commercial derived-work sublicensing. Showing a finished flight board or computed delay indicator to end users is described by the vendor as ordinary end-user use; sublicensing data so another business can extract and build on it requires a plan with the relevant sublicensing rights. Confirm the current plan terms and coverage with AeroDataBox before launching a paid or B2B service. Prices and quotas can change.

### Other options considered

- [Aviationstack](https://aviationstack.com/) is a viable alternative for flight status/schedule integration, but its free tier is only 100 requests/month and its published Basic plan starts at US$49.99/month. It is not the first choice while AeroDataBox is already integrated in Tripventory.
- [OpenSky Network](https://opensky-network.org/) and [adsb.lol](https://adsb.lol/) expose aircraft surveillance/position data, not a complete airline FIDS with schedule, gate, terminal and authoritative cancellation data. They may later support a live aircraft map, but should not be used to fabricate airport departure boards or delay percentages.
- Official airport websites are the best source for curated terminal maps, contacts, lounges, security guidance and local tips. There is no dependable free global API for those fields. They should be added as verified per-airport content rather than scraped or guessed.

## Product boundaries

This slice provides a searchable global directory, identity and links, aviation weather when a station report exists, and an optional provider-backed flight board. It does not yet curate terminal maps, airport transfer instructions, lounges, shower/rest facilities, spotting areas, or traveller tips. Those fields require a separate sourced content layer and must not be inferred from airport coordinates alone.

## Annual airport passenger statistics: Eurostat

[Eurostat avia_paoa](https://ec.europa.eu/eurostat/databrowser/view/avia_paoa/default/table), accessed 15 December 2026, annual passengers carried (arrivals and departures, excluding direct transit). Selected and adapted by Tripventory; Eurostat is not responsible for this adaptation. The approved rows, exact reporting identifiers and source snapshot hashes are retained in `scripts/data/eurostat-airport-provenance.tsv`. Commercial reuse is limited to EU, EFTA and official candidate countries subject to [Eurostat's exceptions](https://ec.europa.eu/eurostat/help/copyright-notice). Other passenger figures retain their original sources and scope.
