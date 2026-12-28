# Airport directory and intelligence API

All endpoints are under `/api/v1/airports` and follow the existing authenticated API security policy.

## Search the global directory

`GET /api/v1/airports/directory?query={query}&limit=15`

Searches the OurAirports-backed reference catalogue by name, city, IATA, ICAO or OurAirports identifier. The query must be non-blank and the result limit is 1–100. Unlike flight autocomplete, this directory includes airports and airfields without an IATA code.

Example:

```http
GET /api/v1/airports/directory?query=Krakow
Accept-Language: pl
```

## Load an airport profile

`GET /api/v1/airports/{identifier}`

The identifier can be a current IATA code, ICAO code or OurAirports identifier, for example `KRK`, `EPKK` or `PL-0001`. The response contains:

- airport identity, codes, linked city/country, coordinates, lifecycle, time zone and source links;
- an OpenStreetMap link when coordinates are available;
- NOAA METAR/TAF when an ICAO observation station report is available;
- `flightBoardAvailable`, indicating whether a configured provider can serve the selected active airport. The profile does not request the paid flight board.

The weather field is nullable; the old `flightBoard` field remains nullable for compatibility. Missing provider configuration or station reports are not converted into fake empty/zero results.

`GET /api/v1/airports/{identifier}/board?airportId={canonical-uuid}` is an explicit, read-only drawer request. The identifier must resolve to the exact active airport UUID; the server does not call AeroDataBox on a mismatched or unavailable reference. A successful response contains departures, arrivals and the current-board delay index; `204` means unavailable, distinct from a genuinely empty board. The endpoint sends `Cache-Control: no-store`. Search, airport profiles and Connect profile reads do not request the board.

## Existing flight autocomplete

`GET /api/v1/airports?query={query}&limit=12` remains unchanged for flight entry and continues to return only airports with a current IATA code. The directory endpoint is deliberately separate so that IATA-less aerodromes do not break flight creation.

## Collector facets (`TV-220`, no API change yet)

`airport_detail` now stores nullable Collector inputs: `scheduled_service`, `elevation_meters`, `shortest_commercial_runway_meters` (longest open runway), `unusual_surface_code`, `within_150km_major_hub`, `special_approach_code`, `vaulted_historic_tier`/`vaulted_source`. They are not exposed on any DTO until AirportRarity v2 and the TVAP3 snapshot (`TV-221`). `NULL` means unknown.

## Board flight details

`GET /api/v1/airports/board/radar?origin=KRK&destination=FRA&number=LO9001&departure=2026-12-22T10%3A00%3A00Z`

Use the origin and destination IATA codes in flight order for both tabs. Send the normalized flight number and the board row’s optional `scheduledDepartureUtc`, including for arrivals. The server determines the local date at the origin and uses the existing AeroDataBox quota and unique leg matching rules. No saved flight or passenger record is created.

The response can contain airport coordinates alone. Missing or out-of-window departure times, an unavailable provider or an ambiguous match leave `refreshedAt` unset. A matched response can include revised local times, gates, status, aircraft registration, diversion and telemetry. A position requires valid coordinates and a measurement timestamp (`observedAt`). The client distinguishes measurements older than five minutes from live positions. Opening a radar or deliberately refreshing it is a single explicit request. Returning to the foreground or reconnecting does not repeat it. Automatic refresh sends `automatic=true` only from a foreground follow view and the backend refuses provider lookup unless the provider setting still permits it. Journey-only preview configurations never register either board provider. A diverted flight without a verified actual airport does not draw the scheduled destination as its actual route. The endpoint sends `Cache-Control: no-store`.
