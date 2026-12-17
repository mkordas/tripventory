# Continuous performance comparison

The **Continuous performance comparison** PR check runs on relevant shared/backend/build changes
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
  Excluded suites are reported as not measured, never as passing measurements.
  Ordinary full JVM verification (including nightly) retains both suites and all correctness tests.
- Explore retains its 20k-place fixture and correctness checks. Warm the same index with 30
  iterations of each query shape; measure 100 balanced interleaved viewport/global samples
  before warming and timing 100 index builds separately. Result checks occur outside timing.
  Backend retains its 200k alias fixture, 100 samples and now 30 warmup reads.
  Both suites log raw samples, p25/p75, p50 and p95. The established relative gates are Explore p50
  and backend p95; companion percentiles are diagnostic. Explore's existing generous absolute
  ceilings now apply to p95 rather than a single sample. Ordinary backend p95 must still be <50 ms.
- The paired runner uses the same candidate benchmark sources on both revisions when different.
  Correctness/index assertions are always strict. Missing, skipped, failed or incompatible baseline
  or candidate results block the comparison (changed harness incompatible with baseline is
  `BASELINE_NOT_COMPARABLE`).
- Four balanced pairs (AB, BA, BA, AB). A candidate hard regression (>30% and >=1 ms slower
  in every pair) or new 50 ms backend breach triggers exactly two predeclared confirmation pairs
  (BA, AB). All six pairs are retained; the original finding is shown even if subsequent evidence
  is mixed. A hard regression requires corroboration in every measured pair. Median delta >10%
  warns; mixed evidence is inconclusive. A new absolute breach requires every baseline to meet
  and every candidate to miss 50 ms. Ordinary CI's absolute gate stays strict.
- No retry-until-green, fixture reduction, threshold increase or removal of correctness assertions.
  Investigate noisy/inconclusive results using the raw distribution and pair artifacts; hosted
  runner measurements are not native/device qualification.

Local reproduction (requires two distinct disposable checkouts, JDK 21 and Docker):
`python3 scripts/performance_compare.py /path/to/base /path/to/candidate /tmp/perf-results`.
This defaults to both suites, including deliberate A/A calibration with identical revisions.
Append `--affected` to reproduce PR selection. This may modify the baseline's benchmark sources
and removes old test results in both checkouts. Do not use a checkout with uncommitted work.

Policy unit tests: `python3 -m unittest discover -s scripts/tests -p test_performance_compare.py`.
