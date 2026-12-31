# Tripventory Public Web, Organic Discovery & Activation Architecture

**Base commit audited:** `5e8e9ff` (`docs(backlog): restore native CARTO acceptance to the queue (#1240)`)  
**Target origin:** `https://tripventory.app` (configurable via `tripventory.public-web.base-url`; never reflects `Host`).

## 1. Architecture Decision

Tripventory implements its public, organic-discovery, and anonymous-activation surface as a **server-rendered Kotlin/Spring HTML layer** inside `:backend` (`io.tripventory.publicweb.*`) paired with minimal vanilla progressive-enhancement CSS/JS (`backend/src/main/resources/static/public-assets/`).

### Alternatives considered
1. **Extend Compose Wasm SPA with prerendering:** Rejected — Wasm/Skiko requires WebGL2, large initial payload, and client-side hash fragments (`/#/...`), failing JS-off crawlers and WebGL-disabled browsers.
2. **Separate Node/Next.js frontend service:** Rejected — violates `AGENTS.md` (`verifyKotlinOnly` forbids TS/TSX/JS product stacks), duplicates domain calculators/catalogues, and adds a second runtime.
3. **Server-rendered Kotlin/Spring + progressive enhancement (chosen):** Single language/toolchain, direct reuse of canonical catalogues and `FlightDistanceCalculator`, instant semantic HTML on first HTTP byte, zero WebGL/Wasm requirement for public pages, safe `/app/` isolation for the authenticated Compose Wasm client.

## 2. Canonical Reuse Matrix

| Capability | Existing canonical source | Public web consumer |
|---|---|---|
| 270 territory polygons | `composeApp/.../files/map/world_territories.bin` (`TVM2`) | Generated `backend/src/main/resources/public-web/world-map-paths.json` (122.7 KB, Robinson projection) |
| Countries, definitions & metrics | `iso-territories.json`, `country-classifications.properties`, `continents-m49.json`, `country-population.properties`, `tourist-arrivals.properties`, `travel-safety.properties`, `territory-sovereigns.properties`, `microstates.json`, `territories-i18n/{en,pl}.properties` | `PublicCatalogueFacade` (`UN_193`, `UN_195`, `ISO_249`, `EXPANDED_270` — zero hardcoded 195) |
| Places & editorial scores | `sets/*.tsv`, `standalone-sights.tsv`, `approved-sight-score-seeds.tsv`, `sets-i18n/{en,pl}.properties`, `standalone-sights-i18n/{en,pl}.properties` | `PublicCatalogueFacade` + `PublicGeoController` |
| Collections | `sets/manifest.json`, `sets/unesco-sites.tsv`, `sets/world-capitals.tsv`, `sets/top-cities.tsv` | `PublicCatalogueFacade` + `PublicGeoController` |
| Aviation | `approved-airport-score-seeds.tsv`, `airport-knowledge/*.tsv`, `airlines.tsv`, `aircraft-types.tsv` | `PublicCatalogueFacade` + `PublicAviationController` |
| Great-circle distance | `shared/.../FlightDistanceCalculator.greatCircleKm` | `PublicCatalogueFacade`, `PublicHomeController`, `PublicWebApiController` |
| Achievements | `achievements.json`, `achievements-i18n/{en,pl}.properties` | `PublicCatalogueFacade` + `PublicToolsController` |
| UTF-8 properties | `shared/.../Utf8Properties.parseStrict` | `PublicWebI18n`, `PublicCatalogueFacade` |

## 3. Route Registry & Internationalization

The machine-readable registry lives at `backend/src/main/resources/public-web/route-registry.json`.
- English served at `/` and Polish at `/pl/`.
- Reciprocal `hreflang` (`en`, `pl`, `x-default`) emitted only when both locales pass `PublicationValidator`.
- Permanent `301` aliases: `/country-counter` → `/visited-countries`, `/travel-map` → `/visited-countries`, `/pl/mapa-krajow` → `/pl/visited-countries`, `/airports/map` → `/airports`.
- Authenticated Compose Wasm app mounted at `/app/` (legacy `#/s/{token}` redirects early on the client to `/s/{token}` without placing tokens in query strings).

## 4. Privacy, Caching & Security Separation

- `tripventory.public-web.indexable` defaults to `false`: non-production emits `X-Robots-Tag: noindex, nofollow` and `Disallow: /` in `/robots.txt`.
- `/s/**`, `/trips/**`, `/u/**` return generic unavailable responses with `Cache-Control: private, no-store`, `X-Robots-Tag: noindex, nofollow`, `Referrer-Policy: no-referrer`, and the generic `brand-fallback.png` OG preview.
- Any request carrying `Authorization` or session cookies receives `Cache-Control: private, no-store` via `PublicWebHeadersFilter`.
- `/api/v1/public/web/**` uses an isolated rate-limit scope (`AbuseLimitScope.PUBLIC_WEB_API`, advisory lock ID `7`).
- Guest selections stay strictly in device `localStorage` (`tripventory.guest.v1`) with in-memory fallback when storage is unavailable.

## 5. Pending External / Owner Dependencies

- **TV-1009 Legal approval:** `/privacy` and `/terms` serve draft notices with `noindex, nofollow` until owner and legal entity review are completed.
- **UNESCO CC BY-SA 4.0 clearance:** Referenced in `docs/legal/DATA_SOURCES.md`; collection summary cites pending redistribution review without bulk-republishing restricted text.
- **TV-275 Production cutover:** Cloud Run custom domain, CDN, and HTTPS load balancer remain owner-controlled deployment work.
- **IndexNow:** Disabled by default (`tripventory.public-web.index-now-enabled=false`).

## 6. Performance Budgets & Hypotheses

Target real-user p75 (unmeasured until production launch): LCP ≤ 2.5 s, INP ≤ 200 ms, CLS ≤ 0.1.
Initial public HTML carries zero Wasm/WebGL/third-party tags.
Static asset sizes: `world-map-paths.json` 122.7 KB, `public-web.css` ~11 KB, `public-core.js` ~4 KB, `public-map.js` ~9 KB, `public-tools.js` ~5 KB.
Planning hypotheses (unvalidated until baseline telemetry exists): 45% homepage interaction, 65% interaction-to-result, 30% result-to-signup, 25% result-to-export, 75% signup-to-activation.
