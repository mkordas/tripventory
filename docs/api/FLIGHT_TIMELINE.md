# Flight History Timeline API (`GET /api/v1/flights/timeline`)

## Purpose

Returns a user-scoped, chronologically ordered, paginated list of independent flight segments without inventing parent `Trip` containers. Each item preserves scheduled and actual local times, IANA time zones, UTC offsets, UTC instants, lifecycle status, and field-level provenance.

## Request

`GET /api/v1/flights/timeline`

### Query parameters

| Parameter | Type | Default | Description |
| --- | --- | --- | --- |
| `page` | `Int` | `0` | Zero-based page index (`>= 0`). |
| `size` | `Int` | `20` | Page size (`1..100`). |
| `year` | `Int` | `null` | Optional calendar year (`1900..2200`) evaluated against effective departure instant in `timeZone`. |
| `timeZone` | `String` | `UTC` | IANA time zone ID used for `year` boundary attribution and facet `availableYears`. |
| `airline` | `String` | `null` | Case-insensitive carrier code matching `marketingCarrierCode` or `operatingCarrierCode`. |
| `airport` | `String` | `null` | Case-insensitive 3-character IATA code matching `originIata`, `destinationIata`, or `actualDestinationIata`. |
| `status` | `String` | `null` | Lifecycle status (`PLANNED`, `COMPLETED`, `DIVERTED`, `CANCELLED`, `UNCONFIRMED`). |

## Ordering & Pagination Semantics

- Ordering is deterministic: `COALESCE(actual_departure_at, scheduled_departure_at) DESC, created_at DESC, id DESC`.
- `effectiveDepartureDateLocal` is derived from `(actualDeparture ?: scheduledDeparture).localDateTime` (`YYYY-MM-DD`) so UI clients can group segments by local departure date.
- `hasNext` is `true` when `(page + 1) * size < totalCount`.
- `availableYears`, `availableAirlines`, and `availableAirports` are scoped to the authenticated user's non-deleted flights.

## Provenance

Each `provenance` object includes:
- `scheduleSource`: provider or import source (`providerCode`).
- `dataQualityLabel`: schedule candidate quality label.
- `actualDepartureSource`, `actualArrivalSource`, `aircraftSource`, `actualDestinationSource`: field-level provenance (`PROVIDER`, `CSV_IMPORT`, `MANUAL_USER`) when recorded.
- `manualCorrectionAt`: UTC timestamp of the last manual user correction, if any.
