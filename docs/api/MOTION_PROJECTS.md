# Motion projects API

Private Motion projects with immutable revisions (TV-513). Every endpoint works only on the signed-in account and answers with `Cache-Control: no-store`. There is no public link, render job, video upload or video storage.

| Method and path | Contract |
|---|---|
| `GET /api/v1/motion/projects` | Projects of the account, last changed first. No scripts and no freshness check. |
| `POST /api/v1/motion/projects` | Body `requestId` (UUID chosen by the client), `script`, `approvedFactsHash`. Saves revision 1, 201. |
| `POST /api/v1/motion/projects/validate` | Body `script`, `approvedFactsHash`. Saves nothing. Returns `valid`, `scriptHash` and `errors`. |
| `GET /api/v1/motion/projects/{id}` | Current revision. |
| `GET /api/v1/motion/projects/{id}/revisions/{n}` | One revision. |
| `POST /api/v1/motion/projects/{id}/revisions` | Body `expectedRevision`, `script`, `approvedFactsHash`. Saves the next revision, 201. |
| `DELETE /api/v1/motion/projects/{id}` | Deletes the project and all its revisions for good, 204. |

## Saving

1. Get the facts from [`/motion/export-facts`](MOTION_EXPORT_FACTS.md) and show them to the owner.
2. After the owner confirms, send the script as JSON text with the `privacySnapshotHash` as `approvedFactsHash`.
3. The server reads the period and locale from the script, resolves the facts again and compares the hash. It stores the canonical script, the facts, all hashes and the policy, rules and catalogue versions.

Schema 1 and schema 2 scripts are accepted. A personal project allows only the `LIFETIME` and `YEAR` contexts, and every figure must be a reference to an approved, known fact. Figures, ranks, countries, coordinates and texts typed into the script are refused. So are assets, because none is approved for personal projects yet. Text keys must belong to the story frame or to a fact shown with them (same text or same group). Ids are a role such as `scene2` or `node1`. A progress bar must rise to the approved figure within 60% of its visible time. Editorial scripts belong to TV-1267. `MotionProjectRules` in the shared module applies the same rules on a device.

Repeating a request is safe. The same `requestId` with the same content returns the existing project, and repeating a save adds no second identical revision. Check `status` even after a 201: if the facts or the rules changed since the first attempt, the repeated answer is `FACTS_CHANGED` or `RULES_CHANGED`. Repeating it again does not help; confirm the current facts and save a new revision. Deleting a project also forgets its `requestId`, so stop retrying a create before you delete; a late retry would save the project again.

## Reading and export

`status` is decided on every read:

| Status | Meaning |
|---|---|
| `CURRENT` | Latest revision, and its facts still match the account. |
| `FACTS_CHANGED` | Travel data, country rules or the catalogue changed. Confirm the new facts and save a new revision. |
| `RULES_CHANGED` | The pinned rules or time-zone policy changed, or the stored script does not pass the current rules or match its hash. Request the facts again, confirm them and save a new revision; an approval given under older rules is refused. |
| `SUPERSEDED` | A newer revision exists. |

When several apply, the first of these is reported: superseded, catalogue, rules or time-zone policy, facts, script. Only `CURRENT` carries a `manifestHash`. A device must hash the received `script` and `facts`, compare both, recompute the manifest with `MotionProjectManifest.hash`, and not export without it. Read the project again right before an export, because travel data can change at any time. The manifest pins the project, revision, script, facts, approval, policy, rules and catalogue versions, and the native output profile. The renderer version and the accepted legacy resampling are known only on the device, so TV-515 adds them there. The server never changes a stored revision.

## Errors

The usual problem envelope with a `detail` in the language of `Accept-Language`. As everywhere in this API, a badly formed path or a missing number is answered by the framework with a plain 400.

| HTTP | When |
|---|---|
| 400 | Malformed request, id or hash. |
| 404 | Unknown, deleted or foreign project or revision; these look the same. |
| 409 | `conflict` is `motion_facts_changed`, `motion_revision_stale`, `motion_request_reused` or `motion_quota_reached`. |
| 422 | Invalid script. `errors` lists `path` and `code`, never submitted values or property names. |

Quotas are 409 and not 429, because waiting does not help: 50 projects per account, 100 revisions per project and 16 MiB per account. Change them with `tripventory.motion.projects.max-per-user`, `max-revisions` and `max-bytes-per-user`.

## Retention

Projects stay until the owner deletes them or the account (OD-19). The [personal archive](PERSONAL_ARCHIVE.md) contains every personal revision under `motionProjects`; account erasure removes all projects.

## Editorial projects (TV-1267)

Product-owner-only editorial projects live under `/api/v1/motion/editorial/projects` (OD-20). Every endpoint enforces deny-by-default server-managed product-owner authorization (`tripventory.motion.product-owner.user-ids` and/or `oidc-identities`) before any project lookup or write, ignores any client-supplied role/header/profile field, and answers with `Cache-Control: no-store`. Anonymous callers receive 401; unauthorized callers receive 403 identically whether a project exists or not.

| Method and path | Contract |
|---|---|
| `GET /api/v1/motion/editorial/projects/access` | UI visibility hint (`true`/`false`, `no-store`) for the signed-in caller; anonymous receives 401. Never grants access on its own. |
| `GET /api/v1/motion/editorial/projects` | Lists editorial projects of the configured product owner. |
| `POST /api/v1/motion/editorial/projects/facts` | Resolves TV-516 public catalogue facts for `subjects` and `locale`, returning `approvedFactsHash` and attributions. Rejects personal/raw history prefixes. |
| `POST /api/v1/motion/editorial/projects/validate` | Validates a MotionScript v2 `EDITORIAL_PUBLIC` script against TV-516 public facts without saving. |
| `POST /api/v1/motion/editorial/projects` | Creates revision 1 (unapproved) with `requestId`, `topicRef`, `script`, `factSubjects`, `approvedFactsHash`, 201. |
| `GET /api/v1/motion/editorial/projects/{id}` | Reads current editorial revision and approval state. |
| `GET /api/v1/motion/editorial/projects/{id}/revisions/{n}` | Reads one immutable editorial revision and its approval record. |
| `POST /api/v1/motion/editorial/projects/{id}/revisions` | Appends the next immutable revision (starts unapproved; editing an approved revision requires new approval), 201. |
| `POST /api/v1/motion/editorial/projects/{id}/revisions/{n}/approve` | Records an immutable approval for revision `n` matching `expectedScriptHash` and `approvedFactsHash`, enabling `manifestHash`, 200. |
| `DELETE /api/v1/motion/editorial/projects/{id}` | Deletes the editorial project, its revisions and its approval records, 204. |

Editorial approval also pins the resolved public-fact attribution, including source, licence, credit, rights evidence, date and review metadata. If the evidence changes without changing the fact snapshot, the current revision becomes `FACTS_CHANGED`, no manifest is emitted, and a new revision and approval are required. A current revision returns the exact re-resolved, hash-pinned `attributions` for preview and export; stale/superseded revisions do not expose these as current approved evidence. No historical credit snapshots are stored separately.
