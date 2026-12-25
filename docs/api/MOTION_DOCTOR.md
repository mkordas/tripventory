# Motion Doctor preflight report

Motion Doctor is a deterministic, offline local preflight. It uses the versioned
MotionScript v2 document, resolved frame/layout model, native 60 fps output profile,
registered renderer capabilities, and approved local vector assets. It never uses OCR,
encoding, an LLM, or the network.

## Report identity

`cacheKey` is a SHA-256 pin over, in order:

1. the frame preflight ruleset (`motion-doctor-frame-2`);
2. the embedded TV-536 static ruleset (`motion-doctor-static-1`);
3. the canonical document/manifest hash;
4. the output profile pin hash;
5. the renderer version;
6. every `assetId:assetVersion` pair, deterministically sorted;
7. opaque layout-preparation revision from the renderer, stable within that preparation only.

A consumer must discard a cached report whenever any listed input changes. A new preparation receives a fresh opaque revision because resolved facts, localization and fonts can change independently of the manifest. No private strings or low-entropy fact hashes are included; cross-preparation report reuse is deliberately disabled. The report
also carries `manifestHash` and `profileHash` separately for audit and cross-checks.

## Schema

The API models are `MotionDoctorPreflightReport`, `MotionDoctorPreflightCoverage`, and
`MotionDoctorPreflightFinding`. Reports are safe to export from an owner desktop: finding
`parameters` contain only stable enum names and integer measurements, while stable
`messageKey` and `repairKey` values are localized by the consuming application.

```json
{
  "reportVersion": 2,
  "rulesetVersion": "motion-doctor-frame-2",
  "cacheKey": "4f4a...",
  "manifestHash": "6d5f...",
  "profileHash": "5e0c...",
  "status": "WARN",
  "staticReport": {
    "reportVersion": 1,
    "rulesetVersion": "motion-doctor-static-1",
    "manifestHash": "6d5f...",
    "status": "INCOMPLETE",
    "coverage": [],
    "findings": [],
    "omittedFindings": 0,
    "errorCount": 0,
    "warnCount": 0
  },
  "coverage": [
    {
      "check": "layout.glyphBounds",
      "state": "CHECKED",
      "reason": "",
      "checkedFrames": 1200,
      "totalFrames": 1200
    },
    {
      "check": "data.rights",
      "state": "NOT_CHECKED",
      "reason": "needs server validation of facts, rights and approvals",
      "checkedFrames": 0,
      "totalFrames": 1200
    }
  ],
  "findings": [
    {
      "ruleCode": "MD-LAYOUT-POSSIBLE_OCCLUSION",
      "ruleVersion": 1,
      "severity": "WARN",
      "family": "LAYOUT",
      "path": "$.scenes[0].nodes[0]",
      "messageKey": "motion.doctor.md-layout-possible_occlusion",
      "repairKey": "motion.doctor.repair.md-layout-possible_occlusion",
      "parameters": { "occluder": "card" },
      "sceneId": "opening",
      "nodeId": "title",
      "frameStart": 180,
      "frameEnd": 240
    }
  ],
  "omittedFindings": 0,
  "errorCount": 0,
  "warnCount": 1,
  "checkedFrames": 1200,
  "totalFrames": 1200
}
```

`checkedFrames` counts both standard and reduced-motion passes. The example is synthetic;
`sceneId`, `nodeId`, and asset IDs in a real report must be authored identifiers, never
personal text or facts.

## Coverage and findings

- `layout.glyphBounds`: measured text layout overflow for mandatory and advisory text.
- `layout.safeZones`: actual transformed bounds, clipping groups, protected safe areas, and measurable contrast.
- `layout.occlusion`: steady or moving higher-draw-order overlap. This is an advisory; intentional overlap and legal entry clips are never treated as proof of failure.
- `timing.pacing`: the static mandatory-hold rule combined with every output frame.
- `motion.safety`: sampled opacity changes and reduced-motion evaluation.
- `render.capability`: profile, transition, track, node, asset version, and renderer support.
- `render.complexity`: active-node budget and the versioned static resource budgets.
- `data.rights`: always explicit `NOT_CHECKED`; the server authority performs fact, rights, and approval validation.

Possible statuses are `PASS`, `WARN`, `BLOCKED`, and `INCOMPLETE`. A completed check can
still report findings; `NOT_CHECKED` means evaluation did not complete. Cancellation,
missing glyph measurement, a profile mismatch, or unchecked rights produce explicit
incomplete coverage rather than a fabricated pass.
