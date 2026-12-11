# The First 90 Seconds — Your World, Reconstructed

**PL:** Twój świat na nowo. Proposed NH-01/02/03/04 onboarding design. First meaningful personal discovery, not profile setup, is the activation goal. A full history is valuable but is never a prerequisite. Reuse existing capture, import, authoritative footprint, Discovery Inbox and World Reveal. No new primary tab, fake data, compulsory questionnaire or delayed work promise.

![Six onboarding concept screens](next-horizon-art/15-first-90-seconds.svg)

## 1. Opening experience: one question, three paths

EN hero: **Your travels have more stories to tell.**  
PL: **Twoje podróże kryją więcej, niż myślisz.**

EN supporting line: Bring your travel history. See your countries, rare finds and collections come to life.  
PL: Dodaj historię podróży. Zobacz swoje kraje, rzadkie odkrycia i kolekcje.

Show a small static or gently appearing demonstration of a map, a regional seal and one fact, explicitly labelled “Example / Przykład”. Do not animate an empty globe for several seconds. The first actionable screen is already the import chooser, not a slideshow.

```text
TRIPVENTORY · Collect the world.

Your travels have more stories to tell.
[ miniature example atlas + three seals ]
Example

HOW WOULD YOU LIKE TO START?
[ Import my flights ]            Recommended if you have a file
  CSV, flight apps, calendar files
[ Tell my travel story ]          Type or dictate
  Describe trips in your own words
[ Start with a few memories ]
  Select countries or add a flight

More ways: Paste a booking · Scan a boarding pass*
[ Explore a demo ]    [ Sign in ]
* Only display when available on this platform.
```

Source selection is progressive disclosure, not seven equal buttons. Prefer import as the primary route for existing logs; voice/text for people without logs; country-first or one flight as instant fallback. Never assume a user has a flight app. Only show enabled capabilities and accurate privacy explanation. In the first release without TV-264, substitute “Add a few memories” as the second primary route and offer paste route-list only if deterministic parser is implemented. No fake disabled promise of email scanning, AI or QR. Demo is clearly separate and optional; no mandatory tour, login wall or permission prompt just to see example value. Existing sign-in return is visible.

## 2. Timing: targets, not a countdown or SLA

| Time | Export already on device | No file, AI available | No file, no AI |
|---|---|---|---|
| 0–10s | Hero and chooser | Same | Same |
| 10–25s | Pick CSV/ICS; auto-detect | Type/dictate a few journeys, opt in | Tap a few already visited countries or enter one flight |
| 25–50s | Staged preview, own history confirmation | Review structured proposals; no fabricated dates | Review selections and explicitly confirm past visits |
| 50–70s | Commit eligible selected rows, leave unresolved for review | Confirm clear proposals, defer ambiguous | Commit known facts |
| 70–90s | Personal World Reveal and one discovery | Smaller personal reveal, continue reconstructing | Actual initial map and relevant collection progress |

These timings are hypotheses for usability testing. Network, login, permission, export retrieval, AI latency, large input and user reading time can exceed 90 seconds; no fake countdown, no forcing completion, no artificial wait. If file isn't ready, show export help and an immediate alternate path, preserve draft if supported. User may explore demo while deciding, but demo never mixes with personal data or counts as personal activation. If no backend/auth flow is available, show only demo or local supported capture; do not imply guest import exists.

## 3. Source picker: use what exists now

Backlog on the reviewed PR branch marks TV-252/253/257 CSV and ICS, TV-254/279 GPX, TV-255 World Reveal, TV-236 Quick Capture, TV-272 own archive and TV-256 Discovery Inbox implemented. This is documentation status, not a runtime verification. TV-264 AI extraction is planned; no broad mailbox sync or boarding-pass camera capability established. Verify actual branch behavior before enabling UI.

