import collections
import contextlib
import io
import json
import tempfile
import types
from unittest.mock import patch
from urllib.error import HTTPError
import importlib.util
import pathlib
import unittest

PATH = pathlib.Path(__file__).resolve().parents[1] / "private-demo-import.py"
SPEC = importlib.util.spec_from_file_location("private_demo_import", PATH)
demo = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(demo)


class DemoImportTest(unittest.TestCase):
    def test_exact_day_and_open_ended_timing_remain_explicit(self):
        self.assertEqual({"precision": "EXACT_DAY", "semantics": "POINT",
                          "startsOn": "2020-03-01", "endsOn": "2020-03-01"},
                         demo.story_time({"value": "2020-03-01"}))
        partial = {"precision": "OPEN_ENDED", "semantics": "WINDOW",
                   "startsOn": "2020-03-01", "approximate": True}
        self.assertEqual(partial, demo.story_time(partial))
        with self.assertRaises(ValueError):
            demo.story_time({"value": "2020-03-01", "endsOn": "2020-03-02"})
        with self.assertRaises(ValueError):
            demo.story_time({"precision": "MONTH", "startsOn": "2020-03-01"})
        with self.assertRaises(ValueError):
            demo.story_time({"precision": "DATE_RANGE", "startsOn": "2020-03-03", "endsOn": "2020-03-01"})
        month = {"precision": "MONTH", "semantics": "WINDOW", "startsOn": "2020-02-01", "endsOn": "2020-02-29"}
        self.assertEqual(month, demo.story_time(month))

    def test_confirmed_journey_preserves_order_date_ambiguity_and_mode(self):
        source = {
            "id": "SYNTH-journey", "title": "Synthetic journey", "orderMode": "PARTIAL", "notes": "OMIT",
            "visits": [{"id": "SYNTH-stop", "place": {"type": "CITY", "name": "Example", "countryCode": "ZZ"},
                        "time": {"value": "2020-03-03"}, "notes": "OMIT"}],
            "legs": [{"id": "SYNTH-leg", "travelMode": "HELICOPTER", "notes": "OMIT",
                      "time": {"precision": "DATE_RANGE", "startsOn": "2020-03-01", "endsOn": "2020-03-03",
                               "semantics": "WINDOW", "approximate": True}}],
            "orderEdges": [{"before": "SYNTH-leg", "after": "SYNTH-stop"}],
        }

        def convert():
            return demo.journey_payload(source, lambda p: "11111111-1111-4111-8111-111111111111", collections.Counter())

        first = convert()
        self.assertEqual(first, convert())
        self.assertNotIn("OMIT", str(first))
        row = first["journeys"][0]
        self.assertEqual("EXACT_DAY", row["visits"][0]["time"]["precision"])
        self.assertEqual("2020-03-03", row["visits"][0]["time"]["endsOn"])
        leg = row["legs"][0]
        self.assertEqual("DATE_RANGE", leg["time"]["precision"])
        self.assertEqual("WINDOW", leg["time"]["semantics"])
        self.assertTrue(leg["time"]["approximate"])
        self.assertEqual("HELICOPTER", leg["travelMode"])
        self.assertEqual([{"beforeKey": leg["clientKey"], "afterKey": row["visits"][0]["clientKey"]}], row["orderEdges"])
        with self.assertRaises(ValueError):
            demo.journey_payload(source, lambda p: None, collections.Counter())
        source["orderEdges"][0]["after"] = "SYNTH-unknown"
        with self.assertRaises(KeyError):
            convert()

    def test_byair_replay_and_unknown_clock_precision(self):
        byair = demo.load_byair()
        row = ["ZZ123", "WAW", "LHR", "2020-03-01T10:00:00+01:00", "2020-03-01T12:00:00+00:00", "landed"]
        one = byair.payload(row)
        self.assertEqual(one, byair.payload(row))
        self.assertEqual("DATE_ONLY", one["flight"]["timePrecision"])
        self.assertEqual({"localDateTime": "2020-03-01"}, one["flight"]["departure"])
        self.assertEqual("COMPLETED", one["flight"]["status"])
        with self.assertRaises(RuntimeError):
            byair.validate([row, row])

    def test_operator_reconciles_replay_and_reports_overlap(self):
        class Api:
            base = "/api/v1/auth/sessions/demo"
            def __init__(self):
                self.flights = set()
                self.journeys = set()
                self.logged_out = 0

            def place(self, place):
                raise AssertionError("no synthetic places in this input")

            def call(self, method, path, body=None, exchange=False):
                if path == self.base:
                    return (200, {"accountId": "SYNTH-account"}) if method == "GET" else (204, None)
                if path == self.base + "/logout":
                    self.logged_out += 1
                    return 204, None
                if path.endswith("/manual"):
                    key = body["clientMutationId"]
                    if body["flight"]["flightNumber"] == "ZZ999":
                        raise HTTPError(path, 409, "overlap", {}, None)
                    created = key not in self.flights
                    self.flights.add(key)
                    return (201 if created else 200), {"id": key}
                self.assert_story(path)
                key = body["operationId"]
                replay = key in self.journeys
                self.journeys.add(key)
                return 200, {"createdJourneyIds": [key], "createdVisitIds": [], "replayed": replay}

            @staticmethod
            def assert_story(path):
                assert path == "/api/v1/stories/commit"

        with tempfile.TemporaryDirectory() as temp, patch.object(demo.sys.stdin, "isatty", return_value=True), \
                patch.object(demo.getpass, "getpass", return_value="SYNTH-code"):
            root = pathlib.Path(temp)
            args = types.SimpleNamespace(byair=root / "flights.json", tvx=root / "journey.json",
                                         account="SYNTH-account", check_only=False)
            row = ["ZZ123", "WAW", "LHR", "2020-03-01T10:00:00+01:00", "2020-03-01T12:00:00+00:00", "landed"]
            args.byair.write_text(json.dumps({"rows": [row]}))
            args.tvx.write_text(json.dumps({"format": "tripventory", "schemaVersion": "1.1",
                                            "journeys": [{"id": "SYNTH", "title": "Synthetic journey"}]}))
            api = Api()
            for group in ("accepted", "duplicate"):
                with contextlib.redirect_stdout(io.StringIO()) as output:
                    self.assertEqual(0, demo.run(args, api))
                self.assertEqual(1, json.loads(output.getvalue())["flights " + group])
                self.assertEqual(1, json.loads(output.getvalue())["journeys " + group])
            args.byair.write_text(json.dumps({"rows": [row, ["ZZ999", *row[1:]]]}))
            with contextlib.redirect_stdout(io.StringIO()) as output, contextlib.redirect_stderr(io.StringIO()):
                self.assertEqual(1, demo.run(args, api))
            self.assertEqual(1, json.loads(output.getvalue())["flights rejected"])
            self.assertEqual((1, 1, 3), (len(api.flights), len(api.journeys), api.logged_out))


if __name__ == "__main__":
    unittest.main()
