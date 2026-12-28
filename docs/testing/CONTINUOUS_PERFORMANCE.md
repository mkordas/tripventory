# Continuous performance comparison

The **Continuous performance comparison** PR check evaluates every PR, running benchmarks only for affected inputs
on a standard Linux GitHub-hosted runner. Open the job summary for the exact base and proposed
merge SHA, selected suites, timings, deltas and verdicts. Raw paired measurements and logs are
retained for seven days. No AI, secrets, paid service or external benchmark store is needed.

- Exact first parent of the tested PR merge versus that merge; separate checkouts, one runner,
  JDK 21, sequential test tasks, fresh test processes, no cached test results. Existing exact-merge
  reuse on Ready remains unchanged.
- Compare complete tracked trees before overlaying the harness. Backend source changes and the
  isolated shared Wrapped/motion domains select the backend suite; Explore and any other
  shared/build/harness or unclassified input select both suites. Frontend source, screenshot
  selectors and documentation alone do not affect these JVM/PostGIS benchmarks. Additions,
  deletions and file-mode changes count. Scope inputs and decisions are retained in scope.json.
  No outer workflow path filter can bypass the exact-tree policy. Unaffected PRs skip JDK/Gradle setup.
  The live CI waiter requires this workflow for every PR; the check itself records explicit N/A.
  There is no separate REST changed-file scope calculation or 3,000-file limit in the waiter.
  Excluded suites are reported as not measured, never as passing measurements.
  Ordinary full JVM verification (including nightly) retains both suites and all correctness tests.
- Explore retains its 20k-place fixture and correctness checks. Warm the same index with 30
  iterations of each query shape; measure 100 balanced interleaved viewport/global samples
  before warming and timing 100 index builds separately. Measure 15 fresh-index/fresh-state first
  uses of each query shape independently (30 builds); these p50 metrics are gated too.
  Result checks occur outside timing. First-use is on a warm JVM, not process/device startup.
  Backend retains its 200k alias fixture, 100 samples and now 30 warmup reads.
  Both suites log raw samples, p25/p75, p50 and p95. The established relative gates are Explore p50
  and backend p95; companion percentiles are diagnostic. Explore's existing generous absolute
  ceilings now apply to p95 rather than a single sample. Local backend p95 must stay below 50 ms.
  Under #1165, hosted Tripventory CI temporarily allows Overview p95 below 60 ms.
  Hosted paired comparisons use the same 60 ms limit for Overview and for the three
  period analytics reads (lifetime, year.compare, items) on both revisions. Period
  analytics still has a direct absolute assertion per run. Other backend limits stay at 50 ms.
- The paired runner uses the same candidate benchmark sources on both revisions when different.
  Correctness/index assertions are always strict. Missing, skipped, failed or incompatible baseline
  or candidate results block the comparison (changed harness incompatible with baseline is
  `BASELINE_NOT_COMPARABLE`).
- Four balanced pairs (AB, BA, BA, AB). Three of four material regressions (>30% and >=1 ms)
  or new paired backend budget breaches trigger exactly two predeclared confirmation pairs
  (BA, AB). All six pairs are retained; hard relative regression requires five of six material
  regressions and a median ratio >1.30. A new absolute breach requires five of six pairs to
  cross from below the metric limit to at least that limit. One outlier cannot veto confirmation; median delta
  >10% warns and other mixed evidence is inconclusive. Ordinary CI's absolute gate stays strict.
- On changes to the comparison script or Explore benchmark harness, run separate real A/A and
  controlled A/B calibration on identical candidate revisions. A/B adds an actual temporary
  delay to the global Explore query (50% of A/A baseline p50, minimum 1.5 ms) in a disposable
  worktree; the target metric must fail the normal gate. Restore the source even on failure.
  Calibration is not PR comparison evidence. Both phases retain raw results, verdicts and elapsed
  seconds; ordinary comparisons also report runtime so scope savings can be measured.
- No retry-until-green, fixture reduction, threshold increase or removal of correctness assertions.
  Investigate noisy/inconclusive results using the raw distribution and pair artifacts; hosted
  runner measurements are not native/device qualification.

Local reproduction (requires two distinct disposable checkouts, JDK 21 and Docker):
`python3 scripts/performance_compare.py /path/to/base /path/to/candidate /tmp/perf-results`.
This defaults to both suites, including deliberate A/A calibration with identical revisions.
Append `--affected` to reproduce PR selection, or `--scope-only` to write the scope without running Gradle.
For calibration, use `--calibrate` with two clean disposable checkouts of the **same** SHA and a new
output directory; it runs the shared suite only and temporarily mutates the second checkout. This may modify the baseline's benchmark sources
and removes old test results in both checkouts. Do not use a checkout with uncommitted work.

Policy unit tests: `python3 -m unittest discover -s scripts/tests -p test_performance_compare.py`.