| Source | User action | Delivery / priority |
|---|---|---|
| Flighty | Export file from own account; select attachment/file | Existing adapter documented; verify sample schema |
| myFlightradar24 | Export CSV, choose file | Existing adapter documented; official FAQ export available |
| OpenFlights | Export file; select supported layout | Existing adapter documented |
| App in the Air | Choose existing historical export | Existing CSV adapter documented; do not promise service recovery or arbitrary TXT |
| Tripventory CSV | Choose supported template or own compatible CSV | Existing deterministic staging |
| Calendar (.ics) | Select exported calendar file | Existing TV-253 deterministic extraction + identity confirmation |
| Own archive | Restore supported JSON/ZIP through existing account archive flow | TV-272; separate from generic CSV |
| byAir / TripIt / FlightMemory / other logs | Choose file if compatible; otherwise preview unsupported format and offer template or adapter request | Verify fixtures and add adapters before advertising native support. byAir documents CSV import/export capabilities; export availability/schema can differ. Do not promise direct app/account migration. |
| Spreadsheet / copy & paste | Paste tabular rows or export to supported CSV | Existing CSV first; paste-to-table adapter proposed |
| Free text / voice | Explicitly opt in to extraction of selected text | TV-264 planned; speech feasibility separate |
| Boarding pass photo / barcode | Select photo or camera only after user action | Proposed; deterministic BCBP decode first |
| Selected booking emails / PDF | Paste selected text first; files/share sheet later | TV-264 planned, PDF/text extraction separate |
| Mailbox history | Opt-in scoped retrieval after approval | Future major feature; never primary launch dependency |
| GPX | Pick existing recorded track | Existing road-trip flow; lower priority, no inference of visits |
| Country starter / single flight | Existing explicit capture | Reuse current manual capture; country batch UI proposed |

One file-picker entry with drag-and-drop on web where supported, share-to-Tripventory on mobile only after platform spike. Auto-detect by schema content, not filename; select source manually only when detection ambiguous. Provide localised source-specific “How to export” links, not brittle app deep links or instructions that assume current menus. If export is emailed, return to onboarding with chosen attachment through OS file picker; allow “I’ll do this later”. No claim that all source applications support current export formats. No scraping account credentials or private APIs.

Suggested microcopy: **Already tracking your flights? Bring them all. / Masz już historię lotów? Przenieś ją do Tripventory.**

## 4. Review that does not become a spreadsheet job

Existing staging is authoritative. User explicitly identifies passenger/own travel and confirms selected records, including completed versus planned/unknown status; no automatic flown state from booking, scheduled date or boarding pass. For CSV with known provenance and validated rows, one grouped explicit confirmation of eligible selected rows is useful if existing import rules allow it. Never bypass required individual identity/ambiguity review, validation or timeline conflict rules.

```text
FLIGHT HISTORY FOUND
100 rows · recognised myFlightradar24 layout
  92 eligible selected records
   5 potential duplicates
   3 need review
[ Review 3 ]    [ Preview selected flights ]
[ Confirm eligible 92 ]    [ Cancel ]
```

Illustrative counts, no guarantee. Distinguish exact duplicates from conflicts and update candidates; no silent overwrites. Review details include source fields, date precision, possible matches and reason. Confirm known own historical flights, not all past bookings. User can deselect and correct. If actual commit differs from preview, report actual outcome, not stale counts. For 5,000 rows use existing staged/paged/lazy review; if network slow show real processed count only when available, otherwise indeterminate status and safe cancel/back according to actual backend behavior. No progress estimates or claims of background persistence unless implemented. No duplicate celebration on retry. Account boundary: anonymous sample/local draft only; server-side import/auth requires sign-in under existing architecture. Request sign-in when needed, explain why, preserve source/draft if safe and supported, never put raw PII into URL or analytics. Guest migration proposal requires separate owner identity/privacy review; do not require a guest backend to launch this flow.

## 5. Tell My Travel Story / Opowiedz o swoich podróżach

A conversational text box, not an interrogation. Suggested prompts:
- “Think of your last three trips. Where did you go and roughly when?”
- “Wymień ostatnie trzy podróże. Dokąd? Mniej więcej kiedy?”
- “In 2024 I flew from Kraków to Rome in May; in July I visited Japan and Korea. I remember flying Seoul to Tokyo, but not the date.”

Allow typed, pasted and OS keyboard dictation as the simplest voice path (no app microphone access needed when OS supports it; keyboard provider privacy remains its own policy). Optional dedicated push-to-talk later: explicit permission, visible recording state, stop/edit transcript, no continuous listening, no recording retained by default; investigate platform and provider rights. Never promise speech recognition offline unless actually supported. No required voice permission. TV-264 uses explicit per-invocation opt-in and Tier C extraction, not direct writes. Only send the user-selected text to approved provider under OD-09, discard raw prompt PII after staging as specified. If AI disabled/unavailable, retain editable text locally where supported, offer deterministic manual capture or paste route list. No hidden retry or hallucinated answer.

