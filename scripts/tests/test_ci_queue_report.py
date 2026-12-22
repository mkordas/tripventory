import datetime as dt
import importlib.util
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location("queue_report", Path(__file__).resolve().parents[1] / "ci-queue-report.py")
report = importlib.util.module_from_spec(spec)
spec.loader.exec_module(report)


class QueueReportTest(unittest.TestCase):
    def test_queue_and_execution_separated_and_queued_placeholder_not_counted(self):
        created = "2026-12-22T21:00:00Z"
        base = dict(id=1, name="render", status="completed", created_at=created,
                    started_at="2026-12-22T21:15:00Z", completed_at="2026-12-22T21:18:00Z", runner_name="runner")
        queued = dict(base, id=2, status="queued", started_at=created, completed_at=None, runner_name="")
        skipped = dict(base, id=3, conclusion="skipped")
        running = dict(base, id=4, status="in_progress", completed_at=None)
        now = dt.datetime.fromisoformat("2026-12-22T21:20:00+00:00")
        self.assertEqual(list(report.rows([{"jobs": [base, queued, skipped]}, {"jobs": [base, running]}], now)),
                         [("render", "completed", 900, 180), ("render", "queued", 1200, None), ("render", "in_progress", 900, 300)])

    def test_missing_and_invalid_intervals_are_unknown(self):
        self.assertIsNone(report.duration(None, None))
        self.assertIsNone(report.duration(report.timestamp("2026-12-22T21:00:01Z"), report.timestamp("2026-12-22T21:00:00Z")))
