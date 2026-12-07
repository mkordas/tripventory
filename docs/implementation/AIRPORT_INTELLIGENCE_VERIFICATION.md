# Airport profile slice verification

Implemented test coverage across the stack:

- **Domain / delay-index unit tests** (`AirportDelayIndexCalculatorTest`):
  - cancelled and explicitly delayed flights contribute to the disruption count;
  - delay percentage uses only flights with operational status or revised time;
  - schedule-only records do not produce a zero-delay index;
  - positive/negative time deltas and both ISO-`T` and space-separated vendor local timestamps are handled safely;
  - codeshare flights (`isCodeshare = true`) and duplicate operational movements are excluded from the delay index.
- **Weather service unit tests** (`AirportWeatherServiceTest`):
  - NOAA AviationWeather METAR and TAF payload parsing;
  - 300s negative caching for HTTP 204/empty responses and 30s backoff for transient failures;
  - null-ICAO airport handling without outbound HTTP calls.
- **AeroDataBox FIDS adapter tests** (`AeroDataBoxAirportFlightBoardProviderTest`):
  - `MockRestServiceServer` contract verification for `Both`-direction payloads and `IsCodeshared` mapping;
  - 45s in-memory board caching, error/empty handling, and disabled-by-default Spring bean wiring.
- **PostgreSQL/PostGIS & HTTP integration tests** (`AirportIntelligenceIntegrationTest`, `ProductionOidcSecurityIntegrationTest`):
  - Flyway migration `V20__airport_reference_enrichment.sql` and repeatable `OurAirportsImportService` re-import stability;
  - `/api/v1/airports` IATA-only flight search vs `/api/v1/airports/directory` & `/api/v1/airports/{identifier}`;
  - external link sanitization, offline weather handling, and production OIDC `401`/`200` enforcement.
- **Shared Ktor client & Web Wasm E2E tests** (`KtorAirportDirectoryApiTest`, `FlightsWebE2ETest` and siblings):
  - Ktor `MockEngine` contract tests and `Accept-Language` header propagation;
  - Playwright Web E2E directory search (`EPKK`) opening the canonical `KRK` airport profile.

Required CI remains the repository's full matrix: `verifyJvm`, Android build/instrumentation, iOS framework/XCUITest and Chromium/Firefox/WebKit E2E. The FIDS adapter is disabled by default (`tripventory.flight.aerodatabox.enabled=false`) and its live response coverage must be verified with a configured vendor key and licence before enabling in production.