```text
I found these possible memories:
[ Flight ] KRK → Rome airport unknown | May 2024
[ Visit ] Japan | July 2024
[ Visit ] South Korea | July 2024
[ Flight ] Seoul → Tokyo | date unknown

Confirm what actually happened.
[ Edit airport ] [ Add date ] [ Confirm visit ] [ Dismiss ]
```

Examples are illustrative proposals. Do not infer airport from multi-airport city, return route, connections, exact day, airline, passenger, or completed flight from “booked”. OD-02 supports exact DATE_ONLY without time, not invented dates for month/year. If flight model cannot represent month/year/undated, keep flight as unresolved proposal; allow explicit country/place visit with existing supported date precision separately. No fake 1st/15th of month. Ask only one high-impact clarifying question at a time; user can skip and still reveal confirmed memories. Confirm explicit user intent for each proposed fact; never force user to reconstruct every city. Count countries only with actual qualification and canonical scope. If user says “Japan, Korea, Thailand” with explicit past visit intent, country starter may be faster than AI. Show partial discovery only based on real committed subset.

## 6. Creative low-friction capture ideas

| Name EN / PL | Interaction | Cost / gate |
|---|---|---|
| Passport Starter / Pierwsze pieczątki | Search/tap 3–10 countries already visited; one explicit confirmation of eligible visits, unknown date if supported | S; existing manual visit semantics; no flight fabrication |
| Route Scribble / Szkic trasy | Paste “KRK–FCO, 2024-05-12” lines; deterministic IATA + exact date parsing | S; invalid/missing fields staged; no inferred return |
| Airport Chain / Łańcuch lotnisk | Type KRK → WAW → TPE; review individual legs, dates and status | S; never treat text chain as completed itinerary without confirmation |
| Booking Paste / Wklej rezerwację | Paste selected booking text or confirmation email, not entire mailbox | TV-264 dependency |
| Calendar Drop / Import z kalendarza | Pick .ics and confirm identity/status | Existing TV-253, no calendar account permission |
| Boarding Pass Stack / Stos kart pokładowych | Multi-select photos or scan successive codes, review in one list | M; BCBP decoder spike, camera/file permissions |
| Screenshot Drop / Wrzut zrzutów | User selects screenshots of old flight list; OCR/vision suggestions only | M; separate OD-09/privacy approval; not guaranteed exact extraction |
| Travel Notes / Notatki z podróży | Paste own table, chat excerpt or notes, remove other people's details | S deterministic tabular, M AI path |
| One Real Journey / Jedna prawdziwa podróż | Add most recent known flight via existing manual/offline capture | XS; minimal known date + endpoints or existing alternative |
| Bring Your Atlas / Przenieś atlas | Import explicit visited-country list independently of flights | S; canonical mapping, confirm actual visits, no automatic parent/territory conversion |
| Travel Folder / Folder podróży | Multi-file chooser for supported CSV/ICS/booking attachments | M; bounded file size/count, source isolation, dedup and explicit review |
| Share to Tripventory / Udostępnij do Tripventory | OS share selected file/text from flight app/email/files | S/M platform integration; no broad read permission |
| Mailbox Reconstruction / Odtwórz historię z poczty | Optional scoped one-off retrieval of travel candidates | L; separate security/compliance review |

Passport Starter must support normal search, multi-select, remove accidental picks and neutral skip. No map-only interaction or forced “visited” defaults. User sees the count of selected actual visits, not a fictional flight count. If batch manual visit API unavailable, start with one existing capture, then optional repeat. Country-only history can yield real country/approved set facts, not airports, fleet, flight statistics or aviation DNA. For approximate dates use approved precision only. Don't infer nationality/home from first selection.

### Boarding passes: not just QR

IATA Resolution 792 BCBP uses PDF417, Aztec, Data Matrix and QR formats. Start with one platform feasibility spike and local decode for supported symbologies, parse bounded standard fields into a proposal, discard raw barcode/PNR/seat/other passenger information not needed for reconstruction. Only retain fields authorized by existing import policy. Validate decoded route, carrier and date; travel day/year ambiguity may require user confirmation. A pass establishes authorization/booking context, not proof of actual travel. Support multi-leg passes without blindly creating connections or duplicate segments. Reject arbitrary URL QR codes, malformed/oversized payloads, and unsupported codes without opening URLs; no upload of raw photos by default. Camera denied → file picker/manual. PDF/image OCR later only for selected files and approved provider/data flow. No passport scan required; passport stamps cannot reliably reconstruct flights and may reveal unnecessary sensitive personal data.

