# Exact PR conflict matrix

Use one tab-separated row per open PR: PR number, full PR HEAD SHA, full target
branch tip SHA. Include drafts. Refresh that snapshot if a branch moves; do not
substitute a tested integration SHA for a PR HEAD.

```sh
python3 scripts/pr-merge-matrix.py /tmp/pr-snapshot.tsv
python3 scripts/tests/test_pr_merge_matrix.py
```

For a baseline inventory without per-PR commit lookups, use the roster mode:
```sh
python3 scripts/pr-head-age.py --roster-only > /tmp/pr-roster.json &&
  jq -r '.prs[] | [.number, .head, .base_sha] | @tsv' /tmp/pr-roster.json > /tmp/pr-snapshot.tsv
```
This includes drafts and resolves each live target branch once, independently of
any older base metadata returned with individual pull requests. The paginated
roster and later ref reads are not atomic. Refresh live state before a write.

Run in a checkout with the snapshot's Git objects. The command does not fetch,
change branches, write the index, or modify refs; Git may store temporary merge
trees as objects. It tests each PR against its exact base and tests same-base
pairs sharing a changed path. It reports omitted pairs separately, and missing
objects or timeouts as pending, not clean. Obtain missing objects before claiming
an omitted or pending pair was checked. This is a text-merge diagnostic, not CI
or proof that independently merging changes preserve both behaviours.
