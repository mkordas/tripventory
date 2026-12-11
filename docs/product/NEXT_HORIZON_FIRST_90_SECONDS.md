# First 90 Seconds — Your World, Reconstructed / Twój świat na nowo

NH-01/02/03/04 · [Shared contract](NEXT_HORIZON.md) · [Six mockups](next-horizon-art/15-first-90-seconds.svg). Target: first meaningful **personal** discovery, not full history in 90s. No onboarding questionnaire or mandatory tour.

## Entry and flow

Hero: “Your travels have more stories to tell.” / “Twoje podróże kryją więcej, niż myślisz.” Small labelled example atlas and three actions: **Import my flights** (CSV/apps/calendar), **Tell my travel story** (type/dictate, only if available), **Start with a few memories** (countries/one flight). More ways: booking paste, scan pass, file share when supported. Demo isolated; returning sign-in visible. If AI unavailable, prioritize manual capture. Show only enabled features.

| Target | File ready | No file, AI available | No file, no AI |
|---|---|---|---|
| 0–10s | Source chooser | Same | Same |
| 10–25s | Pick CSV/ICS | Type/dictate trips, opt in | Select actual countries or one flight |
| 25–50s | Staged preview/identity | Review proposals | Confirm visits |
| 50–70s | Confirm eligible selected records | Confirm clear proposals | Commit known facts |
| 70–90s | Personal World Reveal | Partial personal reveal | Initial actual atlas |

Times are usability hypotheses. If export/auth/AI/network/review takes longer, honest status and alternate path, not fake countdown. Demo is not personal activation.

## Sources and delivery

| Source | Action / readiness |
|---|---|
| myFlightradar24, Flighty, OpenFlights, App in the Air, Tripventory CSV | Existing documented adapters TV-252/253/257; verify actual schema, auto-detect by contents, export help. |
| Calendar Drop | Existing .ics TV-253; select file, identity/status review. |
| Own archive | Existing TV-272 JSON/ZIP restore, separate flow. |
| byAir, TripIt, FlightMemory, other exports | Verify samples and add adapters before claiming native support; unsupported → template/export help. No credential scraping. |
| Passport Starter / Pierwsze pieczątki | Search/multi-select 3–10 actually visited canonical countries, remove accidental picks, explicit opt-in to manual country marking (off by default), confirmation and supported unknown date; if disabled/unavailable use flight/place capture. One capture fallback if no batch API. No fabricated flights. |
| One Real Journey | Existing manual/offline flight capture, known date/endpoints; no mandatory flight number/time when supported. |
| Bring Your Atlas | Paste visited-country list, same explicit opt-in, canonical mapping and confirmation. |
| Route Scribble | Deterministic IATA/date rows (KRK–FCO, 2024-05-12); stage missing/invalid fields. |
| Airport Chain | KRK → WAW → TPE; review each leg/date/status; no inferred return. |
| Travel Notes / Booking Paste | Paste selected notes or booking text; deterministic table where possible, opt-in TV-264 extraction otherwise. |
| Tell My Travel Story | TV-264 planned; typed text or OS keyboard dictation first, dedicated push-to-talk later. |
| Boarding Pass Stack | Local barcode decode, multi-select/scan, grouped review; spike below. |
| Screenshot Drop / Travel Folder | Selected screenshots/PDF or multiple supported files; OCR/vision and limits/privacy review, no raw photo uploads by default. |
| Share to Tripventory | OS share selected file/text; platform spike, no broad permission. |
| GPX | Existing TV-254/279 road-trip flow, candidates not visits. |
| Mailbox Reconstruction | Later major OAuth/security feature, not launch dependency. |

One chooser, drag/drop where supported, source-specific official export links, manual source only if ambiguous. Preserve draft when safely supported. Account boundary: sample/local draft only without auth unless approved guest architecture; request auth before server commit as required. Do not retain raw import/mail/barcode data across auth unless existing secure lifecycle supports it. Guest migration later: separate store, explicit merge preview, dedup, clear local data, no silent overwrite, safe auth cancellation.

## Staging and confirmation

Example 100 rows: 92 eligible selected, 5 possible duplicates, 3 review. Show recognized schema, preview/deselect/edit, identity and actual completed/planned/unknown status. Grouped explicit confirmation only for already validated eligible own records per current rules; no silent updates, identity bypass or blind ambiguous confirmation. 5,000 rows lazy/paged. Actual outcome replaces preview; unresolved remain reviewable. Retry idempotent, no duplicate reward. No personal reveal on failed commit or proposals alone.

