# Work dates, projection v1

The application reads a single country TSV and official.tsv. The server packages those exact resources at build time. The key before the first tab is a holidays library identifier. Subdivision rows already contain national dates. Never union a country and region or infer the country of work from an airport. Each line contains a key, year, status and comma-separated MMDD values. Suffix p denotes a projected nominal date, o observed only, n nominal only (excluded from the observed set), m differing nominal/observed descriptions. An absent year does not imply a work-free year.

## Reproduce or roll forward

Use Python 3.12 with holidays==0.111 (MIT, bundled LICENSE-holidays.txt). Run from the repository root.

```sh
python3 scripts/deals/holidays/generate.py --first 2027
python3 scripts/deals/holidays/test_projection.py
```

With no year argument the generator uses the current year, includes nine more years and adds a year on each side. Review diffs in a clean worktree before passing --write. Verify upstream updates, licensing, omitted series and new warnings. Refuse a loss of populated overlapping years. Official entries have their own reviewed input. Use replace only for an entire published year and add for a single local exception. Run the tests again, inspect git diff and ship the resource and manifest together. Revert the corresponding data commit and rebuild both clients and server to roll back. Generation does not write user decisions. No auto-publication or online lookups.

## Coverage and sources checked 2027-01-01

coverage.json records SHA-256 per shard and per-series counts for 2026–2037. The ten central years contain 98,518 projected candidates across 246 provider codes and 702 series. No entries for BV, HM, IO, UA. LK has no data after 2027. See 37 warning-bearing series including India's horizon ending in 2035. No private market aggregates were used.

* [UK government](https://www.gov.uk/bank-holidays.json), Open Government Licence v3, dates only. Separate ENG/WLS, SCT and NIR replacements for 2026–2029. 27–28 December 2027 are substitutes. An employer may require work.
* [Spanish BOE](https://www.boe.es/buscar/doc.php?id=BOE-A-2026-21254), official publication, Canary decree 115/2026, first footnote. Eight additive island dates for 2027 only. No nationwide application.
* [Bavaria](https://www.statistik.bayern.de/statistik/gebiet_bevoelkerung/zensus/himmelfahrt/) has local Assumption rules. Do not mark the entire state. Municipal verification and Augsburg remain open.
* [Poland](https://isap.sejm.gov.pl/isap.nsf/download.xsp/WDU20250000296/O/D20250296.pdf), [US](https://www.opm.gov/policy-data-oversight/pay-leave/federal-holidays/), [Portugal](https://diariodarepublica.pt/dr/legislacao-consolidada/lei/2009-34546475-46746675) remain projections. The Polish document did not download, US responded 403 and Portugal returned an application shell. Source-specific confirmations, employer substitutions, voluntary and local observances require independent checks. Never auto-assign compensation for 1 May 2027 in Poland or US federal observance to private employees.
