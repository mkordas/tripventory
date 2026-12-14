# Flight airline brand icons

Scope: carrier identification on the private flight-detail page only. No exports, advertising, external image URLs, new dependencies or airline/flight identity changes.

The curated source is [Soaring Symbols](https://github.com/soaring-symbols/soaring-symbols/tree/3aba8178fd7da444dd0652a852655c4373efbd0b), pinned to an immutable commit. Its [disclaimer](https://soaringsymbols.org/disclaimer) explicitly excludes marks from the MIT licence. Each candidate has independent Commons copyright-status evidence in `soaring-symbols.tsv` (PD-textlogo for the corresponding logo). These references are not a blanket grant, do not settle trademark rights or worldwide originality thresholds, and do not certify every upstream vector. The marks remain their owners' and are displayed solely beside their names for identification, without implying endorsement. Release requires owner/legal review of the individual marks and their republication in this public repo; do not extend to exports or promotions. Remove a disputed row and regenerate the pack.

Regenerate: check out the pinned upstream commit in a separate directory and run `python3 scripts/import-airline-brand-icons.py /path/to/soaring-symbols`; add `--check` to verify deterministic output. Only explicitly listed source blobs, square viewports (24 or 64 units), solid fills and simple paths are accepted; unsupported SVGs must be separately reviewed rather than silently altered. The shipped pack is local and lazily read when the flight detail opens. It does not contain executable SVG or raw remote links.

The first-year threshold is a conservative year-level lower bound for showing a current mark, not a proof of historical branding. Unknown, unsupported, historical or missing-date flights retain the existing airline text. The display is based on the saved carrier code (or unambiguous numbered-flight prefix), not a claim about the operating carrier. Future reuse of designators requires revisiting this mapping; don't add reused codes without identity/date review. No change to canonical airline records.

## Full upstream inventory

`soaring-catalogue.tsv` records all 233 carrier identities at the pinned revision, including 39 entries using shared marks, 194 unique SVG blobs, and explicit IATA/ICAO collisions. It is catalogue metadata, not permission to ship artwork. `SOARING_SYMBOLS_LICENSE.txt` preserves the upstream MIT notice for the metadata (not the marks). Years are upstream metadata and not evidence of historical use or approval.

Run `python3 scripts/import-airline-brand-icons.py /path/to/soaring-symbols --stage-all` to verify the pinned metadata and every chosen SVG blob and stage the full catalogue under the ignored `build/airline-brand-review/` directory. This is a local rights/visual review input, never a production resource or automatic code-to-logo mapping. Use `--check-catalogue` to verify the inventory without copying artwork. The stage directory is replaced only by an explicit new run after all inputs validate; an existing directory is preserved and the command asks for removal to prevent stale or partial review evidence.

Each carrier is represented even when it shares a mark with another airline. Do not select one carrier arbitrarily for duplicate IATA/ICAO codes or assume `founded` is a logo's validity start. Only individually cleared, date-qualified mappings may enter the existing runtime pack. Unknown, disputed or unsupported marks keep text fallback. Further approved assets use the same importer and renderer; complex SVGs need separately verified conversion, not silently stripped geometry.

## Current pilot

Initial proposed assets: AF, AY, DL, KL, LO, LX and U2. LOT uses the upstream 64-unit square logo; the other marks use 24-unit icons. This is a deliberately bounded first batch, not full Soaring Symbols coverage. Wizz Air's icon is not in this pack (unsupported source shape or unavailable at the pinned revision). Additional marks need individual rights and identity checks.
