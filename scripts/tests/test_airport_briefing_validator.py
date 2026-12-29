import datetime as dt
import contextlib
import io
import unittest

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import validate_airport_briefing as vab


def valid_hkg_sample() -> dict:
    return {
        "schemaVersion": "1",
        "airportId": "8521421c-b467-3d22-9d8e-8f10c4f6bd9d",
        "iata": "HKG",
        "terminals": [{"id": "t1", "name": "Terminal 1", "active": True}],
        "places": [
            {
                "id": "p-shower-12",
                "airportId": "8521421c-b467-3d22-9d8e-8f10c4f6bd9d",
                "terminal": "t1",
                "level": "L5",
                "gateOrLandmark": "Near Gate 12",
                "flow": "ARRIVALS",
                "securitySide": "AIRSIDE",
                "borderSide": "PRE_IMMIGRATION",
            }
        ],
        "services": [
            {
                "id": "svc-shower-12",
                "placeId": "p-shower-12",
                "category": "SHOWER",
                "operator": "HKIA",
                "instructionKey": "hkg.shower.towel_vending",
            }
        ],
        "journeys": [],
        "offers": [
            {
                "id": "off-shower-12-free",
                "serviceId": "svc-shower-12",
                "priceType": "FREE",
                "amount": "0.00",
                "currency": "HKD",
                "unit": "PER_USE",
            }
        ],
        "evidence": [
            {
                "id": "ev-showers",
                "url": "https://www.hongkongairport.com/en/passenger-guide/airport-facilities-services/shower-facilities",
                "publisher": "Airport Authority Hong Kong",
                "locator": "Shower facilities",
                "sourceLanguage": "en",
                "verifiedOn": "2026-12-24",
                "reviewDue": "2027-03-24",
            }
        ],
        "claims": [
            {
                "subjectId": "svc-shower-12",
                "fields": ["category", "operator"],
                "evidenceIds": ["ev-showers"],
            }
        ],
        "copyEn": {
            "hkg.shower.towel_vending": "Shampoo, gel and hair dryer provided; towel from vending machine (price unknown)."
        },
        "coverage": [
            {
                "terminals": ["t1"],
                "scenarios": ["transit"],
                "topics": ["shower"],
                "status": "VERIFIED",
            }
        ],
    }


class AirportBriefingValidatorTest(unittest.TestCase):
    def setUp(self) -> None:
        self.identities = {"HKG": "8521421c-b467-3d22-9d8e-8f10c4f6bd9d"}
        self.as_of = dt.date(2026, 12, 24)

    def test_coverage_does_not_count_unspecified_service_locations(self) -> None:
        doc = valid_hkg_sample()
        doc["services"][0]["category"] = "WATER_REFILL"
        for terminal in (None, "", "unspecified", "t1"):
            with self.subTest(terminal=terminal):
                doc["places"][0]["terminal"] = terminal
                output = io.StringIO()
                with contextlib.redirect_stdout(output):
                    vab.print_report({"HKG": doc}, self.as_of)
                expected = 1 if terminal == "t1" else 0
                self.assertIn(f"Exact water refill location: {expected}/1", output.getvalue())

    def test_default_cli_validates_current_catalogue(self) -> None:
        # The default command documented in the catalogue must accept the current evidence.
        with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(vab.main([]), 0)

    def test_rejects_future_evidence(self) -> None:
        doc = valid_hkg_sample()
        doc["evidence"][0]["verifiedOn"] = (self.as_of + dt.timedelta(days=1)).isoformat()
        errs = vab.validate_record(doc, "HKG", self.identities, set(), set(), self.as_of, "HKG.json")
        self.assertTrue(any("after as-of" in e for e in errs))

    def test_valid_sample_passes(self) -> None:
        errs = vab.validate_record(
            valid_hkg_sample(), "HKG", self.identities, set(), set(), self.as_of, "HKG.json"
        )
        self.assertEqual(errs, [])

    def test_withheld_identity_requires_no_current_passenger_facts(self) -> None:
        doc = valid_hkg_sample()
        withheld = self.identities
        for key in ("places", "services", "journeys", "offers", "claims"):
            doc[key] = []
        doc["terminals"][0]["active"] = False
        doc["coverage"][0]["status"] = "BLOCKED"
        def validate(runtime, pending):
            return vab.validate_record(doc, "HKG", runtime, set(), set(), self.as_of, "HKG.json", pending)
        self.assertEqual(validate({}, withheld), [])
        self.assertTrue(validate({}, {}))
        self.assertTrue(validate(withheld, withheld))
        doc["coverage"][0]["status"] = "VERIFIED"
        self.assertTrue(validate({}, withheld))
        doc["coverage"][0]["status"] = "BLOCKED"
        doc["terminals"][0]["active"] = True
        self.assertTrue(validate({}, withheld))
        doc["terminals"][0]["active"] = False
        doc["services"] = valid_hkg_sample()["services"]
        self.assertTrue(validate({}, withheld))

    def test_rejects_float_amount_and_positive_free(self) -> None:
        doc = valid_hkg_sample()
        doc["offers"][0]["amount"] = 12.5
        errs = vab.validate_record(doc, "HKG", self.identities, set(), set(), self.as_of, "HKG.json")
        self.assertTrue(any("decimal string" in e for e in errs))

        doc2 = valid_hkg_sample()
        doc2["offers"][0]["amount"] = "10.00"
        errs2 = vab.validate_record(doc2, "HKG", self.identities, set(), set(), self.as_of, "HKG.json")
        self.assertTrue(any("FREE" in e for e in errs2))

    def test_rejects_offer_with_both_or_neither_target(self) -> None:
        doc = valid_hkg_sample()
        del doc["offers"][0]["serviceId"]
        errs = vab.validate_record(doc, "HKG", self.identities, set(), set(), self.as_of, "HKG.json")
        self.assertTrue(any("exactly one" in e for e in errs))

    def test_rejects_missing_copy_key_and_bad_evidence(self) -> None:
        doc = valid_hkg_sample()
        doc["services"][0]["instructionKey"] = "missing.key"
        doc["evidence"][0]["url"] = "http://insecure.example"
        errs = vab.validate_record(doc, "HKG", self.identities, set(), set(), self.as_of, "HKG.json")
        self.assertTrue(any("missing from copyEn" in e for e in errs))
        self.assertTrue(any("https" in e for e in errs))

    def test_rejects_identity_mismatch_and_duplicate_iata(self) -> None:
        doc = valid_hkg_sample()
        doc["airportId"] = "00000000-0000-0000-0000-000000000000"
        errs = vab.validate_record(doc, "HKG", self.identities, set(), set(), self.as_of, "HKG.json")
        self.assertTrue(any("canonical identity" in e for e in errs))

        seen_i = {"HKG"}
        errs2 = vab.validate_record(valid_hkg_sample(), "HKG", self.identities, set(), seen_i, self.as_of, "HKG.json")
        self.assertTrue(any("duplicate iata" in e for e in errs2))


if __name__ == "__main__":
    unittest.main()
