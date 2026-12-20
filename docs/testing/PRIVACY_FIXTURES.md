# Privacy in fixtures and logs

## Synthetic fixtures (required)
- E-mail addresses: reserved domains only: `example.com`, `example.org`, `example.net`, `*.example`, `*.test`, `*.invalid`, `localhost`.
- Booking references: six characters starting with `ABC`, `XYZ`, `TST`, `EXA`, `SYN` or `DEM`, for example `ABC123`.
- Share tokens: `tvs_snap_` followed by 43 characters containing `SYNTH`, `EXAMPLE` or `TEST`.
- Names and phone numbers in fixtures are invented. Do not copy them from production data, screenshots or support tickets.

## Scanner
- `scripts/privacy-scan.py --base <rev>` scans added lines of `<rev>...HEAD`. It runs in the digest check (CI and `check-digest.sh`) and in local preflight through `CHECK_BASE`.
- It prints the location and kind of a finding, never the value.
- Repository metadata that looks personal but is not (platform noreply addresses) goes in `scripts/privacy-scan-allow.txt`, one regular expression per line. Reviewers approve each entry.
- The scanner and its tests are exempt, so they can name sample values.

## Adversarial tests for redaction
Any logic that removes or masks personal data needs a table of leaking forms: percent-encoded and Unicode variants, separators and quotes, mixed case, labels in English and Polish, and a concurrency check. Ordinary text that must survive (UUIDs, class names, stack frames) is tested too.

## Removing committed personal data from an agent's own branch
1. Confirm the branch is an agent-owned, unmerged PR branch. Never touch main, shared or merged branches.
2. Keep a local backup ref.
3. Rewrite only the PR range (`<base>..HEAD`), replacing the value in content, and verify exact-string absence in every commit, in commit messages and in the final tree.
4. Push with a lease pinned to the observed remote SHA: `git push --force-with-lease=refs/heads/<branch>:<observed-sha> origin HEAD:refs/heads/<branch>`. A rejected push means someone else changed the branch; stop and re-read it.
5. Check PR comments, reviews, CI logs and artifacts for the value, and report any residual exposure.
6. Rerun the affected checks on the rewritten head.

Residual exposure is not removed by a rewrite: old commit SHAs and cached artifacts can remain reachable for a time. Sensitive-data removal beyond the repository needs the hosting provider's support process.
