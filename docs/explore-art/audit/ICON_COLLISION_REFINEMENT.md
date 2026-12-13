# Collision-directed refinement

This pass compared historical editorial primary motifs to identify 19 lexical near-match pairs. That first-pass number is a research lead, not a count of actual visually identical icons; the historical reports do not always match the current brief wording.

18 individual briefs have been revised in two commits, including additional semantic collisions (Gola-Tiwai versus Taï; Phoenix Islands versus the Maldives). 16 revised entries have a recorded external text-source lead. All revised entries remain DRAFT. No image rights, exact silhouette, species anatomy or independent recognition has been verified by this pass.

- [Part A](ICON_COLLISION_REFINEMENT_A.tsv)
- [Part B](ICON_COLLISION_REFINEMENT_B.tsv)

## Review decisions

A shared object type is not necessarily a collision. Preserve genuinely similar forms (e.g. actual volcanoes or bell-shaped stupas). Separate them using documented geometry, viewpoint, material, or characteristic supporting cues, never invented differences. Shared terms can also reflect completely different visual concepts (e.g. natural branching waterways versus built stone water channels). These need no forced redesign. A pair of images can be visually similar even with no shared words.

Examples of deliberate distinctions: Hili Grand Tomb vs Elche palm grove; Mafra basilica vs Versailles facade; Caserta fountains vs Versailles facade; Gola-Tiwai white-necked rockfowl vs Taï pygmy hippopotamus; Hongcun Moon Pond vs Tétouan hillside; Çatalhöyük roof-access house cluster vs Choirokoitia round houses.

## Current inventory, not stale snapshots

Run from the repository root:

```sh
python3 scripts/generate-art-registry.py --icon-audit > /tmp/icon-audit.json
```

The command reads every active canonical brief and checks exact ownership, uniqueness, complete coverage and signature membership. It prints current primary motifs, compositions, component choices and deterministic exact or near textual match candidates (normalized equality or Jaccard >= 0.65 with at least two shared terms). It performs no writes and never changes readiness or confidence. Review flagged pairs against actual art and compare visually at glyph size; the G2/G4 renderer and reviewer gates remain authoritative. Older review and refinement TSVs are intentionally historical snapshots.

## Primary hierarchy follow-up

See [35 further hierarchy refinements](ICON_HIERARCHY_REFINEMENT.md) for cases where the indispensable recognition clue had been relegated to supporting context.
