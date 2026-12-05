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
- optional AeroDataBox FIDS departures, arrivals and a Tripventory-computed current-board delay index.

The weather and board fields are nullable. Missing provider configuration, station reports or provider coverage are not converted into fake empty/zero results.

## Existing flight autocomplete

`GET /api/v1/airports?query={query}&limit=12` remains unchanged for flight entry and continues to return only airports with a current IATA code. The directory endpoint is deliberately separate so that IATA-less aerodromes do not break flight creation.
