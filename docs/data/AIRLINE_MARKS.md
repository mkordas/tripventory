# Airline marks: initial flight-detail pack

Source: [Soaring Symbols](https://github.com/soaring-symbols/soaring-symbols), fetched 2026-12-14. Its [disclaimer](https://soaringsymbols.org/disclaimer) explicitly excludes airline marks from the MIT license. This is a limited draft for referential identification adjacent to the existing airline name, not endorsement, airline branding of Tripventory, a historical livery reconstruction, an export asset, or a grant of rights.

The following simple marks were selected for an initial review because corresponding Commons logo pages describe the underlying design as public domain / below the originality threshold. These pages are supporting evidence, **not** a warranty of copyright status in every jurisdiction or a license from an airline. Owner/legal review of the exact mark, applicable rights and offline distribution remains a release gate. In particular do not assume that a mark can be used in exports or advertising. Remove or replace any mark with unresolved rights before release.

| IATA | Source SVG (upstream blob SHA) | Supporting rights evidence |
|---|---|---|
| AF | [air-france/icon.svg](https://github.com/soaring-symbols/soaring-symbols/blob/main/airlines/air-france/icon.svg) (`884d26b0db25c0e252706a831bd1accd2cf87ed5`) | [Commons](https://commons.wikimedia.org/wiki/File:Air_France_Logo.svg) |
| AY | [finnair/icon.svg](https://github.com/soaring-symbols/soaring-symbols/blob/main/airlines/finnair/icon.svg) (`d62522a54e3daed7efed926f91a07192caebdc4b`) | [Commons](https://commons.wikimedia.org/wiki/File:Finnair_Logo.svg) |
| DL | [delta-air-lines/icon.svg](https://github.com/soaring-symbols/soaring-symbols/blob/main/airlines/delta-air-lines/icon.svg) (`e55dadcc4663f55071e5251782eaaf42f48ca9a1`) | [Commons](https://commons.wikimedia.org/wiki/File:Delta_logo.svg) |
| KL | [klm/icon.svg](https://github.com/soaring-symbols/soaring-symbols/blob/main/airlines/klm/icon.svg) (`edccfb64b2f35465d6128833e3f1a13ca798002a`) | [Commons](https://commons.wikimedia.org/wiki/File:KLM_logo.svg) |
| LO | [lot-polish-airlines/logo.svg](https://github.com/soaring-symbols/soaring-symbols/blob/main/airlines/lot-polish-airlines/logo.svg) (`3bec850f886ef8c8657a6d4216d4a02fda655481`) | [Commons](https://commons.wikimedia.org/wiki/File:LOT_wordmark.svg) |
| LX | [swiss-international-air-lines/icon.svg](https://github.com/soaring-symbols/soaring-symbols/blob/main/airlines/swiss-international-air-lines/icon.svg) (`4a455c0c113e65202aa7c5882e7e84e4b35b78bd`) | [Commons](https://commons.wikimedia.org/wiki/File:Swiss_International_Air_Lines_Logo_2011.svg) |
| U2 | [easyjet/icon.svg](https://github.com/soaring-symbols/soaring-symbols/blob/main/airlines/easyjet/icon.svg) (`cbed9a60064b328aa4d69e59b7005cc14af5fb28`) | [Commons](https://commons.wikimedia.org/wiki/File:EasyJet_logo.svg) |

## Packaging and matching

- Seven local Compose vector resources, converted losslessly from the restricted SVG subset (viewBox, solid fill, path data); no runtime HTTP requests, library dependency, npm, or dynamic download. Original path and color are retained. The white background is part of the UI, not the mark.
- The flight header's existing carrier name remains visible. A mark is decorative only. Explicit carrier code takes precedence over a strictly recognized numbered IATA flight. Unknown, unsupported, malformed, missing-date and pre-2010 records get text only. The modern-only cutoff is deliberately conservative, not a claim that the displayed current logo was used on the flight date. The initial seven codes are deliberately limited to established carriers. Do not extend the IATA-only mapping to reused or ambiguous codes without date-qualified canonical identity.
- No change to flight facts, carrier resolution, offline database, API, or Motion Engine. Android/iOS ship these resources; Wasm loads the same first-party resources when needed. Offline web availability depends on the existing web resource caching policy.
- To extend: inspect the upstream source and exact underlying mark, record owner/rights evidence and pin the upstream blob; accept only safe solid-fill vector paths with no external references, scripts, fonts, or transforms; add the resource and focused test. For a larger pack, implement a reproducible manifest-based importer and date-aware airline identity mapping instead of adding general code-only matches. Check for removals and rights changes before updating. Unapproved marks are excluded from release. Do not download marks at runtime.

## Verification

Resolver tests cover bundled keys, precedence, no-match, date-only, malformed and historical inputs. Required Compose JVM/Wasm/Android/iOS checks and rendered light/dark mobile/wide screenshots remain pending until run. No claim of release readiness.
