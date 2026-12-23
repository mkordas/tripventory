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
Opening a completed journey never initiates a historical lookup with Flightradar24 or AeroDataBox.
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

## Flightradar24

Enable TRIPVENTORY_FR24_ENABLED and inject TRIPVENTORY_FR24_TOKEN from the backend
secret store only after confirming application display rights. This selects history
instead of the live provider. No paid calls occur on opening a flight.
The default TRIPVENTORY_FR24_ARCHIVE_ATTEMPTS_PER_DAY is 10 globally per rolling
24 hours with a 15 minute cooldown per leg. Zero blocks new requests.
The summary lookup is capped at ten rows. Only an unambiguous landed flight with
matching number, airports and times triggers a track lookup.

The default response lasts only for the open view, with no durable observations.
Only enable TRIPVENTORY_FR24_PERMANENT_ARCHIVE_CONFIRMED with separate written
rights to indefinite storage and offline distribution. Explorer alone is insufficient.
See https://fr24api.flightradar24.com/docs and the subscription terms before rollout.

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

Run the journey service, Flightradar24 provider, WindowDiscovery, FlightJourneyEngine and
FlightJourneyState tests. The PostGIS integration test checks ownership, a 901-point
record, simulated long retention and cascade deletion. Verify the archive refusal in the
synthetic browser fixture. On hardware prepare a flight, restart offline, deny location,
restore a fresh location near a window and check left/right changes and GPS signal loss.
