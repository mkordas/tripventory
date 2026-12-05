# Flight Distance Methodology, Timezone Policy & Lifecycle Eligibility

**Applies to:** `shared` (`FlightDistanceCalculator`, `FlightStatisticsAggregator`), `backend` (`FlightStatisticsService`, `GET /api/v1/flights/statistics`), and `composeApp` (`FlightStatisticsCard`).

## 1. Distance Calculation Method (`AIRPORT_GREAT_CIRCLE_HAVERSINE_ESTIMATE`)

Air-distance statistics in Tripventory are deterministic **airport-to-airport great-circle estimates** computed using the spherical Haversine formula with the IUGG mean Earth radius (`R = 6371.0088 km`):

$$
a = \sin^2\left(\frac{\Delta\phi}{2}\right) + \cos(\phi_1)\cos(\phi_2)\sin^2\left(\frac{\Delta\lambda}{2}\right), \qquad
d = 2 R \arcsin\left(\min\left(1, \sqrt{\max(0, a)}\right)\right)
$$

- **Never actual flown GPS/airway distance:** Real flights follow airways, SID/STAR procedures, wind-optimal tracks, and holding patterns. API payloads explicitly set `methodology.actualFlownGpsDistance = false`, and UI disclosures always label air distance as a great-circle airport-to-airport estimate.
- **No mixing with land distance:** Air-distance totals never include car, train, bus, ferry, cycling, walking, hiking, or GPS-recorded road-trip distances.
- **Numerical safety:** Haversine is antimeridian-safe (e.g., `SYD ↔ LAX`), antipodal-safe (clamped inner square root prevents `NaN`), and returns `0.0` for identical coordinates.
- **Unit:** Kilometres (`km`), formatted according to the active UI locale in the shared Compose UI.

## 2. Coordinate Provenance, Historical Airports & Missing Data

- **Canonical airport coordinates:** Coordinates (`latitude`, `longitude`) are joined from `airport_detail` via canonical `geo_entity_id` foreign keys (`origin_airport_id`, `destination_airport_id`, `actual_destination_airport_id`) rather than mutable IATA codes.
- **Historical & closed airports:** Because `flight_activity` references canonical `geo_entity_id`, historical or closed airports whose `current_iata_code` is `NULL` (or was reassigned to another airport) still resolve their canonical coordinates and remain accurately counted in lifetime air distance.
- **Validation:** Coordinates outside `[-90, 90] × [-180, 180]`, non-finite values (`NaN`, `Infinity`), or partial null pairs are treated as unavailable rather than throwing or silently substituting `0.0`.
- **Missing-data behavior (partial estimates):** When an eligible flight segment lacks valid coordinates for its origin or effective destination, the flight still increments its status count, increments `flownSegmentsMissingCoordinates` (or the corresponding planned/unconfirmed counter), and sets `partialFlownDistance = true`. UI surfaces display an explicit partial-estimate notice instead of implying complete distance coverage.

## 3. Lifecycle Eligibility Rules

Every flight segment (`activity_id`) is evaluated independently and counted at most once. Multi-leg itineraries are stored as separate flight segments and summed per leg without double-counting.

| `FlightStatus` | Eligibility Bucket | Included in `flownDistanceKm` & `completedFlightCount`? | Route Used for Distance Estimate |
| --- | --- | --- | --- |
| `COMPLETED` | `COUNTED_AS_FLOWN` | **Yes** | `origin -> scheduledDestination` |
| `DIVERTED` | `COUNTED_AS_FLOWN` | **Yes** (counted in `completedFlightCount` and `divertedFlightCount`) | `origin -> actualDestination` when actual destination coordinates are known. Scheduled route is preserved for audit; if actual destination coordinates are missing, distance is marked unavailable (`partialFlownDistance = true`) rather than silently substituting the unflown scheduled destination. |
| `PLANNED` | `PLANNED_NOT_FLOWN` | **No** (tracked separately in `plannedFlightCount` / `plannedDistanceKm`) | `origin -> scheduledDestination` |
| `UNCONFIRMED` | `UNCONFIRMED_REVIEW_REQUIRED` | **No** (tracked separately in `unconfirmedFlightCount` / `unconfirmedDistanceKm`; e.g., CSV imports awaiting user confirmation) | `origin -> scheduledDestination` |
| `CANCELLED` | `EXCLUDED_CANCELLED` | **No** (excluded from all distance totals; reported only in `cancelledFlightCount` for transparency) | None (`EXCLUDED_CANCELLED`) |

## 4. Calendar-Year & Account Timezone Policy

- **Separate periods:** Current calendar-year (`currentYear`) and lifetime (`allTime`) totals are always computed and returned separately.
- **Timezone resolution:** `GET /api/v1/flights/statistics` accepts an optional `timeZone` query parameter containing a valid IANA time zone identifier (e.g., `Europe/Warsaw`, `America/New_York`). When omitted, it defaults to `UTC`. Invalid IANA identifiers return `400 Bad Request` (`ProblemDetail`).
- **Reference year:** Optional `year` query parameter (`1900..2200`). When omitted, defaults to the current calendar year of the server clock evaluated in the requested IANA time zone.
- **Segment year attribution (`EFFECTIVE_DEPARTURE_IN_ACCOUNT_TIMEZONE`):** Each segment is attributed to the calendar year of its effective departure UTC instant (`actual_departure_at` when recorded, otherwise `scheduled_departure_at`), converted into the requested IANA time zone. For example, a flight departing at `2026-12-31T23:30:00Z` belongs to `2026` in `UTC` and `America/New_York`, and to `2027` in `Europe/Warsaw` (`2027-01-01T00:30:00+01:00`).

## 5. API Contract (`GET /api/v1/flights/statistics`)

- **Authentication:** User-scoped; anonymous requests fail closed with `401 Unauthorized` in non-local profiles.
- **Query parameters:**
  - `timeZone` (optional, IANA ID, default `UTC`)
  - `year` (optional, integer `1900..2200`, default current year in `timeZone`)
- **Monthly activity & yearly recap:** `monthlyActivity` always contains 12 entries (`month = 1..12`) for `referenceYear` attributed using the same IANA time zone policy (empty months are emitted with `0` counts and `0.0` km). `availableYears` lists distinct years present in the user's flight history plus `referenceYear` in descending order.
- **Failure semantics:** API failures never render as `0 km` in the shared UI; previously loaded statistics remain visible with a non-destructive refresh warning and retry action.