## 7. Mailbox reconstruction: later, not launch dependency

Do not design this as “read all emails.” Offer one clear, optional scope: find flight booking candidates in a user-selected time range or travel label/folder where provider supports it. Explain actual OAuth permission breadth truthfully: a filtered search in the app is not a narrowly scoped provider permission. Google Gmail read scopes may be restricted, require OAuth verification and, where restricted data is stored or transmitted via servers, security assessment. Provider policy, allowed use, AI transfer/processing, retention and deletion need dedicated approval; no assumption that consent alone permits broad processing.

Architecture proposal: separate provider connector, least privilege read-only OAuth, secure tokens with revocation, explicit scan range and limit, candidate search and deterministic parsing first, minimal selected content retrieval, no full mailbox export/archive, no unrelated mail processing, no raw mail logs, no training or secondary use, no ongoing sync by default. Review passengers and distinguish cancelled/rebooked/duplicate reservations, future plans, actual travel and uncertain evidence. Email bookings never prove flight completed. AI processing of provider data is separate from TV-264 paste consent and gated by provider policy, legal/security review and explicit permission. Allow disconnect/delete imported proposals and show effects on confirmed data under existing account deletion policies. If access fails or denied, return to paste/CSV. Don't advertise until actually verified and shipped.

Reference checks (2026-12-11):
- [Gmail API scopes](https://developers.google.com/workspace/gmail/api/auth/scopes) and [restricted scope verification](https://developers.google.com/identity/protocols/oauth2/production-readiness/restricted-scope-verification).
- [Google Workspace user data developer policy](https://developers.google.com/workspace/workspace-api-user-data-developer-policy).
- [IATA common use standards / BCBP](https://www.iata.org/en/programs/passenger/common-use/).
- [myFlightradar24 FAQ](https://my.flightradar24.com/about/faq), [Flighty import guidance](https://flighty.com/help/importing-flights), [byAir FAQ](https://www.byairapp.com/faq/). These verify context, not Tripventory adapter compatibility or app-specific export instructions.

## 8. World Reveal: reward confirmed history, not upload

After actual successful commit use TV-255 existing World Reveal and [Collector's Moment](NEXT_HORIZON_COLLECTORS_MOMENT.md). One optional Constellation Bloom up to 700 ms, all controls immediately available; no per-item celebration, no fake count-up. On import failure or only proposals, show factual review state instead of claiming discoveries. For already collected entries, use current totals or true delta with correct labels. First reconstruction may contain older travel; no invented completion dates.

```text
YOUR WORLD, RECONSTRUCTED
92 flights added · 3 records need review

      [actual personal atlas]
  24 countries    41 airports
  8 achievements  2 collection seals

YOUR FIRST DISCOVERY
A country appears in your airport history but isn't collected.
[ Explore my new discoveries ]   [ View my atlas ]
[ Review 3 records ]             [ Add more history ]
```

All counts synthetic; show only supported actual results. If mixed scored trophies and visual seals, distinguish them and avoid double count. Select one evidence-backed insight using stable editorial priority and availability, not "rarest" guessed from lack of data:
1. Actual completed collection / approved trophy when relevant.
2. Actual rare collected airport with approved rarity.
3. The Almost World actual airport-only country (never counted).
4. Actual set progress (Within Reach / Missing Link).
5. Factual Travel DNA facet; named archetype only if rubric approved and evidence sufficient.
6. If only one country/flight, show that actual discovery and relevant set memberships.
7. If no eligible result, show import outcome and optional review, no fake insight.

The result must look personal, not like a generic empty dashboard. No auto-open every new achievement. One primary CTA opens exact batch discoveries, optional “Why it counts” and existing review path. Avoid forcing sharing or account creation at reveal; save invitation only for supported local guest flow, server auth before commit where required.

## 9. After the first 90 seconds: next five minutes

| Stage | Screen | User value |
|---|---|---|
| Reveal | Actual atlas + one hero fact | Immediate surprise |
| Explore | Scoped discovery shelf | Compact emblems, tap details, no mandatory acknowledgment |
| Understand | Why it counts, actual evidence | Trust, correct one record if desired |
| Discover | The Almost World or Missing Link | An unexpected relation in their own history |
| Identity | Travel DNA factual facets / optional approved archetype | Personal story |
| Continue | Add more history or record next planned flight | Future Unlocks if eligible |
| Save/share | Existing account persistence or approved aggregate share | Optional; private by default |

One contextual next step on Overview, not seven prompts. If a rich import, show completed collections and rare finds; if sparse, show one real stamp and optional capture; if all records unresolved, guide review of one high-value candidate; if planned-only, show future scenario, not real collection; if user wants demo, keep demo watermark and isolated state. Returning users bypass onboarding and use Quick Capture/Import hub. Never nag to complete personal history. User can dismiss onboarding help, reopen source chooser via existing Import. No notifications or task scheduler for MVP.

## 10. State machine and engineering slices

```text
CHOOSE_SOURCE → SELECT_INPUT → STAGE → REVIEW → COMMIT → REVEAL → ATLAS
                    ↘ ERROR / UNSUPPORTED → CHOOSE_SOURCE
                              ↘ NEEDS_AUTH → AUTH → RESUME (if safe)
                              ↘ CANCEL → EXISTING_ATLAS / CHOOSER
DEMO → SAMPLE_ATLAS → CHOOSE_SOURCE (never merge)
```

Stages use current import/auth machinery; conceptual state names, not new schema. Keep only necessary ephemeral draft state; if persistence not supported, tell user before discarding. No new canonical facts from previews. Server commit idempotency, actual before/after projection, duplicate/conflict handling, cancellation, stale response invalidation, retry, isolation and deletion remain authoritative. Use existing Compose Multiplatform and localized UiText; no new web framework. Avoid independent parser per entry path: adapters converge into existing staging/verification. Reuse typed evidence and supported date precision.

| Slice | MVP priority | Scope |
|---|---|---|
| FS-01 | P0 | Source-first chooser and export help; existing Import hub + Quick Capture + demo |
| FS-02 | P0 | Existing CSV/ICS grouped review and actual World Reveal route; verify runtime |
| FS-03 | P0 | One-flight and country starter; use existing manual semantics; batch only when approved |
| FS-04 | P1 | Deterministic paste route/table staging and date ambiguity |
| FS-05 | P1 | TV-264 free text, keyboard dictation; one high-impact question |
| FS-06 | P1 | BCBP local decode spike and selected pass stack |
| FS-07 | P2 | Share sheet/multi-file, selected PDF/screenshots with privacy gate |
| FS-08 | P2 | Mailbox OAuth/security feasibility; not launch dependency |
| FS-09 | P1 | One post-reveal insight, scoped discovery shelf; reuse existing projections |
| FS-10 | P2 | Guest migration only after identity decision; sample-only launch alternative |

Proposal IDs only; promote actual TV tickets after owner review, not active backlog edits.

## 11. Acceptance and research

Test with actual fixture files and representative EN/PL readers: 100 valid rows, 5,000 rows, 92/5/3 mixed review, duplicate reimport, non-own passenger, future booking, cancelled and diverted flight, DATE_ONLY, month-only notes, ambiguous airports, malformed file/code, camera/mic denied, AI disabled/timeout, unsupported byAir export, login cancellation, offline, storage failure, partial commit, zero unlocks, returning user, reduced motion, narrow screen, 200% font and all seven locale packs. Check no demo data in actual atlas, no synthetic day or actual flight from booking, no raw PII in telemetry/share, no arbitrary claims after failed import. Check account deletion and separation.

Measure moderated time to first personal confirmed fact and first personal meaningful discovery separately from demo exploration, with task-specific scenario and real consent/review time. Suggested design target: file-ready and quick-capture tasks can reach a meaningful reveal in 90s where existing backend permits; do not promise every user full history in 90s. Observe whether users understand actual vs proposed counts, can find their source, know why login/access is needed, and voluntarily explore at least one discovery. No new client analytics SDK under OP-02. Real device/backend performance and accessibility QA required.

**Launch judgment:** CSV/ICS + quick country starter + actual reveal beats waiting for mailbox sync. Text and pass scanning broaden acquisition, but cannot delay the smallest truthful first-session experience.
