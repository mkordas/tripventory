import datetime as dt
import json
from pathlib import Path
import unittest
from uuid import UUID
from zoneinfo import ZoneInfo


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
        self.assertEqual(as_utc(self.data["earliestPaidOpenUtc"]), departure - dt.timedelta(hours=3))
        self.assertEqual(as_utc(self.data["latestPaidOpenUtc"]), arrival + dt.timedelta(minutes=90))

    def test_airport_reference_matches_the_destination_and_published_offset(self):
        flight = self.real["flight"]
        reference = self.data["airportReference"]
        self.assertEqual(reference["iata"], flight["destinationIata"])
        self.assertEqual((reference["icao"], reference["countryAlpha2"]), ("LIEE", "IT"))
        self.assertEqual(reference["name"], "Cagliari Elmas Airport")
        self.assertEqual((reference["latitude"], reference["longitude"]), (39.251499, 9.054280))
        self.assertEqual(reference["airportSource"], "https://ourairports.com/airports/LIEE/")
        self.assertEqual(reference["timezoneSource"], "https://www.geonames.org/6301780/cagliari-elmas-airport.html")
        zone = ZoneInfo(reference["timezone"])
        arrival = dt.datetime.fromisoformat(flight["arrival"]["localDateTime"] + flight["arrival"]["utcOffset"])
        self.assertEqual(reference["timezone"], "Europe/Rome")
        self.assertEqual(arrival.astimezone(zone).utcoffset(), arrival.utcoffset())
        self.assertEqual(arrival.astimezone(zone).replace(tzinfo=None), arrival.replace(tzinfo=None))

    def test_paid_request_contract_matches_the_real_fixture(self):
        # This checks static data consistency, not a provider, seeder, or live transport.
        flight = self.real["flight"]
        request = self.data["expectedPaidRequest"]
        self.assertEqual(request["method"], "GET")
        self.assertEqual(
            request["path"],
            f"/flights/number/{flight['flightNumber']}/{flight['departure']['localDateTime'][:10]}",
        )
        self.assertEqual(
            request["query"],
            {"dateLocalRole": "Departure", "withAircraftImage": "false", "withLocation": "true", "withFlightPlan": "false"},
        )


if __name__ == "__main__":
    unittest.main()
