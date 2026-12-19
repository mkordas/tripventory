# Production readiness

Status: proposed by the TV-1000 reset (2026-12-19). Merging the reset PR adopts these criteria as the
release definition; the owner can amend any line by a later docs PR.

A release is production-ready when every criterion R1–R12 is **PASS** on the exact release commit, or the owner
has accepted a written waiver. `PENDING` is not a pass. TV-1070 records the evidence.

## Release criteria

| ID | Area | Criterion (objective) | Tickets |
|---|---|---|---|
| R1 | Security and abuse | Durable per-user AI quota, global AI cap and per-IP limits on sign-in and public reads, all tested across restarts and concurrent requests. No runtime-classpath critical or high Dependabot alert without an owner-accepted reason. | TV-1006, TV-1005 |
| R2 | Privacy and legal | Owner-approved privacy policy and terms linked in the app and the store listings. Data-source register complete, with required attributions shown in About. UNESCO distribution decision recorded. | TV-1009, TV-1008, TV-1021 |
| R3 | Data correctness | `scripts/data-doctor.py` has 0 errors. `PASSENGER_LOW_OUTLIERS` is resolved, so no airport is Mythic or Legendary because of an unverified figure of 10 passengers or fewer. Other REVIEW findings are listed in the release notes as known limits. | TV-1011–TV-1014 |
| R4 | Operations | Infrastructure as code applied (TV-714). Monitoring, alerting, backups and a tested restore with stated RPO/RTO (TV-275). PII-free structured logs. Runbook updated. | TV-714, TV-275, TV-1007 |
| R5 | Core flows | On the release commit, web smoke and native CI are green for sign-in, add flight, CSV import with confirmation, first stamp, Explore browse and check-in, Wrapped share and account deletion. | TV-356, TV-357, TV-332, TV-370 |
| R6 | Premium design | Independent HIGH design verdicts for Settings, Explore root and mobile detail screens. Registered phone and wide captures for every root destination. 200 % text and reduced motion verified. | TV-1021, TV-1022, TV-894, TV-1023 |
| R7 | Honest numbers | No unknown value is rendered as zero. Partial values say so. Ratings come only from merged, calibrated data. | TV-1024, TV-377 |
| R8 | Performance | Existing query budgets and Explore budgets (TV-836) met on the release commit. | TV-836 |
| R9 | Mobile release | Signed Android and iOS builds install on real devices. Store forms are backed by evidence. Auto-visits are either field-qualified (TV-825) or shipped switched off. | TV-1010, TV-825 |
| R10 | Accessibility and locales | Seven-locale parity checks green. Screen-state coverage (empty, loading, error, offline) complete. | TV-377 |
| R11 | Explore release | Featured art edition gate (TV-817) and Explore qualification (TV-836) PASS. | TV-817, TV-836 |
| R12 | Sign-off | Independent release review (TV-1070) with no PENDING item, followed by owner sign-off. | TV-1070 |

### Not release blockers

These are optional for the first release:

- Live Moments (TV-1050–TV-1057). Target 1.1 unless the owner promotes it.
- Experience Intelligence (TV-1035–TV-1038).
- Airport Knowledge Engine, Airport Passport and Crown Jewels (TV-1040–TV-1044).
- Re-scoring and airport scores (TV-1030–TV-1033).
- Art shards beyond the featured edition.
- Motion and video.
- Every `DEFERRED` ticket.

None of these may weaken R1–R12 when they ship.

## Security and abuse

These findings come from code read on 2026-12-19:

- `TravelTextParsingService` limits AI parsing to `MAX_CALLS_PER_HOUR = 20`, held in memory per instance. The limit resets on restart and multiplies with instances, and there is no global daily cap. Gemini is off by default, which is the safe default.
- `AuthSessionController` and `PublicSnapshotController` have no request limits.
- Share links already do the right things:
  - hashed tokens with a prefix
  - revocable, with optional expiry of 1–365 days
  - `Cache-Control: no-store` and `X-Robots-Tag: noindex`
  - the web route keeps the token in the URL fragment

  Live links reuse this design (see [Live moments](../architecture/LIVE_MOMENTS.md)).
- There are 13 open Dependabot alerts.
  - Critical: freemarker and bcprov.
  - High: guava, bcprov, jose4j, jdom2, and `ws` twice in `kotlin-js-store`.

  The Maven alerts are attributed to `settings.gradle.kts`, which suggests build or plugin classpath rather than runtime. TV-1005 must confirm that.

## Honest statistics

These are product rules for every personal number:

1. **Unknown is not zero.** A missing input produces "Unknown", never 0. An empty account is the only place where 0 is true.
2. **Partial says partial.** If some inputs are missing, show the value as a lower bound ("at least 12,400 km") and name the gap ("3 flights without times").
3. **Precision follows evidence.** Do not show a decimal that the data cannot support. "0.0 %" becomes "0 %" or "<1 %".
4. **Ordinals need complete history.** "Your 12th airport" appears only if every earlier flight is dated.
5. **Records never guess.** This is already true: records without data are left out.

## CI and screenshot economics

Measured on 2026-12-19 from recent GitHub Actions runs on `main` and pull requests:

| Item | Measurement |
|---|---|
| PR CI wall time | Median 13 min, max 19 min |
| Critical path | "JVM, shared and backend" job: median 10.0 min, max 17.4 min. Its single `verifyJvm` step took 720 s. |
| JVM tests | 367 suites, 606 s in total. Backend is 566 s, run serially (`junit.jupiter.execution.parallel.enabled=false`). |
| Slowest suites | `CommitCaptureQueryBudgetPerformanceTest` 85 s, `JdbcFlightAchievementFactsIntegrationTest` 40 s, `QueryBudgetPerformanceTest` 32 s, `UnescoCatalogImporterIntegrationTest` 24 s, `CsvSourceFormatsIntegrationTest` 21 s |
| Web E2E | Bundle 6.4 min, then shards: catalogue 6.6, explore 5.2, flights 4.7, wrapped 3.7 min |
| Native | Android 4.8 min. iOS 28 min, which already runs only when a PR is marked Ready. |
| Perf comparison | Median 8 min |
| PR screenshots | Median about 9 min per render. This reset's 12-view request took about 10 min end to end. |

Decisions:

- The single biggest saving is parallel backend test forks (TV-1004), which target a JVM job of 6.5 min or less. Perf-tagged suites stay serial and separate.
- Micro CI-performance PRs have a measurement bar. Merge one only with a median saving of at least 30 s, or at least 5 % of the affected job, over three runs. Batch small changes. At the time of the audit, nine perf PRs were open and five edited the same `ci.yml`, so every merge invalidated the others.
- Screenshots stay selective by manifest paths. Request a view only when a ticket changes it or a review needs it. A docs-only PR requests none, unless an audit needs current-main evidence, as this one did.

## Static data

Static data was audited in 57+ passes before this reset; do not repeat that work. Open REVIEW findings come from `scripts/data-doctor.py --json`, and the reset turned them into batched tickets:

| Finding | Ticket(s) |
|---|---|
| 239 low-passenger outliers | TV-1011–TV-1014, by IATA letter |
| 445 city identities | TV-1015–TV-1017 |
| 301 unverified coordinates | TV-1018–TV-1020 |
| UNESCO licence | TV-1008, owner decision |

Stale passenger years (2,506 rows) and rows without a direct source (2,613) are known limits, not release blockers: rarity bands tolerate year drift, and the figures carry their year. They are documented in the release notes.
