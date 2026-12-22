import datetime as dt
import json
from pathlib import Path
import unittest
from unittest.mock import Mock
from uuid import UUID


FIXTURE = Path(__file__).resolve().parents[1] / "fixtures" / "preview-live" / "one-real-flight.json"


def as_utc(value):
    return dt.datetime.fromisoformat(value).astimezone(dt.timezone.utc)


class PreviewFlightFixtureTest(unittest.TestCase):
    def setUp(self):
        self.data = json.loads(FIXTURE.read_text(encoding="utf-8"))
        self.real = self.data["manualFlight"]
        self.synthetic = self.data["syntheticFlights"]

    def test_only_one_fixture_is_numbered_and_timed(self):
        self.assertEqual(self.data["schema"], 1)
        self.assertTrue(self.synthetic)
        ids = [UUID(row["clientMutationId"]) for row in [self.real, *self.synthetic]]
        self.assertEqual(len(ids), len(set(ids)))
        self.assertEqual(self.real["flight"]["status"], "PLANNED")
        self.assertEqual(self.real["flight"]["timePrecision"], "EXACT_INSTANT")
        for row in self.synthetic:
            self.assertIsNone(row["flight"]["flightNumber"])
            self.assertEqual(row["flight"]["timePrecision"], "DATE_ONLY")
            self.assertEqual(row["flight"]["status"], "COMPLETED")
            for moment in ("departure", "arrival"):
                value = row["flight"][moment]
                self.assertEqual(set(value), {"localDateTime"})
                dt.date.fromisoformat(value["localDateTime"])

    def test_published_local_times_and_paid_window_are_exact(self):
        flight = self.real["flight"]
        self.assertEqual((flight["flightNumber"], flight["originIata"], flight["destinationIata"]), ("FR4426", "KRK", "CAG"))
        departure, arrival = (
            as_utc(flight[moment]["localDateTime"] + flight[moment]["utcOffset"]) for moment in ("departure", "arrival")
        )
        self.assertEqual(departure, as_utc(self.data["scheduledDepartureUtc"]))
        self.assertEqual(arrival, as_utc(self.data["scheduledArrivalUtc"]))
        self.assertEqual(departure.date(), arrival.date())
        self.assertNotEqual(flight["departure"]["localDateTime"][:10], flight["arrival"]["localDateTime"][:10])
        self.assertEqual(self.data["earliestPaidOpenUtc"], "2026-12-22T18:10:00Z")
        self.assertEqual(self.data["latestPaidOpenUtc"], "2026-12-23T01:10:00Z")

    def test_mock_fixture_request_contract_never_selects_synthetic_entries(self):
        transport = Mock()
        for row in [*self.synthetic, self.real]:
            flight = row["flight"]
            if flight["timePrecision"] == "EXACT_INSTANT" and flight["flightNumber"]:
                transport(
                    method="GET",
                    path=f"/flights/number/{flight['flightNumber']}/{flight['departure']['localDateTime'][:10]}",
                    query={"dateLocalRole": "Departure", "withAircraftImage": "false", "withLocation": "true", "withFlightPlan": "false"},
                )
        transport.assert_called_once_with(**self.data["expectedPaidRequest"])


if __name__ == "__main__":
    unittest.main()