## Text and voice

Prompt: “Think of your last three trips. Where did you go and roughly when?” / “Wymień ostatnie trzy podróże. Dokąd? Mniej więcej kiedy?”. Example: Kraków–Rome May 2024, Japan/Korea July, Seoul–Tokyo date unknown. Extract country visit proposals separately from flight proposals. No airport guessed for multi-airport city, return, exact day, airline/passenger/completion invented. OD-02 DATE_ONLY is exact calendar day without time; month/year-only flight stays unresolved if unsupported. Allow supported visit date precision. Ask one high-impact question, skip ambiguity, reveal confirmed subset. TV-264 opt-in per invocation → staging → deterministic GeoEntity/TimelineValidator checks → mandatory passenger-name confirmation for bookings → confirm/edit/dismiss; discard raw prompt PII, no AI dedup/merge/core writes. OS keyboard dictation simplest; dedicated mic only explicit permission/start/stop/edit, no continuous recording/retention. AI unavailable → editable draft/manual path.

## Boarding passes and mail

BCBP IATA 792 supports PDF417/Aztec/Data Matrix/QR; local bounded decoder, validate route/carrier/day/year and own passenger, multileg review; discard unnecessary raw code/PNR/seat/other passenger data. Pass/booking ≠ completed flight. Reject malformed or arbitrary URL QR without opening. Camera denied → file/manual. OCR selected images later, no passport scan.
Mailbox: one-off user-selected range/label where supported, honest OAuth scope (filter ≠ narrow permission). Least privilege read-only tokens, revocation, candidate search then minimal selected content; no full mailbox archive, unrelated mail, training, raw logs or default ongoing sync. Google restricted scopes may require verification/security assessment; provider policy and AI transfer need separate security/legal/owner review, not merely paste consent. Review cancellations/rebookings/passengers/status; disconnect/delete and explain confirmed facts separately; denial → paste/CSV. Sources: [Gmail scopes](https://developers.google.com/workspace/gmail/api/auth/scopes), [verification](https://developers.google.com/identity/protocols/oauth2/production-readiness/restricted-scope-verification), [data policy](https://developers.google.com/workspace/workspace-api-user-data-developer-policy), [IATA](https://www.iata.org/en/programs/passenger/common-use/), [FR24 FAQ](https://my.flightradar24.com/about/faq), [Flighty help](https://flighty.com/help/importing-flights), [byAir FAQ](https://www.byairapp.com/faq/).

## Personal reveal and next five minutes

TV-255 + [Collector's Moment](NEXT_HORIZON_COLLECTORS_MOMENT.md). Actual atlas, confirmed counts/delta, unresolved review link; one hero fact by availability: completed set/trophy → rare eligible item → Almost World → Within Reach/Missing Link → factual DNA → first real stamp. No forced sharing. Primary CTA exact newly unlocked shelf; secondary atlas and add more history. Next: explore one detail/evidence → optional unexpected insight/identity → add history or planned flight/Future Unlocks. One contextual action on Overview, not seven prompts. Empty/only planned/only unresolved have appropriate factual state; returning user bypasses onboarding.

## Implementation and acceptance

CHOOSE → SELECT → STAGE → REVIEW → COMMIT → REVEAL → ATLAS; unsupported/error/cancel → chooser or existing atlas; auth → safe resume; DEMO isolated. Adapters converge on existing staging and projections, no new parser per UI.

| Slice | Priority | Scope |
|---|---|---|
| FS-01/02/03 | P0 | Source chooser/export help, existing CSV/ICS review/reveal, quick country/flight starter |
| FS-04/05/06 | P1 | Deterministic paste, TV-264/dictation, BCBP spike |
| FS-07/08 | P2 | Share/multi-file/PDF/screenshots, mailbox review |
| FS-09 | P1 | One post-reveal insight, scoped grid |
| FS-10 | P2 | Guest migration after identity review |

Tests: file-ready 100/5000 rows, mixed review, duplicate, non-own passenger, future/cancelled/diverted, partial date/unknown airport, unsupported file, malformed code, denied permission, AI timeout, auth cancel, offline/partial commit, zero unlocks, returning user; shared acceptance. Moderated EN/PL measure first confirmed fact and first personal meaningful discovery separately from demo; include real review/auth time. No claim of 90s SLA.
