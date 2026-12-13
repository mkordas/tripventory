# Execution plans (quality first, cost second)

This replaces the earlier snapshot of theoretical session bundles. All 355 original ticket specifications and IDs, hard dependencies, lane reservations, release gates, priority and base tiers are unchanged in this pass. The 195-ticket snapshot excludes completed work and six active claims. Each original ticket retains its own status and acceptance, even in one PR. See [Execution economics](EXECUTION_ECONOMICS.md) for routing and quality.

## Atomic two-ticket PRs

Only these reviewed pairs may use a shared claim when both are PLANNED and all external prerequisites are implemented. They share a coherent contract, UI or evaluator; maximum two XS/S/M tickets, never separate owner approvals or release gates. Keep both acceptance records and migrations. If the combined diff is unexpectedly large, a required device/approval is missing, or one member is not ready, use ordinary single-ticket claims rather than weakening a gate. A group never makes external dependencies or release approvals internal.

| Atomic plan | Base tier | Members |
|---|---|---|
| import-attribution | Ultra | TV-331, TV-356 |
| import-reveal | High+ | TV-332, TV-357 |
| flight-scenario | High+ | TV-337, TV-338 |
| flight-briefing | High+ | TV-388, TV-398 |
| airport-contact | High | TV-341, TV-342 |
| airport-detail | High | TV-347, TV-358 |
| country-seals | High+ | TV-349, TV-405 |
| curiosities-core | High+ | TV-363, TV-380 |
| travel-dna-core | High+ | TV-360, TV-382 |
| motion-doctor | High+ | TV-532, TV-533 |
| motion-authoring-adapter | Ultra | TV-523, TV-530 |
| motion-export-controls | High+ | TV-515, TV-549 |
| boarding-contract | High+ | TV-708, TV-709 |
| explore-actions | High+ | TV-809, TV-811 |
| explore-posters | High+ | TV-835, TV-892 |

## Independent session bundles

These contain at least one pair with no transitive dependency or overlapping write lane. They retain separate PRs and independent claims. Art shards retain independent G1–G4 and contact sheets. SDK rights, devices and external approvals remain separate. Sequential families not listed here use short factual handoffs after merge, not a fictional same-session saving.

| Bundle | Tier | Members |
|---|---|---|
| screen-state-migration | Low | TV-402, TV-404 |
| collection-proposals | High+ | TV-605, TV-606, TV-607 |
| gmail-sync | Ultra | TV-703, TV-704 |
| gmail-expansion | Ultra | TV-721, TV-722 |
| boarding-pass-rights | High | TV-725, TV-726, TV-727, TV-728 |
| android-boarding-recognition | High+ | TV-730, TV-731 |
| ios-boarding-recognition | High+ | TV-732, TV-733 |
| explore-map-core | Expert | TV-801, TV-804 |
| explore-osm-style | High+ | TV-802, TV-803 |
| art-consumers | High+ | TV-881, TV-828 |
| gps-core | Ultra | TV-820, TV-821 |
| around-me | High+ | TV-827, TV-830, TV-832, TV-891 |
| gps-followups | High+ | TV-884, TV-883 |
| art-non-unesco-1 | High | TV-837, TV-838 |
| art-non-unesco-2 | High | TV-839, TV-840 |
| art-non-unesco-3 | High | TV-841, TV-842 |
| art-non-unesco-4 | High | TV-843, TV-844 |
| art-unesco-cultural-1 | High | TV-845, TV-846 |
| art-unesco-cultural-2 | High | TV-847, TV-848 |
| art-unesco-cultural-3 | High | TV-849, TV-850 |
| art-unesco-cultural-4 | High | TV-851, TV-852 |
| art-unesco-cultural-5 | High | TV-853, TV-854 |
| art-unesco-cultural-6 | High | TV-855, TV-856 |
| art-unesco-cultural-7 | High | TV-857, TV-858 |
| art-unesco-cultural-8 | High | TV-859, TV-860 |
| art-unesco-cultural-9 | High | TV-861, TV-862 |
| art-unesco-natural-1 | High | TV-863, TV-864 |
| art-unesco-natural-2 | High | TV-865, TV-866 |
| art-unesco-natural-3 | High | TV-867, TV-868 |
| art-unesco-cultural-10 | High | TV-872, TV-873 |
| art-unesco-cultural-11 | High | TV-874, TV-875 |
| art-unesco-cultural-12 | High | TV-876, TV-877 |
| art-unesco-cultural-13 | High | TV-878, TV-879 |

## Conditional routing

No base-tier change by this pass. A lower route activates only when every named direct dependency is IMPLEMENTED and its status contains exactly one matching `**Routing-ready TV-xxx:** <tier> | <specific evidence>` marker. The implementing prerequisite agent may record it only with actual tested evidence supporting the condition below; never modify another ticket's existing status merely to lower the tier. The cheaper agent checks the referenced contracts and fixtures before claiming/coding; missing, contradictory or insufficient evidence means keep/escalate to the base tier. Owner approval is still required where originally gated. Existing completed prerequisites without a marker are not assumed to qualify.

| Ticket | Base → conditional | Evidence providers | Required evidence |
|---|---|---|---|
| TV-379 | High+ → High | TV-382, TV-349 | approved category/classifier table and evidence/unknown fixtures; no new scoring or classification design |
| TV-399 | High → Med | TV-387, TV-333, TV-389 | exact approved animation/layout/export patterns and redaction examples; no original composition |
| TV-409 | High → Med | TV-408 | explicit approved threshold table and boundary/revocation fixtures; no new scoring design |
| TV-521 | High+ → High | TV-517 | editor component and revision/authorization examples cover storyboard apply/undo |
| TV-604 | High → Med | TV-602, TV-603 | exact reviewed edition manifest, authorization and publication test fixtures; no unresolved criteria |
| TV-705 | High+ → High | TV-703, TV-704 | complete secure consent/sync/disconnect API contracts and negative fixtures; no authorization redesign |
| TV-713 | High+ → High | TV-712 | complete privacy lifecycle API and erase/account-switch negative fixtures |
| TV-893 | High → Med | TV-882, TV-892 | approved exact discovery scene/template compositions and frame/redaction fixtures; no new visual design |

## Snapshot and savings limits

- 15 atomic pairs (30 tickets) and 33 independent session bundles (71 tickets); 94 remaining independent tickets.
- The atomic pairs can avoid at most 15 PR/claim cycles if all qualify together; independent bundles can reuse context only when live readiness/lanes permit. These are structural opportunities, not a guarantee of savings or release readiness.
- Base tiers: LOW 4, MED 8, HIGH 62, HIGH+ 82, EXPERT 5, ULTRA 34. Conditional routes are not counted as savings until actual evidence exists.
- Record actual input/cache/output, reviews, retries and final accepted quality; no quotas or assumed provider rates.
