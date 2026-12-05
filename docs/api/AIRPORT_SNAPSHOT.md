# Airport snapshot API (`GET /api/v1/airports/snapshot`)

## Purpose

A complete, offline-usable copy of every airport that has a current IATA code, i.e. every airport that can be a flight endpoint. Clients download it once while online and refresh it only when the version changes. It is generated from the canonical PostGIS catalogue, so `geoEntityId` values are the canonical airport identities; it is never committed to git.

## Response

`200 OK` with `ETag: "<version>"` and `Cache-Control: no-cache`:

| Field | Meaning |
| --- | --- |
| `version` | First 16 hex characters of SHA-256 over every listed field of every airport. Any change to a listed airport, or an added/removed airport, changes it. Independent of row order. |
| `airports[].geoEntityId` | Canonical airport identity (UUID). Use it, never the IATA code, as the key. |
| `airports[].iataCode` / `icaoCode` | Current IATA code (always present) and ICAO code when known. |
| `airports[].name`, `cityName`, `countryName` | Language-neutral canonical names (not localized; localized names are out of scope for this stage). |
| `airports[].latitude`, `longitude`, `timeZoneId` | Coordinates and IANA zone; each may be `null` when the catalogue has no value. |
| `airports[].lifecycleStatus` | Catalogue lifecycle status; clients decide how to present non-active airports. |

Airports are ordered by IATA code, then by `geoEntityId`.

## Conditional requests

Send `If-None-Match: "<version>"` (weak `W/` form and `*` are accepted). If the version is unchanged the server answers `304 Not Modified` with no body and the client keeps its local copy. The snapshot is built on each request, so the check costs one catalogue read; there is no delta format yet, a changed version means downloading the full list again.

## Limits and notes

- Only airports with a current IATA code are included. Historical airports without one stay in the catalogue but are not part of the offline set.
- The payload is a few hundred KB compressed for ~9k airports; enable HTTP compression at the edge (CDN/proxy) for mobile networks.
- Browser calls use the existing `/api/**` CORS rules; `If-None-Match` is an allowed request header and a preflight test covers it.
