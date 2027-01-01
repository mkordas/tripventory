# Founder editorial layer (TV-1300)

**Status:** accepted in the founder brief of 2026-12-31. Owner decision: [OD-68](OWNER_DECISIONS.md#founder-editorial-layer-2026-12-31).

## Decision

Tripventory already publishes one editorial score for attractions and airports. That score is Michał Kordas's rating.
This change names its author. It does not add a second rating.

Everything else the founder publishes (texts, labels, checked facts, journeys, collections, stories) is a separate
editorial layer. It links to canonical places and never stores a score.

## Single score

The value flows through the existing path, unchanged:

1. `docs/research/top-1000/RATING_GUIDE.md` and the repository review tools.
2. `catalogue/approved-sight-score-seeds.tsv` with its shards and `catalogue/approved-airport-score-seeds.tsv`.
3. `ApprovedSightScoreSeedRunner` and the airport runner, which fill `sight_score` and the airport equivalent.
4. `current_sight_score`, `JdbcPublishedSightScores` and `JdbcPublishedAirportScores`.
5. `PublishedSightScore` in `:shared`, then `SightScoreBadge` and `SightScoreProfile`, or `PublicPlaceScore` in public HTML.

| Surface | Authorship |
|---|---|
| Entity card | Byline under the title and its score, once |
| Airport passport and ranking detail | Byline inside `SightScoreProfile`, once |
| Exported score card | Byline printed on the image |
| Public place and airport HTML | Byline inside the score block, linked to `/methodology#author`. Every score is resolved from the same seeds and identities as in the application |
| Lists, search, map previews, rankings | Number only. The entity card opened from them carries the byline |
| Unreviewed candidate preview | No byline, because the score is not published |

Rules:

- No founder table, DTO or endpoint has a score, rank or rating column. `FounderEditorialIntegrationTest` checks the schema.
- The byline describes authorship, never a visit. The author sheet says so.
- A place without a score shows the existing unknown state and no byline.
- Founder Studio shows the score read-only with the canonical key and links to the rating guide.
- Users' entries, external scores, difficulty, rank and derived metrics carry no byline.

## Reuse matrix

| Capability | Existing owner | Extension | Test |
|---|---|---|---|
| Score | `SightScoreProfile`, `PublicPlaceScore` | Optional byline | `FounderScreensJvmTest`, `FounderEditorialIntegrationTest` |
| Founder identity | `MotionProductOwnerAuthorizer` (OD-20) | `FounderAccess` needs one bound account | same integration test |
| Visits, countries, airports | `UserFootprintService` | Read only | same integration test |
| Save a place | `ExploreService.mutate` | Loop over one collection | same integration test |
| Places and names | `geo_entity`, `UserFootprintRepository` | References only | same integration test |
| Cover maps, route maps, artwork | `WorldMapData`, `EarthHorizonArt`, `CollectionArtwork`, `PublicWorldMapGeometry` | `FounderAtlas`, `FounderHtml.atlas` | `FounderScreensJvmTest`, `FounderEditorialIntegrationTest` |
| Public HTML, sitemap, JSON-LD | `publicweb` | `FounderHtml`, one sitemap shard | `PublicWebPlatformTest` |
| Routes and back stack | `AppRoute`, `StoryFocusedHost` | `AppRoute.Founder` | `FounderRouteTest` |
| Local drafts | `OfflineReadCache` | One inventoried key | `FounderScreensJvmTest` |
| Export and erasure | `PersonalArchiveService` | `travelPlans`, founder tables | `AccountArchiveAndErasureIntegrationTest` |
| Dates | `StepDateField`, `StepMonthField` | None | `FounderScreensJvmTest` |

## Content lifecycle

A text is saved as `DRAFT`, then `APPROVED`, then published as the live edition. Each step is a separate request with the
expected row version. Editing a live text creates a new draft and leaves the live one in place. Withdrawal hides the live
text at once. A release day can be set after approval. Journeys need a completion day in the past.

English and Polish are separate texts. A translation records which live revision it translates, and the Studio marks it
when that revision changes. If a reader's language has no text, the other one is shown with its language named.

Claims about being somewhere (`BEEN_THERE`, `TRAIL_TESTED`, first-hand fields and similar) are published only while the
founder's own history proves the visit. This is checked on write and again on every public read, so a deleted visit
removes the claim. Dates are public only as a month the founder chose.

A checked fact stores its source, check day and expiry day. Expired and revoked facts are not served.

## Privacy

- Public DTOs are separate types. They contain no account IDs, draft texts, visit IDs, exact dates or coordinates.
- Public counts are off until the founder releases each one.
- Logs and the audit table hold IDs and action names, never text.
- Comparison runs on the viewer's request, is `private, no-store` and is stored nowhere. The third group is called "Only on
  Michał's map" and the page states that a missing place may be private.
- Copied plans belong to the copier. They hold places and days, and stay unchanged when the journey is edited or withdrawn.
- Founder texts are not cached on the device, so a withdrawal takes effect on the next read.

## Failure and rollback

`TRIPVENTORY_FOUNDER_ENABLED=false` hides all founder content and the Studio. Scores, their byline and copied plans stay.
Without exactly one configured account nothing is public and the Studio is closed.
`V1300__founder_editorial.sql` only adds tables. An older backend ignores them.

## Rejected options

- A founder rating next to the Tripventory score: two numbers would contradict each other.
- Editing scores in the Studio: the repository workflow keeps evidence and review.
- A founder flag on `app_user`, or access by email or name: both can be gained by accident.
- Derived visit labels stored permanently: they would outlive a deleted visit.
- A generic page builder: the fixed field list keeps texts short and translatable.

## Relation to OD-34

OD-34 postpones opt-in public profiles and leaderboards for travellers. That stays. `/michal` is one editorial page for
one configured account. It gives no other account a public profile.
