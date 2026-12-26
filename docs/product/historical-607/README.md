# Historical places and experiences · TV-607

**Proposal for TV-610.** A visit can put someone at Notre-Dame during its reopening week. A visit to the Sydney Opera House cannot tell us whether they attended a concert. These are separate one-shot trophies under [OD-28, OD-45 and OD-05](../../architecture/OWNER_DECISIONS.md). No runtime change or publication. TV-613 may expose only explicitly approved editions after rights review.

## Decision sheet

[Edition manifest](editions.tsv) · version 1 · reviewed 2026-12-26. Each row has one qualifying criterion, so progress is 0/1 or 1/1 independently. No pair bonus, series total, per-day points or repeat awards. Dates include both endpoints in the named IANA zone.

| Edition | What qualifies | Proposed trophy bonus | Reason |
|---|---|---|---|
| HP-PAR-2024-01 (P) | One direct visit to Notre-Dame de Paris on a local date in the eight-day reopening octave | UNCOMMON · 50 TP | A short, fixed window at one site. No service, interior access or religious participation required or inferred. |
| HX-SYD-2024-01 (S) | One separate personal confirmation of attending a Vivid LIVE 2024 music performance inside Sydney Opera House during the 23-day festival | RARE · 125 TP | Requires participation in the named programme in addition to the time and venue constraints. No attendance-rate estimate. |

TV-610 should accept or reject each row by edition and trophy key together with its dates, evidence, labels, bonus, overlap and withdrawal rules below. A decision about one leaves the other gated. Freeze those fields for an approved edition. A material correction needs a replacement edition and renewed review. Keep the same lifetime key for an equivalent award, retire the predecessor from evaluation and recompute once. Never migrate an attestation to a changed meaning. Require fresh confirmation. An unrelated future event needs its own approval and collision review.

### Proposed titles

| Locale | P | S |
|---|---|---|
| en | Notre-Dame’s reopening week | Live in Sydney · 2024 |
| pl | Tydzień ponownego otwarcia Notre-Dame | Na żywo w Sydney · 2024 |
| de | Die Woche der Wiedereröffnung von Notre-Dame | Live in Sydney · 2024 |
| es | La semana de la reapertura de Notre-Dame | En directo en Sídney · 2024 |
| fr | La semaine de réouverture de Notre-Dame | En concert à Sydney · 2024 |
| it | La settimana della riapertura di Notre-Dame | Dal vivo a Sydney · 2024 |
| pt | A semana de reabertura de Notre-Dame | Ao vivo em Sydney · 2024 |

Only the manifest’s English descriptions are staged for eventual catalogue translation. Keep source notes, adjudication and personal evidence out of translation requests. No native review or permission to publish is claimed.

## Evidence and collisions

1. **Resolve the attraction once.** Check [World Icons](../../../backend/src/main/resources/catalogue/sets/world-icons-250.tsv) and the [reviewed UNESCO links](../../../backend/src/main/resources/catalogue/sets/unesco-curated-map.tsv). P is the curated Paris cathedral in France, never the wider banks of the Seine. S is Australian property 166, using its linked curated UUID. Both UUIDs follow `CuratedSightCatalogLoader`’s raw MD5 bytes of UTF-8 `TRIPVENTORY_SIGHT:<slug>` formatted as a UUID. Resolve through the existing canonical mapping and withhold on a missing, conflicting or split identity. Never mint an ID from this proposal.
2. **Use a single effective fact per match.** Select the account’s live, completed evidence after corrections and overrides, with source ID and `because`. Reject planned, deleted, revoked, disputed, inferred, staged, proximity-only and other-account evidence. A city, airport, country, related sight or broad trip window supplies neither criterion. Keep evidence private under the existing scope, default ONLY_ME. Never collect tickets, attendee lists or beliefs.
3. **Require a known local day.** Accept an explicit exact calendar day at the site, or a verified occurrence instant converted to the site zone with consistent provenance. Use the date of the visit or attended performance, never booking, entry creation, upload or confirmation time. Keep date-only facts date-only. Withhold on missing or inconsistent zone/time evidence for an instant, unknown day, month, year, any range (even wholly contained), uncertain window or conflicting dates. Never round a partial date or borrow a date from another fact.
4. **P requires direct visit provenance.** Require the canonical footprint’s `DIRECT_VISIT` and check source precision. `JdbcUserFootprintRepository` projects a start day and quarter flag into `DirectVisitFact`. Those alone cannot establish `EXACT_DAY`. TV-613 must retain or consult the original precision online and offline. A direct exterior visit counts. The calendar defines the period, without suggesting that doors were open all day.
5. **S requires a separate confirmation for this edition.** `CONFIRM_VIVID_LIVE_2024` is a proposed private Tier D confirmation tied to S, its parent and the exact local performance day. The person must affirm actual in-person attendance at that programme inside the building. A ticket, cancelled show, stream, outside projection, other venue or unrelated performance fails. The dates bound a festival, without asserting a show on every day. No additional visit required. Never infer confirmation from a visit or create a synthetic visit, general feat or entity credit from this trophy.
6. **Keep one award per account and trophy key.** Deduplicate across evidence IDs, aliases, retries, devices and edition replacements. Retain all independent supporting facts. The [existing checklist](../../../backend/src/main/resources/catalogue/attraction-achievements-i18n/en.properties) has no Paris cathedral criterion. Sydney’s `performance` is generic, and `vivid-sydney` (including its [successor mapping](../../../backend/src/main/resources/catalogue/attraction-achievement-successors.tsv)) concerns the illuminated sails. Even together they cannot establish S. Leave those confirmations and their existing treatment alone. No extra bonus for matching them, no second historical award for the same event through a generic or renamed key. Withhold a competing equivalent proposal until TV-610 selects one key. P and S can both qualify. Existing entity TP, UNESCO facets, World Icons membership and independently earned set awards stay unchanged.
7. **Recompute at read time.** On correction, undo, soft deletion or source withdrawal, remove only invalid support. Revoke the trophy and its entire bonus when the last support disappears. Restoring valid support quietly restores one bonus without replaying the reveal. Reconcile online and offline against the same effective revision. Stale sync cannot resurrect a withdrawn fact. No award ledger or evidence retention beyond existing deletion rules.

