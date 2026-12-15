# Continuous performance comparison

The **Continuous performance comparison** PR check runs on relevant shared/backend/build changes
on a standard Linux GitHub-hosted runner. Open the check's job summary for the base and proposed
merge SHA, metric-level timings, deltas and verdicts. Raw paired measurements and logs are retained
for seven days. No AI, secrets, paid service or external benchmark store is needed.

- Exact PR base SHA versus the GitHub proposed merge, not a moving main branch or historical runner.
- Separate checkouts; one runner, JDK 21, sequential test tasks, three fixed pairs (base/PR,
  PR/base, base/PR). Fresh test processes, warmups, 200k alias fixture, no cached test results.
- Reuse the TV-273/TV-282 backend p95 checks and 20k-place ExploreIndex median timings.
  Existing absolute budgets, correctness and index assertions remain in normal CI. In the paired
  run only, backend timing assertions are recorded rather than thrown; the comparison evaluates
  the same 50 ms threshold over all pairs. Correctness/index assertions are always strict.
- Copy only the candidate's two benchmark test sources to the baseline when they differ, to keep
  the test workload comparable, including the first rollout. Review changes to benchmark fixtures,
  their supporting code, datasets and dependencies independently. If the harness cannot run on the
  old code, the baseline is inconclusive, never a relative pass.
- A hard relative regression requires all three paired runs to be >30% and >=1 ms slower.
  A median delta >10% is a warning; mixed large changes or large relative changes below the
  absolute floor are inconclusive. A newly breached 50 ms backend budget fails if all base runs
  meet it and all PR runs miss it. Existing or intermittent budget breaches are explicitly reported
  with counts, without suppressing a relative regression. Failed/skipped/missing candidate results fail the check.
  A failed baseline is advisory and explicit; the normal candidate checks still apply.
- No retry-until-green; investigate noisy/inconclusive results or rerun the entire comparison
  without discarding earlier evidence. Do not raise limits, shrink fixtures, or remove metrics
  to fix a regression. The thresholds are initial conservative policy, not hardware qualification.
- Hosted runner results are regression evidence only. Native rendering, production load and
  device qualification require separate environments. Existing nightly CI is unchanged.

Local reproduction (requires two distinct disposable checkouts, JDK 21 and Docker):
`python3 scripts/performance_compare.py /path/to/base /path/to/candidate /tmp/perf-results`.
This may modify the baseline's two benchmark test sources and removes old test results in both
checkouts. Do not use a checkout with uncommitted work.

Policy unit tests: `python3 -m unittest discover -s scripts/tests -p test_performance_compare.py`.
