# Live Journey preview runtime
The regular Preview stays secretless. This dedicated, fresh, private 2-core Codespace path is not a fallback or reuse target. It is not enabled by these scripts alone.

- Invoke only from the reviewed protected-main Live Preview workflow, after exact owner admission for the labelled same-repository head and tree, verifying its secretless build artifact, and confirming a single-use controller reservation. The launch inputs bind the reviewed SHA, build checksum and reservation to the current PR and workflow run. They must not be sourced from PR-controlled files.
- The protected-main static fixture contains exactly one owner-approved timed test flight and two date-only flights without a flight number. The runtime verifies the fixture hash, seeds only those rows using a provider-disabled backend, and verifies the stored schedule and applied migrations before key delivery. The ordinary demo seeder is off for this isolated database; no production guard or fixture mutation restriction is introduced. Manually adding or changing another eligible real-number flight can spend the single call; don't do so in this session. The final backend uses Journey-only mode, one outbound attempt, and no automatic paid refresh.
- The owner PAT stays on the controller. After validating the fresh runtime and private port, the controller sends the provider key in the authenticated SSH input stream. Only the backend's child process receives it in its clean environment, never the build, browser bundle, CLI arguments or retained logs. An owner-approved PR backend is **trusted code** and technically can read or transmit that key; do not approve unreviewed code. A dedicated provider key with an account-side hard cap remains the independent fallback; the app's local cap is not security isolation against code that has the key.
- The key-bearing process group gets TERM followed by a bounded hard kill before the 15-minute reservation expires. Original-run cleanup can recover the exact deterministic marker from the run ID and admitted head even if start outputs were lost. An independent protected reaper must stop the exact owner machine after durable expiry, including after runner loss/cancellation. The dedicated VM has a five-minute idle timeout and is never restarted by this controller. If an ambiguous platform failure prevents identifying or stopping a machine, check the unique Run ID and SHA marker in GitHub Codespaces; do not retry creation. No key is sent after an ambiguous create.
- A separate build/workflow integration, guard review, ledger initialization, and owner validation of the provider hard cap are required before enabling live start. The synthetic lifecycle tests perform no Codespaces or provider access.

### Secretless hosted boot proof

After the guarded backend, static fixture and protected live build are integrated, run
**Private preview secretless fixture smoke** on protected main as the owner. Supply
the owner-authored open PR number, its exact reviewed SHA, the first-attempt
successful `preview-live.yml` run (no more than 24 hours old), and the successful
first-attempt owner runtime image publish run. The build run must expose the same
PR number, exact head SHA and same-repository head/base IDs in GitHub metadata
and exactly one `preview-live-bundle-<sha>` artifact.
GitHub's artifact SHA-256 must match before extraction; the GHCR manifest digest
comes from the canonical publisher's successful job, not the current image tag.
The publisher commit must remain an ancestor of protected main and contain the
pinned, audited runtime publisher workflow. Unlike general label handling, smoke
requires the originating and triggering actors to be the owner.
If GitHub omits this provenance or the publisher logs have expired, stop rather
than using a tag, unverified download, or guessed mapping. The protected build can run with
live deployment disarmed. Do not select or start a Codespace.

The smoke verifies the archive and static FR4426/CAG fixture, starts the existing
preview runtime image with Docker networking disabled, and runs its real
`prepare` action. That action starts disposable PostgreSQL/PostGIS and the actual
bundle JAR with both providers off, resolves CAG, then verifies one exact FR4426
record and two date-only rows without flight numbers. The container is removed at
exit. No production config, API keys, paid reservation, public tunnel or runtime
activation is involved. Record the successful run URL and its exact logged digests;
a checked-in procedure or passing synthetic tests is not a successful boot.

## Optional Gemini text import

For an owner-reviewed live session only, configure a dedicated restricted
TRIPVENTORY_GEMINI_API_KEY secret and set TRIPVENTORY_PREVIEW_GEMINI=true in
the protected tripventory-preview environment. Keep it off for flight-only
sessions. Verify external quotas before enabling. The reviewed backend can
read both keys. Use invented text only. An enabled session with a missing
or malformed key fails before VM creation. Seed, smoke and ordinary preview
stay offline with respect to both providers. This option does not change
the approved flight window, one-call journey budget or session lifetime.