## Source register

All records below were checked on **2026-12-26**. URLs are internal bibliographic references. Use original factual summaries only. No source text, imagery, recordings, logos, programme database or third-party licence is offered for reuse.

| ID | Checked record | Finding and limits |
|---|---|---|
| P1 | `https://www.notredamedeparis.fr/en/reopening-ceremonies/` | Cathedral programme distinguishes the 7 December 2024 reopening service and 8 December first Mass from the 8–15 December octave. Accreditation for the ceremonies does not establish public access. |
| P2 | `https://www.paris.fr/pages/cinq-ans-apres-notre-dame-de-paris-s-apprete-a-rouvrir-ses-portes-29209` | City of Paris independently identifies the same octave, first public visits from 17:30 on 8 December, special hours through the 15th and normal hours from the 16th. |
| P3 | `https://eglise.catholique.fr/notre-dame-de-paris-de-lincendie-a-la-reouverture-nos-dossiers-pour-suivre-cinq-ans-de-renaissance/reouverture-de-notre-dame-de-paris-en-decembre-2024/` | French bishops’ conference distinguishes octave hours through 15 December from the wider celebrations through 8 June 2025. Neither the 7 December service nor the later season extends P. |
| PR | `https://www.notredamedeparis.fr/mentions-legales-politique-confidentialite/` | Cathedral reserves reproduction rights, restricts substantial extraction and requires authorization for links. Keep references internal, with no public links or copied material. |
| S1 | `https://whc.unesco.org/en/list/166/` | UNESCO identifies the exact Sydney Opera House property. Use only its stable identifier and existing canonical identity. |
| S2 | `https://www.sydneyoperahouse.com/vivid-live/past-festival-lineups` | Venue’s archived **2024** entry gives 24 May–15 June for Vivid LIVE and names the music programme. The adjacent 23 May–14 June dates belong to another edition. |
| S3 | `https://www.destinationnsw.com.au/newsroom/vivid-sydney-2024-program-unveiled` | Destination NSW separately gives 24 May–15 June for the wider 2024 festival. Citywide attendance alone fails S. |
| S4 | `https://media.destinationnsw.com.au/media-releases/lights-out-vivid-sydney-2024` | Festival organizer’s 15 June closing report confirms 23 days and live performances at the Opera House. Separate from the venue, but a partner in the festival. No inference about individual shows or attendees. |
| S5 | `https://www.theguardian.com/culture/article/2024/may/27/air-at-sydney-opera-house-review-space-age-pop-as-exquisite-as-its-venue` | Independent review confirms an indoor festival performance by Air in the Concert Hall. |
| S6 | `https://www.abc.net.au/listen/programs/doublej-lunch/air-on-lunch/103886064` | ABC preview anticipated three Air shows. |
| S7 | `https://www.abc.net.au/news/2024-05-31/air-moon-safari-tour-25-years-album-interview-making-of/103907476` | ABC retrospective confirms two nights at Vivid LIVE. Nights and scheduled shows are different measures. Neither establishes the total number performed, which S does not require. |
| SR1 | `https://www.sydneyoperahouse.com/brand-use-requests` | The venue includes its name and likeness in brand restrictions and requires permission for commercial brand use. |
| SR2 | `https://www.vividsydney.com/terms-of-use` | Festival site content is restricted to personal non-commercial use absent prior written consent. No promotional assets or site copy proposed. |
| L1 | `https://www.parliament.uk/about/living-heritage/building/palace/big-ben/news/big-ben-is-back/` | Parliament reports four days of tests before 13 November 2022 and the return to service. Tower visits were expected in 2023. |
| L2 | `https://www.bbc.com/news/uk-politics-63600579` | BBC preview on 12 November corroborates planned Remembrance Sunday strikes. It cannot verify the exact first regular strike. |
| L3 | `https://whc.unesco.org/en/list/426/` | UNESCO 426 includes the Palace of Westminster, Abbey and Saint Margaret’s Church in London. Its footprint cannot establish hearing a specific bell. |

