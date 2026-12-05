# Airport profile slice verification

Backend unit coverage includes the delay-index calculation:

- cancelled and explicitly delayed flights contribute to the disruption count;
- delay percentage uses only flights with operational status or revised time;
- schedule-only records do not produce a zero-delay index;
- positive and negative time deltas are handled safely.

Required CI remains the repository's full matrix: `verifyJvm`, Android build/instrumentation, iOS framework/XCUITest and Chromium/Firefox/WebKit E2E.

The feature uses the existing PostGIS airport catalogue. A database-backed CI run is required to verify the Flyway migration and endpoint SQL against PostgreSQL/PostGIS. The FIDS adapter is optional and its live response shape/coverage must be verified with a configured vendor key before enabling it in production.
