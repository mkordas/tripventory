import importlib.util
from pathlib import Path
import unittest

SPEC = importlib.util.spec_from_file_location(
    "budget", Path(__file__).resolve().parents[1] / "preview-live-budget.py",
)
BUDGET = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(BUDGET)
NOW = 100 * BUDGET.DAY


def ledger(*entries):
    return {"schema": 1, "reservations": list(entries)}


def entry(index, timestamp):
    return {"run_id": str(index), "reserved_at": timestamp,
            "expires_at": timestamp + BUDGET.LIFETIME, "calls": 1}


class PreviewLiveBudgetTest(unittest.TestCase):
    def test_new_reservation_and_retry_from_same_github_run(self):
        actual = BUDGET.reserve(ledger(), "101", NOW)
        self.assertEqual(actual, ledger(entry(101, NOW)))
        with self.assertRaisesRegex(BUDGET.Denied, "already holds"):
            BUDGET.reserve(actual, "101", NOW + BUDGET.WINDOW + BUDGET.DAY)

    def test_daily_bound_counts_latest_possible_provider_call(self):
        before = ledger(entry(99, NOW - BUDGET.DAY), entry(100, NOW - 1))
        with self.assertRaisesRegex(BUDGET.Denied, "exhausted"):
            BUDGET.reserve(before, "101", NOW)
        at_boundary = ledger(entry(99, NOW - BUDGET.DAY - BUDGET.LIFETIME), entry(100, NOW - 1))
        actual = BUDGET.reserve(at_boundary, "101", NOW)
        self.assertEqual(actual["reservations"][-1], entry(101, NOW))

    def test_window_counts_all_reserved_calls_across_fresh_codenames(self):
        entries = [entry(i, NOW - ((i + 1) // 2 + 1) * BUDGET.DAY) for i in range(1, 51)]
        self.assertEqual(sum(r["calls"] for r in entries), 50)
        with self.assertRaisesRegex(BUDGET.Denied, "exhausted"):
            BUDGET.reserve(ledger(*entries), "101", NOW)
        entries[-1] = entry(50, NOW - BUDGET.WINDOW - BUDGET.LIFETIME)
        self.assertEqual(BUDGET.reserve(ledger(*entries), "101", NOW)["reservations"][-1], entry(101, NOW))

    def test_malformed_missing_duplicate_or_future_ledger_fails_closed(self):
        for bad in (None, {}, {"schema": True, "reservations": []}, ledger(entry(1, NOW + 1)),
                    ledger(entry(1, NOW - 2), entry(1, NOW - 1)),
                    ledger(dict(entry(1, NOW - 2), expires_at=NOW)),
                    ledger(dict(entry(1, NOW - 2), calls=True))):
            with self.subTest(bad=bad), self.assertRaises(BUDGET.Denied):
                BUDGET.reserve(bad, "101", NOW)
        with self.assertRaises(BUDGET.Denied):
            BUDGET.unique_fields([("schema", 1), ("schema", 2)])


if __name__ == "__main__":
    unittest.main()