**Withheld lead L.** The UK catalogue alias `big-ben` maps to `unesco:426` (curated UUID `25d23a94-cd65-21f0-b1c2-c9a8686304d9`). A property visit, test chime or existing New Year’s Eve confirmation cannot prove hearing the return to regular service. No reliable listening interval or qualifying specific confirmation. No edition, score or substitute tower entity.

**Coverage and rights.** TV-607 names two rule types and no exhaustive world list. Three leads checked, two proposed, one withheld. Both proposed rows have all 15 manifest fields, independent checks of calendar bounds, and 14/14 titles across the seven locales. No disputed interval remains for the proposed criteria. Show counts, daily operation, actual individual admission and worldwide coverage are unknown and unused. Before any release, review the final wording, names and intended use against then-current rights. Obtain any necessary permissions or keep the affected edition unpublished. No third-party clearance, owner approval or active award is implied.

## Rule fixtures for TV-610 review and TV-613 tests

Synthetic cases, each starting empty unless a sequence is shown. P and S denote qualifying evidence of the specified kind at the correct entity. Dates are local in 2024 unless marked UTC. Totals include only these proposed bonuses. Every row adds zero entity TP through the trophy rule.

| Case | Input or sequence | Expected active historical bonus |
|---|---|---|
| P boundaries | P on Dec 7, 8, 15, 16 separately | 0, 50, 50, 0 |
| Paris midnight | P at Dec 7 22:59Z then 23:00Z, evaluated separately | 0, 50 (UTC+1) |
| S boundaries | S on May 23, 24, Jun 15, 16 separately | 0, 125, 125, 0 |
| Sydney midnight | S on Jun 15 at 13:59Z then 14:00Z, evaluated separately | 125, 0 (UTC+10) |
| Precision | P with December only, year only, unknown, Dec 8–9 range, or Dec 7–8 window | 0 each, even if the projected start looks valid |
| Ambiguity | Conflicting day and instant, unresolved UUID, or explicit dispute of sole fact | 0 each |
| Wrong scope | Dec 9 Paris city visit, related Louvre visit, propagated country credit, or staged cathedral candidate | 0 each |
| No inference | May 25 Sydney visit plus dated generic performance and sails confirmations | 0 |
| Wrong experience | Outside light show, livestream, cancelled performance ticket, or Vivid music at another venue | 0 each |
| No date borrowing | Undated S confirmation plus May 25 visit | 0 |
| Independent evidence | May 25 S alone, then add generic feat and visit, then remove visit | 125 → 125 → 125 |
| Duplicate | Replay S under UNESCO and curated aliases, then retry offline | 125 throughout, one key |
| Correction | P on Dec 9 and Dec 10, move Dec 9 to Dec 7, soft-delete Dec 10, restore it | 50 → 50 → 0 → 50 quietly |
| Undo and sync | S on Jun 1, revoke, receive stale confirmation, restore current valid confirmation | 125 → 0 → 0 → 125 quietly |
| Both | P on Dec 12 and S on May 25, then correct S to Jun 16 | 175 → 50 |
| Replacement | Same qualifying P under an approved equivalent replacement, then withdraw its only source | 50 once → 0 |
| Privacy | Another account’s valid S or a deleted account’s former fact | 0, no evidence disclosure |
| Withheld | Visit to property 426 on 13 November 2022 | 0 |
