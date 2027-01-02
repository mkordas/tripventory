# Tripventory Public Web Release & Rollback Runbook

## 1. Feature Flags (Per Route Family)

Configure via environment variables without rebuilding:

| Variable | Default | Effect |
|---|---|---|
| `TRIPVENTORY_PUBLIC_WEB_ENABLED` | `true` | Master toggle |
| `TRIPVENTORY_PUBLIC_WEB_BASE_URL` | `https://tripventory.app` | Canonical origin (never reflects `Host`) |
| `TRIPVENTORY_PUBLIC_WEB_INDEXABLE` | `false` | Must remain `false` on preview/staging. Set `true` only on verified production |
| `TRIPVENTORY_PUBLIC_WEB_LEGAL_CONTACTS_VERIFIED` | `false` | Enable after reviewing the PL/EN text and confirming inbound delivery to privacy@tripventory.app and contact@tripventory.app |
| `TRIPVENTORY_PUBLIC_WEB_INDEXNOW_ENABLED` | `false` | Keep `false` until host verification and owner approval |
| `TRIPVENTORY_PW_FLAG_HOME` | `true` | Include `/` and `/pl/` in publication snapshot |
| `TRIPVENTORY_PW_FLAG_GEO` | `true` | Include `/explore`, `/places`, `/countries`, `/continents` |
| `TRIPVENTORY_PW_FLAG_COLLECTIONS` | `true` | Include `/collections`, `/achievements` |
| `TRIPVENTORY_PW_FLAG_AVIATION` | `true` | Include `/airports`, `/airlines`, `/aircraft` |
| `TRIPVENTORY_PW_FLAG_TOOLS` | `true` | Include `/visited-countries`, `/fingerprint`, `/compare`, tools |
| `TRIPVENTORY_PW_FLAG_PRODUCT` | `true` | Include `/features`, `/methodology`, `/about`, `/help`, `/download`, `/changelog` |
| `TRIPVENTORY_FOUNDER_ENABLED` | `true` | Founder pages, place notes and Studio. Nothing shows until one account is bound and a text is published, see [the owner guide](../operations/FOUNDER_STUDIO_PL.md) |
| `TRIPVENTORY_PW_FLAG_SHARES` | `true` | Share wrapper pages (always `noindex, no-store, no-referrer`) |

## 2. Pre-Launch Verification Commands

```bash
# Static policy, Kotlin-only check, and public web test suite
./gradlew :backend:test --tests "io.tripventory.publicweb.*" verifyKotlinOnly verifyStaticDataPolicy

# Smoke checks against a running deployment
curl -sSI https://tripventory.app/ | grep -iE "HTTP/|cache-control|x-robots-tag|x-content-type-options"
curl -sS  https://tripventory.app/robots.txt
curl -sS  https://tripventory.app/sitemap.xml | head -n 40
curl -sSI https://tripventory.app/s/TEST_SYNTH_TOKEN | grep -iE "HTTP/|cache-control|x-robots-tag|referrer-policy"
curl -sSI https://tripventory.app/country-counter | grep -iE "HTTP/|location:"
```

Expected:
- `/` → `200`, meaningful HTML, `<link rel="canonical">`, reciprocal `hreflang`.
- `/country-counter` → `301 Location: /visited-countries`.
- `/s/TEST_SYNTH_TOKEN` → `404`, `Cache-Control: private, no-store`, `X-Robots-Tag: noindex, nofollow`, `Referrer-Policy: no-referrer`.
- `/places?page=1` → `301 Location: /places`; `/places?page=999` → `404`.
- `/robots.txt` on non-prod → `Disallow: /`; on prod (`indexable=true`) → `Allow: /` + `Sitemap: https://tripventory.app/sitemap.xml`.

Check both hosts when they share an image. Nginx serves a disallow-all robots.txt and adds a noindex header on noncanonical hosts. Only tripventory.app passes through the backend robots policy. Check the actual Host reaching Nginx before submitting the sitemap. The application shell at /app/ always sends noindex.

## 3. Rollback Procedure

1. **Disable indexing immediately** without downtime: set `TRIPVENTORY_PUBLIC_WEB_INDEXABLE=false`.
2. **Disable a single route family** from sitemaps: set its `TRIPVENTORY_PW_FLAG_<FAMILY>=false`.
3. **Full entrypoint rollback:** revert `deploy/test/nginx.conf` routing so `location /` falls back to `/index.html` (authenticated Wasm shell), leaving `/api/**` unaffected.
4. **Database impact:** Public comparison invitations use migrations V1244 and V1244_1. Rolling back routing does not roll back these migrations. Preserve invitation and revocation records.

## 4. Post-Launch Operations (7 / 28 / 90 Days)

Requires authorised owner access to Google Search Console and Bing Webmaster Tools (do not submit from CI or previews):
1. Submit `https://tripventory.app/sitemap.xml` once `indexable=true` is live and verified.
2. Inspect representative URLs across `/`, `/pl/`, `/visited-countries`, `/countries/italy`, `/places/*`, `/airports/*`, `/collections/*`.
3. Confirm chosen vs. declared canonical match.
4. At **Day 7**: check 5xx rate, robots blocks, unexpected `noindex` leaks, sitemap non-200s.
5. At **Day 28**: review coverage exclusions, high-impression low-CTR snippets, competing intents, Web Vitals p75.
6. At **Day 90**: review organic activation by landing family/locale/device class and retire underperforming experiments.
