# Personal flight records and Explore flight mode

## Traveller workflow

Before departure open a timed flight, then Flight journey → Download for flight.
The pack uses the account's chunked offline store, the bundled atlas and the existing
Explore snapshot. The route can be ready even if the places download fails. The
confirmation distinguishes those cases. The map is a world overview. No raster
tiles are bulk downloaded.

Choose Explore → Map → Flight mode to request foreground fixes. The session
uses the current and previous sample in memory to infer a course when the device
does not supply one. It does not record a GPS trail or award visits. A missing fix
can use exactly one prepared itinerary in its scheduled window. Its estimated
course and position do not confirm takeoff or landing. Select Retry for a new fix.
Solar times refer to the current coordinate and height held fixed, in UTC.
Window suggestions express possibilities under unknown visibility and weather.

After landing, confirm completion in the logbook and use Flight journey →
Download flight track while online. The server verifies ownership and flight identity.
Opening a completed journey never initiates a historical lookup with Wingbits or AeroDataBox.
No scheduler scans the user's history. An empty result requires a later manual action.
A downloaded record can have incomplete coverage. Gaps over ten minutes break
the displayed path and are excluded from measured distance. Removing the offline
copy keeps the account record. Physical deletion of the flight cascades to its record.

## Operations

Start with synthetic demo data and no vendor credentials. Use the existing
local demo script for simulated flights. Never add keys to screenshots or CI.

The bundled world atlas works on first launch. Explore refreshes its catalogue in
the background after sign-in. Download for flight also verifies persistence before
travel. A catalogue refresh cannot prepare an individual itinerary.

## Wingbits

Set TRIPVENTORY_WINGBITS_ENABLED=true and inject TRIPVENTORY_WINGBITS_TOKEN
as a server secret only after verifying product display rights and the contract
checks below. This selects Wingbits instead of the live tracking provider.
TRIPVENTORY_WINGBITS_ARCHIVE_ATTEMPTS_PER_DAY defaults to 10 attempts per
rolling 24 hours across all users. Zero prevents vendor calls. Each phase has
its own 15-minute leg cooldown. A lookup and its later download count separately.

The public [Customer API](https://customer-api.wingbits.com/openapi.json) searches
visible flights only. Prepare the itinerary, then explicitly request a Wingbits
lookup from the confirmation or downloaded flight controls. The backend makes
one attempt at scheduled midpoint, even when the phone is offline. The request
is consumed before dispatch and revalidated against the owner, current leg,
status and time. A missed attempt can be retried manually during the flight.
Only the flight number is sent to search. The binding is private and deleted
with the flight. No background track downloads or GPS recordings.

After landing, confirm completion and download promptly. Without a binding the
server tries live search once. The recent path may have expired or be incomplete.
A track must match the bound aircraft, flight interval and both airport areas.
Before rollout test with an authorized known flight that the search h field is
accepted as the path ID and echoed by flight.id. The schema does not explicitly
guarantee that mapping or the retention period. Check epoch units. Altitude is
omitted because the path schema does not specify its unit.

By default playback is session-only. Enable TRIPVENTORY_WINGBITS_PERMANENT_ARCHIVE_CONFIRMED
only when the customer order covers archiving, display and offline delivery in
Tripventory. See [B2B terms](https://wingbits.com/terms-and-conditions/b2b).
Validate with an authorized flight on staging, then reopen offline and delete
the flight to check cascade cleanup. Never use live credentials in CI.

## Capacity planning

For an illustrative two flights per active user per month, half requesting an archive,
one admitted attempt each and no retries, 100 / 1,000 / 10,000 / 100,000 active users
generate 100 / 1,000 / 10,000 / 100,000 attempts. At most twice as many flight-data
requests occur in the two-stage lookup for those attempts. Add any retries and authentication
traffic separately. Forecast spend using the contracted per-endpoint rates or credit weights,
plus the base subscription. Live cost depends on distinct active legs, observation duration,
poll cadence and cache hits. Storage is the sum of retained observation payloads, database
overhead and backups. No per-user charge is implemented.

## Verification

Run the journey service, Wingbits provider, WindowDiscovery, FlightJourneyEngine and
FlightJourneyState tests. The PostGIS integration test checks ownership, a 901-point
record, simulated long retention and cascade deletion. Verify the archive refusal in the
synthetic browser fixture. On hardware prepare a flight, restart offline, deny location,
restore a fresh location near a window and check left/right changes and GPS signal loss.
