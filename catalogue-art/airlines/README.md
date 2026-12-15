# Offline airline catalogue and artwork

One primary format per approved passenger mark (exact vector when supported, otherwise native-density PNG). The same primary artwork serves offline and web: no online logo requests, recoloring, synthetic marks or extra app dependencies. Only flight-detail identification is within the approved scope; exports/advertising are not.

## Authority and provenance

- Pinned Soaring Symbols inventory: commit `3aba8178fd7da444dd0652a852655c4373efbd0b`, `soaring-catalogue.tsv`; the MIT notice covers metadata, not marks. [Upstream disclaimer](https://soaringsymbols.org/disclaimer).
- `airline-mark-approvals.tsv`, `airline-extra-approvals.tsv` and `airline-pilot-approvals.tsv` retain exact source and approval evidence; [owner approval](https://github.com/mkordas/tripventory/pull/239#issuecomment-7716798103) is not a third-party licence. Supplemental notices ship in the app. Preserve source hashes, date bounds and credit; no automatic approval.
- `polish-market.tsv`, `remote-island-carriers.tsv`, `airline-recent-history.tsv` and `coverage-follow-up.tsv` document passenger coverage, source candidates and missing artwork. Name-only fallback is intentional. Keep historic/non-passenger identities but do not ship independent freight/private artwork.
- `backend-operator-facts.tsv` contains independently curated operational facts; `backend-operator-sources.tsv` references exact reviewed records in the market/history registries. The backend seed is generated, not independently edited. Never infer first/last scheduled service or country from a logo provider's founding/branding dates. Historical ICAO reuse is keyed by (icao, active_from).
- Archive holds previously approved derivatives needed for reproducible hash and contrast validation, not extra application assets. The original seven pilot vectors remain developer evidence only.

## Generated runtime resources

| Projection | Content |
|---|---|
| `airline-reference.tsv` | identity, codes, date bounds, mark ID, exact reviewed artwork interval and compact references to identical legacy labels/market rows |
| `airline-name-exceptions.tsv` | differing legacy names, additional market operators/group aliases, precise recent history |
| `airline-artwork.tsv` | one row per installed mark: primary format, crop, matte, shape, badge geometry |
| `backend/.../airlines.tsv` | independently reviewed operating facts plus exact shared source facts; full provenance |

The pinned inventory and approval ledgers are the authority for identities and display rights; no separately maintained identity/raster copies. Developer-side ink, tone and quality indices retain exact measurements and verification hashes. No archive hashes or obsolete renderer load in clients. `airline-badge-overrides.tsv` is the sole reviewed source for per-mark sizing and matte overrides. The Python density guard and Kotlin UI use the same projected geometry. Changes to source art must remove/requalify stale overrides.

Exact ICAO and dated IATA resolve carriers; ambiguous reused codes never arbitrarily select a mark. [Wizz Malta](https://www.transport.gov.mt/news/wizz-air-malta-receives-air-operator-s-certificate-and-operating-licence-5877) uses the separately dated group alias; [Hawaiian/Alaska](https://news.alaskaair.com/company/alaska-airlines-and-hawaiian-airlines-reach-major-integration-milestone-a-single-operating-certificate/) designator cutovers and known brand epochs remain gated. See [SEC investor update](https://www.sec.gov/Archives/edgar/data/766421/000076642126000015/alksupplemental1q26.htm) for marketing cutover. No historical livery reconstruction is implied.

## Regeneration and checks

1. Check out the pinned upstream separately; `python3 scripts/import-airline-brand-icons.py /path/to/soaring-symbols --check-catalogue` and `--check` verify immutable inventory and pilot evidence.
2. `python3 scripts/prepare-airline-brand-rasters.py --preview-all /path/to/soaring-symbols` renders all pinned marks to ignored build output for developer review. `--prepare-approved` produces exact approved base derivatives for explicit promotion; never distribute unapproved preview output. Existing local preview Gradle option remains developer-only.
3. `scripts/import-polish-airline-marks.py` / `scripts/import-airline-extra-marks.py` are explicit source qualification tools, not runtime network clients. Update reviewed source, derived indices and selected primary files together. Run `python3 scripts/prepare-airline-reference.py` and `python3 scripts/prepare-airline-quality.py --project-runtime` after the evidence indices are complete.
4. Run `python3 scripts/prepare-airline-brand-rasters.py --check-release` and `python3 scripts/prepare-airline-quality.py --check --checkout /path/to/soaring-symbols`. Checks verify exact source/output hashes, no runtime/archive overlap, one primary format per mark, generated projections, density and the 3 MiB primary-art budget. One source-native 249px airport asset is explicitly limited; no artificial upsampling.
5. Inspect current actual UI at 1×/3×, 200% font, native targets and independent review before readiness. Previous screenshots are not evidence for a new rendering change.

Historical qualification runs and source decisions are retained in the approval ledgers, Git history and [PR #239](https://github.com/mkordas/tripventory/pull/239).

Batik Air Malaysia (OD/MXD): official transparent 632×173 PNG from the carrier login/CDN; exact source hash and URL in supplemental approval ledger. The airport Narita 2022-11-28 press release corroborates the logo; the existing validity interval is not broadened. Replaced the patterned airport JPEG with one primary PNG.
