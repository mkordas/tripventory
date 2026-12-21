# Privacy in fixtures and logs

## Synthetic fixtures (required)
- E-mail addresses: reserved domains only: `example.com`, `example.org`, `example.net`, `*.example`, `*.test`, `*.invalid`, `localhost`.
- Booking references: six characters starting with `ABC`, `XYZ`, `TST`, `EXA`, `SYN` or `DEM`, for example `ABC123`.
- Share tokens: `tvs_snap_` followed by 43 characters containing `SYNTH`, `EXAMPLE` or `TEST`.
- Names and phone numbers in fixtures are invented. Do not copy them from production data, screenshots or support tickets.

## Scanner
- CI initially observes: findings warn and are nonblocking; an invalid scan or incomplete history still fails rather than looking clean. Existing agent-context digest checks run on the integration checkout; a separate step scans the exact PR head with its exact base. Run `scripts/privacy-scan.py --base <rev> --observe` locally for equivalent reporting; omit `--observe` for a blocking local check.
- Before enabling enforcement, review findings and exceptions after the first three working days or ten assessed PRs (whichever is later). Do not enable it by elapsed time, PR metadata or an environment switch. Use a separate owner-approved change after reviewing false positives, missed observations and cost.
- Coverage of `<rev>..HEAD`: every non-merge commit against its parent, additions and names introduced by a merge resolution (different from every parent), commit messages, author and committer identities, and changed file names. Intermediate additions remain visible to the scan even when a later commit removes them.
- Detected: e-mail addresses on non-reserved domains, after decoding percent-encoding (repeated), HTML entities, `\uXXXX` escapes, fullwidth forms, zero-width and soft-hyphen characters; booking references with a digit after `PNR` or a reference word (`booking reference`, `confirmation number`, `code`, `kod` and similar, 5 to 12 characters; `_` and `-` join identifiers, so `PNR_TABLE2` is not a reference); `tvs_snap_` share tokens without a synthetic marker. Kotlin label qualifiers (`this@…`, `return@…`) are not addresses unless their domain ends in a common top-level domain such as `.com`.
- Not detected: values that are already on `<rev>`; deleted lines; binary files; coordinates; letter-only references; bare numbers after `confirmation` without a reference word; `PNR_`/`PNR-` joined codes; encodings beyond those listed. A reviewer still reads the diff.
- Output: `WARN privacy` in observation; strict mode emits `FAIL privacy commit <sha> line <n> <kind> (value length N)`, or `commit <sha> file name`. It never prints a value, a file path or a file name. Use `git show <sha>` to locate the commit.
- Shallow clones: CI checks out the PR head and fetches 100 commits plus `origin/main`, so the full repository history is not needed. If a shallow boundary commit lies inside `<rev>..HEAD`, or the merge base is missing, the scanner exits 3 (history incomplete) instead of passing. Known gaps: a Kotlin qualifier (a camel-case label, or a capitalised class name followed by a member, after `this@`) is exempt, so a real address on a capitalised domain with an uncommon longer TLD can be missed; the exception table and the scanner are protected only on the base branch, so the one-time bootstrap relies on review of its table; standard binary content is not scanned; its file names are still considered. `scripts/check-privacy-diff.sh` then deepens both `origin/main` and the PR head by 100 commits per step, at most four steps, and fails explicitly with exit 3 if the history is still incomplete. Exit 2 means the base is unresolvable, the diff output is not understood, or decoding does not settle.
- Cost: about 0.1 s for a representative PR (12 commits, 3 files of 200 lines each) on a depth-100 clone. A branch with a long history costs more only in its own commits.
- Authority: the scanner and its exception table (`scripts/privacy-exceptions.json`) are read from the base branch. `scripts/check-privacy-diff.sh` runs the base copy of the scanner, so a candidate branch cannot change what is detected or authorise its own data. Platform noreply addresses are built in and always exempt.
- Exceptions: each entry binds one exact line: its full commit SHA, its location (`message`, `author`, `line` or `name`), its path and the SHA-256 of the line's text, with a reviewed note. An entry stores no value, so the table cannot leak one. A new commit has a new SHA and gets no exception.
- Bootstrap: while the base has no scanner, the candidate's table is used once, and the run prints `NOTICE bootstrap`. That path is a reviewed maintenance change. Once the scanner is on the base branch, the table changes only through the base branch.
- Enforcement changes: a range that changes the scanner, its table, the workflow, observation wrapper or its tests prints `NOTICE enforcement files change`, and the change takes effect after merge.
- `--candidates` prints each finding's line identity (commit, location, path, digest, kind, length) to review before writing an entry. It never prints a value.
- Historical placeholders: the commits of this PR contain verified synthetic test tokens and Kotlin code samples. Their exact lines are listed in `scripts/privacy-exceptions.json`. A new sample must use a reserved domain (for example `example.com`), which needs no entry.
- The scanner's test file is scanned like any other file. Its fixtures use reserved domains or are built from fragments, so no real-looking literal appears in it.

## Adversarial tests for redaction
Any logic that removes or masks personal data needs a table of leaking forms: percent-encoded and Unicode variants, separators and quotes, mixed case, labels in English and Polish, and a concurrency check. Ordinary text that must survive (UUIDs, class names, stack frames) is tested too.

## Removing committed personal data from an agent's own branch
1. Confirm the branch is an agent-owned, unmerged PR branch. Never touch main, shared or merged branches.
2. Do not copy the sensitive value into backup refs, artifacts or notes. Coordinate with an owner before a history rewrite.
3. Rewrite only the PR range (`<base>..HEAD`), replacing the value in content, and verify exact-string absence in every commit, in commit messages and in the final tree.
4. Push with a lease pinned to the observed remote SHA: `git push --force-with-lease=refs/heads/<branch>:<observed-sha> origin HEAD:refs/heads/<branch>`. A rejected push means someone else changed the branch; stop and re-read it.
5. Check PR comments, reviews, CI logs and artifacts for the value, and report any residual exposure.
6. Rerun the affected checks on the rewritten head.

Residual exposure is not removed by a rewrite: old commit SHAs and cached artifacts can remain reachable for a time. Sensitive-data removal beyond the repository needs the hosting provider's support process.
