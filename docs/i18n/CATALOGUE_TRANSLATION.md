# Catalogue translation

Use the existing TV-1079 seven-locale property packs for every feature. Keep the approved source and per-language state in Git. Google Cloud Translation Advanced v3 generates missing public text at build preparation time. The app, normal builds and CI never need credentials, a remote cache or a Google request.

## Choose the workflow by content

- **Small and simple:** Around 20 source keys is a guide, not a cutoff. Translate labels, buttons, hints and short standalone captions into all seven locales with the feature. Use existing UI resources or catalogue_i18n.py --plan and --apply for catalogue pairs (AGENT for agent-authored text). No Google policy, token or fetch is needed. Keep normal review and locale checks.
- **Bulk:** Use the cached workflow below for large repeated descriptions. A shard of 20 out of 500 place descriptions is still part of the 500. Never split the catalogue to translate it with model tokens.
- **Mixed:** For 18 filter labels and 300 attraction descriptions, finish the 18 labels in all locales now. Author the descriptions once in EN, optionally add PL, and route only the description prefixes to Google. Keep protected or sensitive copy under its existing review rules.

## Boundaries

For bulk copy, write one concise English description per item. A feature can also author PL or other selected languages. Use this for attraction descriptions, public score explanations, airport amenities and low-traffic facts. Use structured values and existing localized labels for months, hours, prices and modifier codes. Preserve established local place names, user-facing UI strings, legal and safety copy, creative names and human edits under their existing editorial rules. Never send personal or trip data, imports, internal notes, citations or unlicensed text. A prefix is a public-data allowlist, not a way to sanitize inputs.

For ratings, maintain one stable key per subject, identity and field. A score-only change costs zero. An editor writes a publishable explanation once in English. Never pass a research TSV, raw calibration note, score vector or source URL to Google. The registered public-rationale-i18n root accepts shards with up to 1,200 characters per translation. TV-1164 connects approved explanations to the existing profile. TV-1163 covers shared offline presentation.

## English-only requests

For registered catalogues with a reviewed translation policy, add only the approved public English descriptions to `docs/i18n/requests/<registered directory name>/<shard>/en.properties`. Omit the shard for flat packs. Use stable keys within the unit’s approved prefixes. A new unit needs a policy once, as described below. Keep protected text out of the queue, and editorial translations too except as described next.


When a unit’s policy lists `pl` as editorial, put the Polish copy in `pl.properties` beside the queued `en.properties`, with the same keys. The publisher records it as editorial text and translates only the remaining locales. Until publication, the application reads attraction guide copy from `catalogue/experience-editorial/`, and other languages fall back to English.
Airport highlights use `docs/i18n/requests/airport-knowledge-i18n/<shard>/facts.tsv` instead. Use the header `iata`, `fact`, `en`, `source`, `verified_on` separated by tabs. Use an airport already present in the shard, ARCHITECTURE or SIGNATURE_AMENITY, a concise public description, the official HTTPS source and the verification date (YYYY-MM-DD). The publisher generates the localized key and the matching five-column fact. Only the description goes to Google.

Run `python3 scripts/i18n/publish_requests.py` to validate and estimate unique characters offline. Review each source and the plan before merging. Leave shipped packs unchanged. A missing policy, stale manual value or unknown destination needs editorial review. The translator never guesses approval or replaces a manual translation.

### Release setup

The release workflow listens for merged requests and policy changes on main. It also supports manual dispatch on main. PR checks run only the offline tests. On a dedicated protected release machine the same operation is `python3 scripts/i18n/publish_requests.py --publish MAX_CHARS` with the project and temporary token described below.

1. Restrict the catalogue-publisher environment and Google workload identity to this release workflow on protected main. Configure GCP_WORKLOAD_IDENTITY_PROVIDER, CATALOGUE_SERVICE_ACCOUNT and GOOGLE_CLOUD_PROJECT for a dedicated identity with Translation access and object access only to its private cache prefix. Set CATALOGUE_CACHE_PREFIX to a private gs://bucket/prefix without a trailing slash. Seed catalogue.sqlite3 there once from the publisher’s existing protected database, preserving spend. Never start a second ledger for the same project.
2. Set a reviewed positive CATALOGUE_MAX_CHARS budget in the environment. Store CATALOGUE_PR_TOKEN as an environment secret for a dedicated bot restricted to branch writes and draft PR creation in this repository. Protect main from bot writes. Before enabling publication, dispatch `gh workflow run catalogue-publisher.yml --ref main -f check_only=true`. This checks federation, the database schema, the offline plan and a temporary storage probe. It does not test the translation API or PR token. After checking the plan and budget, enable the repository variable CATALOGUE_PUBLISHER_ENABLED=true. For existing requests dispatch again with `-f check_only=false`.
3. On a cache miss the publisher requests only the missing translations. While attribution review is pending it retains cached results and the request. Once the surface is approved, merging the policy change triggers publication from cache. A draft PR contains the complete locale files, provenance, source fact changes and removal of fulfilled requests together. Review samples and normal checks before merging. After a failure inspect the cause and budget before manual dispatch. A missing database or interrupted upload leaves a lock at the cache prefix. Verify the owning run has stopped and reconcile actual usage and reservations before clearing that lock. Never delete or reset the ledger to retry.

