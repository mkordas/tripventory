# Privacy in fixtures and logs

## Synthetic fixtures (required)
- E-mail addresses: reserved domains only: `example.com`, `example.org`, `example.net`, `*.example`, `*.test`, `*.invalid`, `localhost`.
- Booking references: six characters starting with `ABC`, `XYZ`, `TST`, `EXA`, `SYN` or `DEM`, for example `ABC123`.
- Share tokens: `tvs_snap_` followed by 43 characters containing `SYNTH`, `EXAMPLE` or `TEST`.
- Names and phone numbers in fixtures are invented. Do not copy them from production data, screenshots or support tickets.

## Scanner
- `scripts/privacy-scan.py --base <rev>` runs in the digest check (CI and `check-digest.sh`) and locally through `CHECK_BASE`. It is a guard against accidental personal data in what a PR adds. It is not a comprehensive secret scanner.
- Coverage of `<rev>..HEAD`: every non-merge commit against its own parent (including commits reached through merged branches, nested merges included); each merge against its first parent (so a value introduced by a conflict resolution is reported); each commit message; each file name a commit touches, including renames to a new name. A value added in an intermediate commit is reported even if a later commit removes it.
- Detected: e-mail addresses on non-reserved domains, after decoding percent-encoding (repeated), HTML entities, `\uXXXX` escapes, fullwidth forms, zero-width and soft-hyphen characters; booking references with a digit after `PNR` or a reference word (`booking reference`, `confirmation number`, `code`, `kod` and similar, 5 to 12 characters; `_` and `-` join identifiers, so `PNR_TABLE2` is not a reference); `tvs_snap_` share tokens without a synthetic marker. Kotlin label qualifiers (`this@…`, `return@…`) are not addresses unless their domain ends in a common top-level domain such as `.com`.
- Not detected: values that are already on `<rev>`; deleted lines; binary files; coordinates; letter-only references; bare numbers after `confirmation` without a reference word; `PNR_`/`PNR-` joined codes; encodings beyond those listed. A reviewer still reads the diff.
- Output: `FAIL privacy commit <sha> line <n> <kind> (value length N)`, or `commit <sha> file name`. It never prints a value, a file path or a file name. Use `git show <sha>` to locate the commit.
- Shallow clones: CI checks out the PR head and fetches 100 commits plus `origin/main`, so the full repository history is not needed. If a shallow boundary commit lies inside `<rev>..HEAD`, or the merge base is missing, the scanner exits 3 (history incomplete) instead of passing. Known gaps: a Kotlin label qualifier (a class or label name after `this@`) is exempt when the name's last dotted part is not a common TLD, so a personal address on such a domain can be missed; file names introduced only by a merge resolution are not scanned. `scripts/check-digest.sh` then deepens both `origin/main` and the PR head by 100 commits per step, at most four steps, and fails explicitly with exit 3 if the history is still incomplete. Exit 2 means the base is unresolvable, the diff output is not understood, or the allow file is invalid.
- Cost: about 0.1 s for a representative PR (12 commits, 3 files of 200 lines each) on a depth-100 clone. A branch with a long history costs more only in its own commits.
- Allowed values (platform noreply addresses) go in `scripts/privacy-scan-allow.txt`, one regular expression per line. Rules come from the base revision. A branch may add entries to its own allow file only if each new line is an exact sample literal of the form `` `?this@<domain>`` or `` `?super@<domain>`` with escaped dots; any other new line fails the scan (exit 2), so a branch cannot allow arbitrary personal values. Built-in platform rules always apply. Reviewers approve each entry. Known limitation: a real mailbox whose local part is literally `this` or `super`, written in code-span form, would be accepted from a branch.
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
