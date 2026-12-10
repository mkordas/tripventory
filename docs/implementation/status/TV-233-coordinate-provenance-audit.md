# TV-233 coordinate provenance model

**Current detailed audit:** [TV-233 geographic data audit and resolution](TV-233-geographic-data-audit.md).  
**Current coordinate status:** 4 `SOURCE_MATCHED`, 0 `VERIFIED`, 292 `UNVERIFIED` (296 canonical attractions).

This file previously recorded the initial audit before the geographic resolution follow-up. Its old counts and unresolved-case descriptions are superseded by the linked report.

## Independent provenance dimensions

Tripventory now records four independent concepts for curated attractions:

1. **Coordinate verification** (`verification`): source feature, original coordinates, CRS/datum, transform, point derivation, licence, match tolerance and reviewer state. `SOURCE_MATCHED` means a source record matches the stored point; it is not final `VERIFIED` approval.
2. **Editorial point decision** (`pointDecision`): the intended role of the single primary map/check-in pin (for example `SUMMIT`, `ACCESS_POINT`, `FEATURE_POINT`, or `REPRESENTATIVE_POINT`). This describes what the pin is supposed to mean; it does not pretend the coordinate has already been source-verified.
3. **Elevation evidence** (`elevationSource`): independent source, numeric value, semantic (`POINT_ELEVATION`, `FEATURE_MAXIMUM`, `FEATURE_MINIMUM` or `FEATURE_RANGE`), attribution and rights status. Elevation evidence does not verify the horizontal coordinate.
4. **Candidate sources** (`candidateSources`): useful alternatives and conflicts that must not be silently promoted. A candidate may represent a different point role or an access point rather than the named feature itself.

## Validation rules

- Every canonical attraction has one sidecar record, and its coordinate/elevation snapshots and set memberships must exactly match generated TSV data.
- Every `pointDecision` must have a supported role, explicit label/rationale and ISO date.
- Every `elevationSource` must match the catalogue elevation (within 0.01 m), use a resolved elevation semantic and disclose its rights status.
- A resolved non-null elevation semantic requires a corresponding `elevationSource`; otherwise the field remains `UNREVIEWED`.
- `UNVERIFIED` coordinates cannot claim source/reviewer/match dates. `SOURCE_MATCHED` coordinates require a complete source, licence/attribution, CRS transform evidence where needed, match date and matcher. `VERIFIED` additionally requires final reviewer identity/date.
- `POINT_ON_SURFACE` requires a URL to the exact polygon/multipolygon snapshot, SHA-256 digest and explicit PostGIS point-on-surface method.
- The strict release workflow uses `--require-verified` against an exact release ref. It remains intentionally blocking until every coordinate is independently `VERIFIED`.

## Source hierarchy and rights

Prefer the competent national mapping/geological authority, site manager or park authority for a feature in its jurisdiction. Use GNIS for U.S. named features where it supplies an explicit feature class/point type. Global indexes can help discover records but are not automatic ground truth. Verify the licence for the exact data product, not just the provider's general website.

The Smithsonian Global Volcanism Program is useful for scientific cross-checks, but its website terms invite non-commercial use and require prior written permission for other commercial uses. Do not bulk-copy GVP website records into Tripventory's shipped catalogue until rights for a freemium/commercial product are established. See the [GVP terms](https://volcano.si.edu/gvp_termsofuse.cfm).

The authoritative owner rules for primary-point and elevation semantics are OD-12 and OD-13 in `docs/architecture/OWNER_DECISIONS.md`.
