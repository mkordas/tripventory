# Divided Isles · 2026-12-26.2

**Five proposed islands, eleven required sides, one completion bonus.** The owner authorized fixed groups of verified, existing side-specific IDs for this proposal on 2026-12-26 when no common parent exists. This exception is limited to TV-605. The [original physical spec](../product/NEXT_HORIZON_ATLAS_EXPANSION.md#c-flagship-divided-isles) and the evidence, rights and TV-608 approval gates remain in force. No decision to publish, change canonical identity or alter visit propagation is implied.

## Identity and evidence

[Side table](divided-isles.tsv) · [Dated sources and exact URLs](evidence.tsv) · [Catalogue references](../../backend/src/main/resources/catalogue/sets/)

The five `d:` keys in [the roster](roster.tsv) are stable local grouping keys only. They are never external IDs, GeoEntities, territorial aggregates or owners of visits, pins or entity points. Their suffixes match the group column. Verify each row by **anchor, physical scope and jurisdiction together**. Use only qualifying evidence under [the common rules](README.md#common-evidence-and-lifecycle). One witness per row suffices. All rows in a group complete that island once. A missing row withholds that island, never changes the target. Different trips are fine. Do not infer a crossing or award any side or island separately.

* **main-island** requires explicit Borneo land and side on the existing parent. **isla-grande** additionally distinguishes the main island from its wider Tierra del Fuego parent. Require a reviewed, reversible scoped confirmation. Bare parent marks, related feats and country sides alone cannot supply either scope.
* **island-city** requires qualifying evidence at the pinned capital on that island. Exclude administrative outliers, offshore islands and country-only records. **island-land** requires an actual land visit within the exact WHC property on that island. Exclude waters, buffers, nearby landmarks and representative points. Both scopes require reviewed location evidence or explicit confirmation at that precision. A site description establishes the criterion, never the user’s presence.
* Use the reviewed jurisdiction in [ISO territories](../../backend/src/main/resources/catalogue/iso-territories.json) or [special territory rules](../../backend/src/main/resources/catalogue/special-territory-rules.json). A match cannot create or change a country or city visit. No airport evidence, even for a stay. Unverified access, an unsupported scope or an ambiguous canonical mapping blocks activation. Neither a source link nor a successful fixture proves runtime eligibility.

| Group | Identity and exact side witnesses | Near miss |
|---|---|---|
| borneo | ESA confirms BRN + IDN + MYS on Borneo. All three are on the curated island record. Brunei’s information department independently places Brunei on Borneo. | A Brunei visit, Kinabalu summit or Jakarta alone supplies no scoped side. The Indonesian slot cannot be shared with New Guinea. |
| tierra_del_fuego | Argentina identifies the eastern part of Isla Grande up to the Chilean border. Chile’s tourism service places Porvenir on that same island. Require ARG and CHL on Isla Grande under the existing archipelago parent. | Another Chilean island, a Lapataia achievement or the parent by itself fails. |
| ireland_island | Tourism Ireland confirms both jurisdictions. Dublin City Council puts Dublin (g:2964574, IRL) on the east coast. UNESCO and the National Trust locate Giant’s Causeway and Causeway Coast (u:369) on the Antrim coast in Northern Ireland. Require the exact property on land. | The WHC country field is GBR. Require the documented NORTHERN_IRELAND constituent, never a generic UK visit, English airport or visitor centre alone. |
| hispaniola | NASA places Port-au-Prince (g:3718426, HTI) on the shore of Haiti’s southern peninsula and the Dominican Republic in the east. UNESCO puts the Colonial City of Santo Domingo (u:526, DOM) on the island’s southern coast. | A generic Santo Domingo city visit (g:3492908) can count for Island Capitals but cannot establish a visit to u:526. Offshore Dominican or Haitian islands fail. |
| new_guinea | NASA confirms Indonesian west and Papua New Guinean east. Require the main-island land portion of Lorentz National Park (u:955, IDN) and Kuk Early Agricultural Site (u:887, PNG). UNESCO identifies both. | The words “western highlands” in the Kuk description do not put it in Indonesia. Lorentz extends to marine habitat. No marine credit, Bali, Jakarta, Papua New Guinea offshore islands or Port Moresby proxy. |

A city or property elsewhere on the correct side remains outside this **fixed first roster**. Historical evidence at a listed place may qualify. No travel or access recommendation is made. Compared with [the first proposal](https://github.com/mkordas/tripventory/tree/6a8182e6265ca9bec6bd6675416721c819f6a60a/docs/collections-605), five complete sides on the two original parents would earn 2/5 here. The proposed bonus rises from Epic 300 to Legendary 750 to reflect eleven scoped witnesses across five islands. This replaces the earlier proposal under the same trophy key. No award migration is authorized.

## Named holds

| Candidate | Verified | Exact gap |
|---|---|---|
| Timor | Timor-Leste’s government separates eastern Timor and Oecussi-Ambeno from offshore Ataúro and Jaco. The Dili city assessment confirms g:1645457 on the north coast. Jakarta’s government locates Kupang on northwestern Timor. | Dili supplies a candidate TLS anchor. Kupang is outside the pinned capital and Top Cities rosters. No verified current IDN West Timor attraction was found. Need one eligible exact land anchor there. Oecussi remains TLS and cannot fill IDN. |
| Saint Martin | The French prefecture and Dutch government establish one island with French north (MAF) and Dutch south (SXM). INSEE confirms Marigot and the Dutch government identifies Philipsburg. Both ISO units exist separately. | Neither city is in the eligible city sets. Orient Bay and Maho Beach have no canonical binding in the preview. Require one verified, eligible, main-island place per side. Exclude Pinel, Tintamarre, SXM airport and Marigot Bay in Saint Lucia. |
| Usedom and Sebatik | No reviewed parent or pair in the checked catalogue. | Verify each jurisdiction with sources and one eligible on-island ID per side before consideration. |
| Märket, Hans Island, Koiluoto, Kataja and Pasvik islands | No qualifying roster in this review. | Need exact island scope, lawful access and both eligible sides. No territorial or accessibility inference. |
| Cyprus | The curated island record contains only CYP. | Hold for explicit legal and identity review of jurisdictions and base areas. |

The non-match check covered the island, World Icons, other curated sight sets, standalone sights, WHC properties, official sight points, capitals, Top Cities and [candidate preview](../../backend/src/main/resources/catalogue/candidate-preview.tsv). A blank canonical identity in the preview is a lead only. GeoNames populated-place import does not establish a whole-island identity or expand the city visibility policy.

## Internal group labels

Use the existing member labels for the two curated anchors. These titles identify the physical groups, including the narrower meaning of Isla Grande. They do not rename a parent.

| Group | EN | PL | DE | ES | FR | IT | PT |
|---|---|---|---|---|---|---|---|
| borneo | Borneo | Borneo | Borneo | Borneo | Bornéo | Borneo | Bornéu |
| tierra_del_fuego | Isla Grande de Tierra del Fuego | Ziemia Ognista (Isla Grande) | Feuerland (Isla Grande) | Isla Grande de Tierra del Fuego | Grande île de la Terre de Feu | Isola Grande della Terra del Fuoco | Ilha Grande da Terra do Fogo |
| ireland_island | Island of Ireland | Wyspa Irlandia | Insel Irland | Isla de Irlanda | Île d’Irlande | Isola d’Irlanda | Ilha da Irlanda |
| hispaniola | Hispaniola | Haiti (Hispaniola) | Hispaniola | La Española | Hispaniola | Hispaniola | Hispaniola |
| new_guinea | New Guinea | Nowa Gwinea | Neuguinea | Nueva Guinea | Nouvelle-Guinée | Nuova Guinea | Nova Guiné |