## Per-feature setup

Register a flat directory or sharded root and field cap in [catalogues.tsv](../../scripts/i18n/catalogues.tsv). In each participating directory alongside en.properties, put the following in translation-policy.json.

```json
{
  "context": "place-detail",
  "editorial": ["en", "pl"],
  "public_prefixes": ["place.description.", "place.explanation."],
  "attribution_ready": false
}
```

With this policy, EN and PL are editorial. DE, ES, FR, IT and PT are automatic. Set editorial to ["en"] to automate all six. Share context only for interchangeable wording. Change context when semantics change. The default without a policy is zero external access. Explicitly review the prefix list and every source before a fetch. Reserve keys with placeholders or markup for editors. Imported, legacy and human values never get overwritten by the Google adapter. When EN changes, reconfirm any stale editorial translations against the new digest.

1. Edit en.properties. Use the existing plan to obtain the source hashes. Supply only editorial pairs to the existing apply command. Its TSV header is key, locale, value, method, source_sha256 separated by tabs. Use HUMAN for reviewed copy and AGENT only for explicitly selected editorial work. Use this route for manual corrections to automatic output too.
2. Run the offline Google plan. Resolve review rows, inspect the unique misses and count characters. The cache defaults to ~/.cache/tripventory/catalogue.sqlite3. For a persistent release workspace, pass the same protected --cache path to each command. No credential belongs in this database.
3. Only an authorized publisher runs fetch with Cloud Translation enabled, a valid GOOGLE_CLOUD_PROJECT and short-lived GOOGLE_OAUTH_ACCESS_TOKEN supplied securely outside the repo. Use a protected release machine, never PR-controlled code with credentials. Inspect the plan before setting a positive per-run limit. A missing credential leaves work pending. Do not switch to model translations.
4. After the target surface passes attribution review set attribution_ready to true. Apply offline, run checks, inspect the diff and commit properties, policy and the state parts together. Apply refuses missing, stale or invalid results and validates a staged unit before copying. Review the [language sample](../product/TRAVEL_INTELLIGENCE.md#localized-catalogue-text). No machine content is enabled on existing surfaces by this change.

```bash
python3 scripts/i18n/catalogue_i18n.py --plan "$UNIT"
python3 scripts/i18n/catalogue_i18n.py --apply "$UNIT" "$EDITORIAL_TSV"
python3 scripts/i18n/google_catalogue.py plan "$UNIT"
# Publisher only, example budget for this unit
python3 scripts/i18n/google_catalogue.py fetch "$UNIT" --max-chars 12000
python3 scripts/i18n/google_catalogue.py apply "$UNIT"
python3 scripts/i18n/catalogue_i18n.py --check "$UNIT"
python3 -m unittest discover -s scripts/tests -p 'test_catalogue_i18n*.py'
```

## Retention and quotas

SQLite stores the translated value under a hash of the engine, shared context, target locale and exact English digest. Tracked GOOGLE rows include the target digest and cache identity. They refill a cold cache on reading the unit. Different machines can reuse committed outputs, even without the publisher database. Historical entries have no automatic expiry. To withdraw content, remove it from source and published packs, delete affected cache records by cache_id and address backups under the applicable retention policy. Preserve the spend ledger.

Use one persistent database per publishing environment. Google [pricing](https://cloud.google.com/translate/pricing) lists the first 500,000 NMT characters per month as a credit. The tool reserves characters before each batch per project and UTC month, including failed attempts. It never retries automatically. A failed run can resume with successful batches cached. The local ceiling cannot see other clients, other projects sharing credits, deleted databases or billing adjustments. Check remaining credit and provider quotas before fetching. Never assume a zero invoice from a local estimate.

## Google output and publication

Reviewed 2026-12-21 against the standard [Google Cloud terms](https://cloud.google.com/terms) (Customer Data definition and §5.1) and [service-specific terms](https://cloud.google.com/terms/service-terms) (Cloud Translation API). Customer Data includes data derived through GCP. The Cloud Translation clause requires markup and attribution. These provisions specify no client cache expiry. This supports retaining our own catalogue translations under the reviewed terms. Account-specific agreements and source licences still govern. Google's [processing FAQ](https://cloud.google.com/translate/data-usage) describes provider handling, separate from customer storage.

For each GOOGLE result follow [attribution requirements](https://cloud.google.com/translate/attribution). Include the official unmodified powered-by-Google-Translate badge adjacent to results, linked to Google Translate on web. Disclose the service and link to Cloud Translation in the application description and help. For indexable unaltered web output follow [markup requirements](https://cloud.google.com/translate/markup), e.g. lang="de-x-mtfrom-en". Keep provenance through offline snapshots, cache invalidation and locale fallback. A policy flag records review and cannot render a badge. Do not enable a unit without verifying every consumer. Never relabel Google output to bypass these rules.
