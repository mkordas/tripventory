# Tripventory Terms of Service (draft)

> **DRAFT — NOT PUBLISHED.** Prepared for owner and legal review under TV-1009. Do not link from the product until approved. Engineering-sourced from the current codebase, not legal advice.

**Last reviewed against code:** 2026-12-20  
**Service provider (pending):** *[owner to insert legal entity name, address, contact]*

## 1. The service

Tripventory provides a personal travel record (flights, visits, transport activities, country progress, collections) and access to a curated world catalogue including Explore map views. **Evidence:** `README.md`, `docs/product/PRODUCT_VISION.md`.

Accounts require Google sign-in in non-local deployments. **Evidence:** `AuthSessionController.kt`; README § Google sign-in.

## 2. Acceptable use

You must not:

- Abuse public or authenticated APIs (automated scraping, credential stuffing, quota evasion). **Evidence:** TV-1006 abuse limits (`docs/api/ABUSE_LIMITS.md`).
- Circumvent map-provider terms (server-side tile proxying, bulk tile download, attribution removal). **Evidence:** TV-888 qualification in `OWNER_DECISIONS.md`.
- Upload unlawful content or infringe third-party rights in proposals or imports you submit.

We may suspend access for material violations; *[owner: formal enforcement process]*.

## 3. Your content and licence to us

You retain ownership of the travel facts you enter. You grant Tripventory a licence to host, process, back up and display your content solely to operate the service for you (including privacy-filtered share links you explicitly create). **Evidence:** `PrivacyService` share snapshots; account storage in PostgreSQL.

Curated catalogue data, artwork, and software remain Tripventory's or their respective licensors. See `docs/legal/DATA_SOURCES.md`.

## 4. Third-party services

The app integrates services you interact with under their own terms:

| Service | Role | Evidence |
| --- | --- | --- |
| Google | Authentication | `AuthSessionController` |
| Open-Meteo | Weather | `AirportWeather.kt` |
| CARTO / OSM | Map tiles | `OsmBasemap` stack |
| OpenStreetMap, drawn and hosted by us | Map areas saved for offline use, Poland only | `OfflineRegionSource.kt` |
| Google Gemini (optional) | Paste-to-structure parsing | `GeminiTravelParserAdapter` |

Your use of those services may be subject to separate agreements.

## 5. AI-assisted features

Parsed suggestions are proposals only; you confirm before they affect your record. Tripventory does not guarantee accuracy of provider models. **Evidence:** travel proposal flow in `TravelProposalController.kt` / confirmation DTOs.

## 6. Privacy

The draft [Privacy Policy](./PRIVACY_POLICY.md) describes processing. By using the service after publication you agree to that policy.

## 7. Availability and changes

The service is provided as available; maintenance, breaking changes and feature flags may occur. Offline-first clients queue edits; sync conflicts are surfaced in the UI. **Evidence:** README § offline edits.

## 8. Disclaimers

Tripventory is not a travel agency, insurer, or navigation system. Map boundaries are cartographic; airport and catalogue facts may be wrong or incomplete. Distance and rarity statistics follow documented methodology. **Evidence:** `docs/architecture/FLIGHT_DISTANCE_METHODOLOGY.md`, README disclaimers.

## 9. Limitation of liability

*[Owner/legal: jurisdiction-specific limitation and consumer rights carve-outs.]*

## 10. Termination

You may delete your account at any time (`DELETE /api/v1/account`). **Evidence:** `PersonalArchiveController.deleteAccount`. We may terminate inactive or violating accounts per *[owner policy]*.

## 11. Governing law

*[Owner: governing law and venue.]*

## 12. Contact

*[Owner support contact.]*

## Open questions for owner / legal

1. Commercial/freemium model wording once pricing exists.
2. Warranty disclaimers and liability caps in PL/EU consumer law context.
3. Dispute resolution and arbitration preferences.
4. Alignment with store terms (TV-1010) before Android/iOS submission.