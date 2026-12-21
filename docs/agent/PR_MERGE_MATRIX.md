# Exact PR conflict matrix

Use one tab-separated row per open PR: PR number, full PR HEAD SHA, full target
branch tip SHA. Include drafts. Refresh that snapshot if a branch moves; do not
substitute a tested integration SHA for a PR HEAD.

```sh
python3 scripts/pr-merge-matrix.py /tmp/pr-snapshot.tsv
python3 scripts/pr-merge-matrix.py /tmp/pr-snapshot.tsv --focus-pr 658
python3 scripts/tests/test_pr_merge_matrix.py
```

Run in a checkout with the snapshot's Git objects. The command does not fetch,
change branches, write the index, or modify refs; Git may store temporary merge
trees as objects. It tests each PR against its exact base and tests same-base
pairs sharing a changed path. It reports omitted pairs separately, and missing
objects or timeouts as pending, not clean. `missing-merge-base` means Git did not find
shared ancestry in this checkout. Check the target ref and deepen a shallow clone
if appropriate; do not allow unrelated histories to turn this result into a pass.
Obtain missing objects before claiming an omitted or pending pair was checked. This is a text-merge diagnostic, not CI
or proof that independently merging changes preserve both behaviours.

Use `--focus-pr` after a single PR moves or its conflict is repaired. Keep the
same snapshot of peers, refreshed for any moved refs. The command then checks
only that PR against its base and same-base overlapping peers. Other-base peers
count as omitted; their path lists are not read. It does not recheck the rest of
the queue.
