# Exact PR conflict matrix

Use one tab-separated row per open PR: PR number, full PR HEAD SHA, full target
branch tip SHA. Include drafts. Refresh that snapshot if a branch moves; do not
substitute a tested integration SHA for a PR HEAD.

```sh
python3 scripts/pr-merge-matrix.py /tmp/pr-snapshot.tsv
python3 scripts/pr-merge-matrix.py /tmp/pr-snapshot.tsv --focus-pr 658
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

When GitHub explicitly reports throttling (HTTP 429, or HTTP 403 with a rate-limit
message), stop polling through that client. Use an already authorized GitHub
connector or authenticated `gh`, if available; otherwise wait for GitHub's retry
or reset time. Do not retry an ordinary permission-denied 403. With an earlier
roster and the exact objects already on disk, the matrix can still diagnose that
snapshot. Record which refs were checked and leave current hosted mergeability
pending. Fetch current PR refs and required checks through the approved path
before any write; neither an old roster nor a clean local tree is a hosted pass.

Run in a checkout with the snapshot's Git objects. The command does not fetch,
change branches, write the index, or modify refs; Git may store temporary merge
trees as objects. It tests each PR against its exact base and tests same-base
pairs sharing a changed path. It reports omitted pairs separately, and missing
objects or timeouts as pending, not clean. `missing-merge-base` means Git did not find
shared ancestry in this checkout. Check the target ref and deepen a shallow clone
if appropriate; do not allow unrelated histories to turn this result into a pass.
Obtain missing objects before claiming an omitted or pending pair was checked. This is a text-merge diagnostic, not CI
or proof that independently merging changes preserve both behaviours.

For a shallow checkout already holding both exact tips, use GitHub’s compare of
those **full SHAs** to recover the common commit without deepening both branches.
Fetch only that commit, then use an explicit base for a one-off diagnosis:

```sh
common=$(gh api "repos/$repo/compare/$base...$head" --jq .merge_base_commit.sha)
[[ "$common" =~ ^[0-9a-f]{40}$ ]] || exit 1
git fetch --depth=1 --no-tags origin "$common"
git merge-tree --write-tree --merge-base="$common" "$base" "$head"
```

This is a base-vs-PR diagnostic; use a full graph for ambiguous ancestry or peer
merges. Missing commits/objects remain pending. A clean tree is not CI evidence.

For several PRs sharing one shallow object store, collect the verified full SHAs
first and fetch them in one command before comparing. Two
concurrent shallow fetches (including from linked worktrees) can race on the
shared shallow file. `fatal: shallow file has changed since we read it` is a
local fetch race, not a PR conflict. Finish the active fetch and retry the missing
objects once, then rerun the comparison with the same verified SHAs.

Use `--focus-pr` after a single PR moves or its conflict is repaired. Keep the
same snapshot of peers, refreshed for any moved refs. The command then checks
only that PR against its base and same-base overlapping peers. Other-base peers
count as omitted; their path lists are not read. It does not recheck the rest of
the queue.

### Verify an exact commit's recorded parents

In a shallow repository, `git show -s --format=%P` may print no parents for a
boundary commit that has parents in its stored object. If a reviewed operation
expects one exact parent, verify the commit's header instead of interpreting
that blank output as a root commit or repeating the fetch:

```sh
git --no-replace-objects cat-file commit "$head" | sed -n '/^$/q; s/^parent //p'
```

The global option ensures local replacement refs do not substitute another object.
Compare every returned parent with the expected full SHA(s). A parent header
alone does not prove that the local parent object is available, nor that it is
the live target branch tip; check both separately before using a merge result.
