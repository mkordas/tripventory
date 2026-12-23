# Personal flight records and Explore flight mode

## Traveller workflow

Before departure open a timed flight, then Flight journey → ⋮ → Download for flight.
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

After landing, confirm completion in the logbook and use Flight journey → ⋮ →
Download flight track while online. The server verifies ownership and flight identity.
Opening a completed journey never initiates a historical lookup with OpenSky or AeroDataBox.
No scheduler scans the user's history. An empty result requires a later manual action.
A downloaded record can have incomplete coverage. Gaps over ten minutes break
the displayed path and are excluded from measured distance. Removing the offline
copy keeps the account record. Physical deletion of the flight cascades to its record.

## Operations

Start with synthetic demo data and no vendor credentials. Use the existing
local demo script for simulated flights. Never add keys to screenshots or CI.

Historical downloads require all of the following on a trusted backend.

- Enable the existing OpenSky provider and its operational agreement flag. Configure its existing credentials.
- Set `TRIPVENTORY_OPENSKY_PERMANENT_ARCHIVE_CONFIRMED=true` only with written permission
  covering permanent account storage and a private offline copy on the user's device.
- Set `TRIPVENTORY_OPENSKY_ARCHIVE_ATTEMPTS_PER_DAY` to an approved positive number.
  Its default is zero. This cap counts admitted acquisition attempts across the database over
  24 hours. An attempt can require a departure lookup and a track lookup, plus authentication.
  This is separate from live polling, OAuth requests and provider credit limits.
- A 15 minute cooldown per leg also applies after failure. The 24-hour attempt ledger records only a hashed leg key, not the user or flight row, so deleting a flight does not refund an attempt. The archive is private to each owner.
  Another account cannot access a previous owner's saved track.
- Recheck agreement and source availability before deployment. No pricing, redistribution,
  export or permanent archival rights are implied by an API key.

| Source | Historical action | Storage |
| --- | --- | --- |
| OpenSky | Match the airport pair, operating callsign and times, then fetch the aircraft track | Explicit agreement gate, user and leg scoped |
| AeroDataBox | Current flight observations only in this integration | Existing 167 hour purge remains in force |
| Phone location | Foreground Explore display | No trajectory recording |
| Schedule | Local estimate | Downloaded itinerary only |
| Synthetic demo | Preview only | No provider archive |

The [OpenSky REST documentation](https://openskynetwork.github.io/opensky-api/rest.html)
describes an experimental endpoint and a 30-day history limit. Results can arrive after
batch processing. A missing record is not proof that the flight did not operate.
Review the [OpenSky terms](https://opensky-network.org/about/terms-of-use) and the
specific written licence before enabling the integration.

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

Run the journey service, OpenSky provider, WindowDiscovery, FlightJourneyEngine and
FlightJourneyState tests. The PostGIS integration test checks ownership, a 901-point
record, simulated long retention and cascade deletion. Verify the archive refusal in the
synthetic browser fixture. On hardware prepare a flight, restart offline, deny location,
restore a fresh location near a window and check left/right changes and GPS signal loss.
