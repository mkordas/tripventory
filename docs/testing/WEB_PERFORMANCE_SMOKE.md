# Browser performance smoke

The Chromium job includes the `performance` tag alongside smoke tests, reusing the existing
local PostGIS backend and development Wasm build. Nightly Chromium also executes it; the
cross-browser functional matrix is unchanged. No new dependencies, services, or AI.

The three journeys report:
- Fresh browser context to Overview ready (actual semantic content and two animation frames),
  same-origin Wasm resource transfer bytes, and five repeated Flights/Overview navigations.
  Flights readiness is the visible search form plus two animation frames; the seeded lazy card
  is revealed and verified separately so list scrolling does not inflate the navigation sample.
- Real wheel zoom in/out on the world map, with a rendered screenshot change check.
- Real wheel scrolling on a deterministic 40-flight fixture, checking actual list movement.

Browser recording/tracing is disabled for these scenarios and normal animation preferences are
used; error diagnostics and final/failure screenshots remain. The timings are advisory. A
broken journey, missing marker, or invalid frame sample still fails the test. Frame gaps
come from requestAnimationFrame intervals during Playwright-driven input, not compositor
frame presentation or device FPS. The 25 ms threshold is a headless 60 Hz scheduling
proxy, not a 120 Hz device acceptance gate. Navigation timings include Playwright overhead;
cold means a new browser context, not a cold OS process. Transfer size can be zero if the
browser reports cached or unavailable timing. Forty seeded flights exercise scrolling,
not 10k-flight client scalability. These are not production bundle or mobile benchmarks.

Metrics appear in the Chromium job summary and TSV artifacts. To reproduce locally:
`TRIPVENTORY_E2E_BROWSER=chromium TRIPVENTORY_E2E_INCLUDE_TAGS=performance bash scripts/run-web-e2e.sh`.
Use the measurements to identify a trend before adding calibrated budgets or a paired
base/PR browser gate. Native jank, physical devices, larger fixtures, and production
distribution startup are separate follow-ups.
