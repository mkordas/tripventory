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
| R4 | Operations | Infrastructure as code applied (TV-714, TV-275). Alert rules as code, a runbook and a tested restore drill with an RPO and RTO the owner accepted (TV-1071). PII-free structured logs (TV-1007). | TV-714, TV-275, TV-1007, TV-1071 |
| R5 | Core flows | On the release commit, web smoke and native CI are green, and the release journey (TV-1072) passes for sign-in, add flight, CSV import with confirmation, first stamp, Explore browse and check-in, Wrapped share and account deletion. A pasted booking is confirmed only after its passenger matches the user's first name (TV-354). | TV-356, TV-357, TV-332, TV-370, TV-1072, TV-354 |
| R6 | Premium design | An independent design verdict, from a reviewer with vision, for Settings, Explore root, Overview and mobile detail screens. Every defect in the [defect register](DESIGN_AUDIT_2026-12-19.md#defect-register) is fixed in its registered capture. Phone and wide captures exist for every root destination. 200 % text and reduced motion are verified. | TV-1002, TV-1003, TV-1021, TV-1022, TV-1023, TV-1025, TV-1026, TV-1043, TV-894 |
| R7 | Honest numbers | No unknown value is rendered as zero. Partial values say so. Ratings come only from merged, calibrated data. TV-902 is on `main`; TV-1092 is therefore required for release, so no operator import path ships. Annual, cumulative and lifetime figures follow the [travel analytics](../architecture/TRAVEL_ANALYTICS.md) contract: Overview, Wrapped and the first-time star read one projection, day-, month- and year-precision flights count at their recorded precision, first-time means New in dated recorded history with uncertainty explicit, and the annual-statistics qualification (TV-1140) passes on the release commit. | TV-1024, TV-377, TV-1092, TV-1135, TV-1141, TV-1136, TV-1137, TV-1138, TV-1139, TV-1140 |
| R8 | Performance | Existing query budgets and Explore budgets (TV-836) met on the release commit. | TV-836 |
| R9 | Mobile release | Signed Android and iOS builds install on real devices and actual store forms are validated against evidence on the release revision. TV-1010 prepares credential-free configuration, disclosures and checklist; TV-1070 records the later authorized account/device evidence before R9 PASS. Auto-visits are either field-qualified (TV-825) or shipped switched off. | TV-1010, TV-825 |
| R10 | Accessibility and locales | Seven-locale parity checks green. Screen-state coverage (empty, loading, error, offline) complete. First-session discovery and recovery pass with a keyboard and a screen reader (TV-355). | TV-377, TV-355 |
| R11 | Explore release | Featured art edition gate (TV-817) and Explore qualification (TV-836) PASS. | TV-817, TV-836 |
| R12 | Sign-off | Independent release review (TV-1070) with no PENDING item, followed by owner sign-off. | TV-1070 |

### Not release blockers

These are optional for the first release. `scripts/tests/test_release_graph.py` reads this list: a ticket named here must not be in TV-1070's dependency closure, and a ticket in the closure must not be named here.

- Live Moments (TV-1050–TV-1057, TV-1060–TV-1063, TV-1065, TV-1066). Target 1.1 unless the owner promotes it.
- Experience Intelligence and its catalogue translation tool (TV-1035–TV-1038, TV-1079, TV-1080–TV-1085, TV-1170–TV-1186).
- Airport Knowledge Engine, airport scores and Crown Jewels (TV-1040–TV-1042, TV-1044–TV-1049, TV-1086, TV-1096–TV-1098). The Airport Passport page itself is a release item under R6, because it fixes D13.
- Re-scoring, the single published ranking and the worldwide rating roadmap (TV-1030–TV-1034, TV-1091, TV-1093–TV-1095, TV-1101–TV-1134).
- CI speed-ups and import refactors (TV-1004, TV-1073–TV-1078, TV-1087, TV-1088). They make the release cheaper to reach, but a slow CI does not block it.
- Art shards beyond the featured edition.
- Motion and video (including TV-1189 physical mobile playback qualification; optional for the first product release).
- Optional P2 work outside TV-1070’s dependency closure; it may be developed before R0.

### Active P0 work outside the release

`P0` marks the first Next Horizon slice, not the release scope. These open P0 tickets are not release blockers, and the release-graph test requires every other open P0 ticket to be in TV-1070's closure:

- TV-410, TV-408: Explorer Rank calibration and the owner's approval of names and thresholds (the TV-407 proposal is implemented). The rank is derived at read time, so a later calibration rewrites no stored data.
- TV-1200–TV-1211, TV-1255, TV-1262: Best window card, interactive flight preview, window comparison and device checks. The upstream globe and these first Earth features can ship independently of R0.
- TV-540, TV-547: desktop 4K video qualification and codec licence clearance (motion and video are optional).
- TV-820–TV-825, TV-889, TV-1199: automatic visits, encryption of their stored data and their production approval. R9 allows them to ship switched off, but on Android only under the background-location rule in [store readiness](../ops/STORE_READINESS.md#unresolved-blockers): for Google Play, switched off is not enough.

None of these may weaken R1–R12 when they ship.

## Two finish lines

Finishing TV-1070 makes Tripventory production-ready. It does not finish the differentiated product. The two are tracked separately so that neither is mistaken for the other.

- **Minimum production-ready release (TV-1070).** R1–R12 hold on one commit:
  - security, privacy and legal
  - correct data
  - operations
  - the core flows
  - premium design of every root destination, including the Airport Passport
  - honest numbers and performance
  - signed mobile builds
  - accessibility and locales
  - the Explore art edition
  TV-1070's dependency closure is the exact list, and `test_release_graph.py` keeps it complete.
- **Full product vision.** The release plus every group under "Not release blockers", including optional P2 work:
  - Live Moments with the private trail map and automatic arrival moments (target 1.1)
  - one v0.4 ranking for attractions and one for airports, visit-capable world sights and editions
  - guides for 480 places, airport knowledge for 200 airports, Crown Jewels and airport scores on the Passport
  - art beyond the featured edition, motion and video
  - the open P0 work above: Explorer Rank calibration and automatic visits
  Each item already has a contract and tickets, so no new architecture is needed.
- **Owner decisions only the vision needs:**
  - provider flight status (TV-1058)
  - email and SMS delivery (TV-1064)
  - the identity list of promoted world sights (TV-1095, approved by merging it)
  - the video codec licence (TV-547)
- **Progress.** Report the release as the open tickets in TV-1070's closure, and the vision as the open tickets of the groups above, including optional P2 work. Release scope is independent of scheduling priority.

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
6. **Periods never mix.** Every figure names its period; an annual figure is never shown as lifetime or cumulative, and "new" means new in the recorded history under the [travel analytics](../architecture/TRAVEL_ANALYTICS.md) status rules.

## CI and screenshot economics

Measured on 2026-12-19 from recent GitHub Actions runs on `main` and pull requests:

| Item | Measurement |
|---|---|
| PR CI wall time | Median 13 min, max 19 min |
| Critical path | "JVM, shared and backend" job: median 10.0 min, max 17.4 min. Its single `verifyJvm` step took 720 s. |
| JVM tests | 367 suites, 606 s in total. Backend is 566 s, run serially (`junit.jupiter.execution.parallel.enabled=false`). |
| Slowest suites | `CommitCaptureQueryBudgetPerformanceTest` 85 s, `JdbcFlightAchievementFactsIntegrationTest` 40 s, `QueryBudgetPerformanceTest` 32 s, `UnescoCatalogImporterIntegrationTest` 24 s, `CsvSourceFormatsIntegrationTest` 21 s |
| Web E2E | Bundle job: 64–72 s on a cache hit, 261–403 s on a miss (its build step 198–350 s; last eight `main` runs). Then shards: catalogue 6.6, explore 5.2, flights 4.7, wrapped 3.7 min |
| Native | Android 388 s on PRs: 206 s building the APKs and 129 s of instrumentation (an earlier sample gave 4.8 min). iOS 28 min, which already runs only when a PR is marked Ready. |
| Perf comparison | Median 8 min |
| PR screenshots | Median about 9 min per render. This reset's 12-view request took about 10 min end to end. |

Decisions:

- **Target: a PR critical path under 5 minutes with every gate kept.** The plan:

  | Path | Now | Lever | Target |
  |---|---|---|---|
  | JVM job | 10.0 min | Parallel forks (TV-1004), then three runner shards with a union gate that fails if any test class is missing (TV-1073) | ≤ 5.0 min |
  | Web E2E, bundle cached | cache restore, then up to 6.6 min | Duration-balanced shards, from 4 to 6 (TV-1075) | ≤ 4.0 min |
  | Web E2E, bundle miss | 261–403 s + 6.6 min | Fewer Gradle-home cache misses (TV-1076), then profile the production bundle, keeping its artifact identical (TV-1074), then the shards above | ≤ 3.5 + 3.5 min |
  | JVM job, catalogue generator step | 41–63 s inside the job | Move the step, unchanged, into a parallel job (TV-1087) | 0 s on the JVM path |
  | Android | 388 s | Build and emulator reuse, measured first (TV-1088) | ≤ 270 s |
  | Perf comparison | median 8 min | The owner's benchmark-workflow changes (#477–#479) already skip unchanged product; no ticket here duplicates them | reported separately |

  A UI change that misses the bundle cache stays above 5 minutes unless TV-1074 beats its target. That is reported honestly rather than met by weakening a gate. Development bundles, skipped optimisation and dropped tests are not levers.
- Perf-tagged suites stay serial and separate.
- Screenshot rendering already reuses the exact merge or head bundle and captures six views in parallel (`reuse-screenshot-bundle.sh`, `pr-screenshots.py`). No new screenshot ticket repeats that work. Render time falls with TV-1074 because the cache-miss build is the slow part.
- Generating captures needs only a browser (`render`). Judging them needs a model with vision. A text-only model may write a registry entry, but never passes a visual gate.
- Micro CI-performance PRs have a measurement bar. Merge one only with a median saving of at least 30 s, or at least 5 % of the affected job, over three runs. Batch small changes. At the time of the audit, nine perf PRs were open and five edited the same `ci.yml`, so every merge invalidated the others. Every CI ticket here therefore reserves the shared `file/ci-workflow` lane and runs one at a time.
- Screenshots stay selective by manifest paths. Request a view only when a ticket changes it or a review needs it. A docs-only PR requests none, unless an audit needs current-main evidence, as this one did.

## Imports

Audited on 2026-12-19:

- **Re-import is already idempotent.** CSV and calendar imports both hash the content (SHA-256) and return the existing batch for the same file.
- **Timed rows still need confirmation.** This is the remaining P0 gap: TV-356 adds the API and TV-357 the single-tick UI.
- **`FlightCsvImportService` is 49,997 bytes, over the 48 KB target.** TV-1077 splits it without behaviour change.
- **Batch storage is duplicated.** The CSV and calendar services repeat batch creation and dedup SQL. TV-1078 extracts one `ImportBatchStore`, which the boarding-pass (TV-707) and Gmail (TV-702) sources then reuse.
- **No new import format is planned for the release.**

## Static data

Static data was audited in 57+ passes before this reset; do not repeat that work. Open REVIEW findings come from `scripts/data-doctor.py --json`, and the reset turned them into batched tickets:

| Finding | Ticket(s) |
|---|---|
| 239 low-passenger outliers | TV-1011–TV-1014, by IATA letter |
| 445 city identities | TV-1015–TV-1017 |
| 301 unverified coordinates | TV-1018–TV-1020 |
| UNESCO licence | TV-1008, owner decision |

Stale passenger years (2,506 rows) and rows without a direct source (2,613) are known limits, not release blockers: rarity bands tolerate year drift, and the figures carry their year. They are documented in the release notes.
