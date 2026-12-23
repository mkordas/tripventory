import copy
from datetime import datetime
import importlib.util
from pathlib import Path
import unittest

SPEC = importlib.util.spec_from_file_location(
    "fixture", Path(__file__).resolve().parents[1] / "preview-live-fixture-check.py",
)
FIXTURE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(FIXTURE)


def case():
    historical = {
        "clientMutationId": "11111111-1111-4111-8111-111111111111",
        "flight": {"flightNumber": None, "status": "COMPLETED", "timePrecision": "DATE_ONLY",
                   "departure": {"localDateTime": "2020-01-01"}, "arrival": {"localDateTime": "2020-01-01"}},
    }
    scheduled = {
        "clientMutationId": "22222222-2222-4222-8222-222222222222",
        "flight": {"flightNumber": "ZZ101", "originIata": "AAA", "destinationIata": "BBB", "status": "PLANNED",
                   "timePrecision": "EXACT_INSTANT",
                   "departure": {"localDateTime": "2026-01-02T22:10:00", "utcOffset": "+01:00"},
                   "arrival": {"localDateTime": "2026-01-03T00:40:00", "utcOffset": "+01:00"}},
    }
    return {
        "schema": 1, "manualFlight": scheduled, "syntheticFlights": [historical],
        "scheduledDepartureUtc": "2026-01-02T21:10:00Z", "scheduledArrivalUtc": "2026-01-02T23:40:00Z",
        "earliestPaidOpenUtc": "2026-01-02T18:10:00Z", "latestPaidOpenUtc": "2026-01-03T01:10:00Z",
        "expectedPaidRequest": {"method": "GET", "path": "/flights/number/ZZ101/2026-01-02",
                                "query": {"dateLocalRole": "Departure", "withAircraftImage": "false",
                                          "withLocation": "true", "withFlightPlan": "false"}},
    }


class StaticPreviewFixtureTest(unittest.TestCase):
    def test_exact_real_flight_and_ineligible_controls(self):
        FIXTURE.check(case(), datetime.fromisoformat("2026-01-02T22:00:00+00:00"))

    def test_rejects_stale_fixture_and_paid_looking_synthetic_control(self):
        original = case()
        with self.assertRaisesRegex(ValueError, "not currently eligible"):
            FIXTURE.check(original, datetime.fromisoformat("2026-01-03T01:10:01+00:00"))
        changed = copy.deepcopy(original)
        changed["syntheticFlights"][0]["flight"]["flightNumber"] = "ZZ100"
        with self.assertRaisesRegex(ValueError, "synthetic control"):
            FIXTURE.check(changed, datetime.fromisoformat("2026-01-02T22:00:00+00:00"))


if __name__ == "__main__":
    unittest.main()
