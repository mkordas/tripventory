# Privacy in fixtures and logs

## Synthetic fixtures (required)
- E-mail addresses: reserved domains only: `example.com`, `example.org`, `example.net`, `*.example`, `*.test`, `*.invalid`, `localhost`.
- Booking references: six characters starting with `ABC`, `XYZ`, `TST`, `EXA`, `SYN` or `DEM`, for example `ABC123`.
- Share tokens: `tvs_snap_` followed by 43 characters containing `SYNTH`, `EXAMPLE` or `TEST`.
- Names and phone numbers in fixtures are invented. Do not copy them from production data, screenshots or support tickets.

## Scanner
- `scripts/privacy-scan.py --base <rev>` runs in the digest check (CI and `check-digest.sh`) and locally through `CHECK_BASE`. It scans every commit in `<rev>..HEAD`: the added lines of each non-merge commit against its own parent (including commits reached through a merged branch), the first-parent diff of each merge, each commit message and each file name. A value added in an intermediate commit is reported even if a later commit removes it.
- CI checks out the PR head, not the synthetic merge ref, and fetches 100 commits plus `origin/main`. If the merge base is not in that history, the scan fails closed (exit 2).
- Detected: e-mail addresses on non-reserved domains, after decoding percent-encoding (repeated), HTML entities, `\uXXXX` escapes, fullwidth forms and zero-width characters; booking references with a digit after `PNR` or a reference word (`booking reference`, `confirmation number`, `code`, `kod` and similar, 5 to 12 characters); `tvs_snap_` share tokens without a synthetic marker. Kotlin qualifiers (`this@Class`) are not addresses.
- Not detected: deleted lines; binary files; coordinates; letter-only references; bare numbers after `confirmation` without a reference word; values already on `<rev>`; encodings beyond those listed. A reviewer still reads the diff.
- It prints the location, kind and length of a finding, never the value, including for file names. Cost: about 0.06 s on this repository for a small branch.
- Allowed values (platform noreply addresses) go in `scripts/privacy-scan-allow.txt`, one regular expression per line. Rules come from the base revision, so a change cannot allow its own values; the file is taken from HEAD only while the base has none. Reviewers approve each entry.
- The scanner's test file is exempt, so it can name sample values; the scanner and allow file are scanned.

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
