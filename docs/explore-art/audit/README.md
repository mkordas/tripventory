# Individual offline brief audit (TV-812)

Audited brief revision: `951b73f385dc5a4f147bac946ff28b37202ebf68`.

**Scope: 1,480 unique canonical place briefs across all 40 shards.** This is a per-row catalogue consistency and lexical evidence audit, not a visual or independent factual review. No READY attestations were created.

| Check | Result |
|---|---:|
| Canonical identity, pinned shard and applicable WHC reference match | 1480 / 1480 |
| Candidate count, uniqueness, signature membership, composition and draft field checks | 1480 / 1480 |
| Serial-property component absent | 278 |
| Serial-property component proposed, not verified | 209 |
| At least one shared meaningful token for every feature | 60 |
| Shared tokens for some but not all features | 995 |
| No shared meaningful feature tokens | 425 |
| No comparison candidate | 98 |
| Invalid/self comparison keys | 0 |
| Independent visual and rights verification | 0 / 1480 |

A shared token is not corroboration of a visual claim; zero overlap does not establish that a feature is wrong. One place has no pinned descriptive text. The component count comes from the current UNESCO sites TSV, not historical prose totals.

## Method
For each row, compared subject with canonical English names, shard with assignments, and applicable UNESCO ID with the alias ledger, sites, pinned WHC metadata and reference URL. Checked the DRAFT schema and candidate features. Compared lowercased, accent-normalized feature terms (simple plural stripping and common-word exclusion) with curated and/or pinned WHC descriptive text. Checked that referenced comparison keys exist and are not self-references; no visual peer quality is implied. Reports contain each feature's shared terms by ordinal, including zero-overlap markers. All entries remain KEEP_DRAFT.

## Reports
- [01-curated-natural.tsv](01-curated-natural.tsv)
- [02-natural-cultural.tsv](02-natural-cultural.tsv)
- [03-cultural.tsv](03-cultural.tsv)
- [04-cultural.tsv](04-cultural.tsv)

## Required next gate
Select specific licensed visual references, verify each candidate feature and representative component against them, replace heuristic look-alikes with genuine peers, obtain independent review, then generate the evidence JSON and promote to READY. No inferred or fabricated attestations.
