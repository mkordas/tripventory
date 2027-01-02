import datetime as dt
import contextlib
import io
import json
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

    def test_validates_extended_tv1198_sections_and_rejects_violations(self) -> None:
        doc = valid_hkg_sample()
        place_id = doc["places"][0]["id"]
        ev_id = doc["evidence"][0]["id"]
        doc["securityRules"] = [{"id": "s1", "direction": "DEPARTURES", "containerLimitMl": 2000, "evidenceIds": [ev_id]}]
        doc["terminalTransfers"] = [{"fromTerminal": "t1", "toTerminal": "t2", "scenario": "PRE_CHECKIN", "status": "ACTIVE", "maxMinutes": 25, "evidenceIds": [ev_id]}]
        doc["loungeProfiles"] = [{
            "branchId": "b1",
            "placeId": place_id,
            "qualityRating": {"score": 8.2, "dimensions": {"comfort": 8.0, "gastronomy": 8.5, "workConnectivity": 8.0}},
            "evidenceIds": [ev_id],
        }]
        doc["wifiNetworks"] = [{"networkId": "w1", "ssid": "- TEST FREE WI-FI", "adsType": "NONE", "passwordPolicy": "NONE", "evidenceIds": [ev_id]}]
        doc["baggageForumSignals"] = [{"operatingAirline": "FR", "dimensionReported": "YES", "weightReported": "UNKNOWN", "sourceUrls": ["https://example.org/thread"]}]
        self.assertEqual(vab.validate_record(doc, "HKG", self.identities, set(), set(), self.as_of, "HKG.json"), [])

        # Reject bad lounge rating (<70% weight), private Wi-Fi password, and forum author/rawPost.
        doc["loungeProfiles"][0]["qualityRating"]["dimensions"] = {"comfort": 8.0}
        doc["wifiNetworks"][0]["passwordPolicy"] = "PERSONAL_CODE"
        doc["wifiNetworks"][0]["publicPassword"] = "secret123"
        doc["baggageForumSignals"][0]["author"] = "alice"
        doc["securityRules"][0]["containerLimitMl"] = -10
        errs = vab.validate_record(doc, "HKG", self.identities, set(), set(), self.as_of, "HKG.json")
        self.assertTrue(any("70% weight" in e for e in errs))
        self.assertTrue(any("private password" in e for e in errs))
        self.assertTrue(any("author" in e for e in errs))
        self.assertTrue(any("non-negative int" in e for e in errs))

    def test_current_terminal_and_network_coverage_preserves_source_scope(self) -> None:
        research = vab.REPO_ROOT / "docs/research/airport-knowledge/v1"
        packaged = vab.REPO_ROOT / "backend/src/main/resources/catalogue/airport-briefing"
        manifest = json.loads((packaged / "manifest.json").read_text())

        def record(code):
            record = json.loads(next(research.rglob(code + ".json")).read_text())
            shard = manifest["airports"][code]["shard"]
            self.assertEqual(json.loads((packaged / shard).read_text())["airports"][code], record)
            return record

        fra = record("FRA")
        self.assertFalse(next(t for t in fra["terminals"] if t["id"] == "t2")["active"])
        transfers = {(x["fromTerminal"], x["toTerminal"]): x for x in fra["terminalTransfers"]}
        self.assertEqual(set(transfers), {("t1", "t3"), ("t3", "t1")})
        self.assertIn("Terminal 3", transfers[("t3", "t1")]["boardingPoint"])
        bcn = record("BCN")
        transfers = {(x["fromTerminal"], x["toTerminal"]): x for x in bcn["terminalTransfers"]}
        self.assertEqual(transfers[("t1", "t2")]["typicalMinutes"], 10)
        self.assertEqual(transfers[("t2", "t1")]["typicalMinutes"], 14)
        self.assertTrue(all(x["frequencyNightMin"] == 10 and x["requiresRecheckSecurity"] for x in transfers.values()))
        for code in ("AES", "BGO", "BOO", "KRS", "OSL", "SVG", "SVJ", "TOS", "TRD"):
            with self.subTest(airport=code):
                doc = record(code)
                water_place = next(p for p in doc["places"] if p["id"] == f"p-{code.lower()}-water-airside")
                self.assertEqual(water_place["airportId"], doc["airportId"])
                self.assertEqual(water_place["securitySide"], "AIRSIDE")
                self.assertNotIn("officialMapUrl", water_place)
                self.assertNotIn("gateOrLandmark", water_place)
                evidence = {e["id"]: e["url"] for e in doc["evidence"]}
                wifi = next(w for w in doc["wifiNetworks"] if w["networkId"] == f"{code.lower()}-avinor-airport")
                self.assertEqual([evidence[eid] for eid in wifi["evidenceIds"]], ["https://www.avinor.no/en/practical-info/wifi/"])
                self.assertEqual(evidence[f"ev-{code.lower()}-avinor-ops"], "https://www.avinor.no/en/practical-info/travel-with-children/")

    def test_scope_manifest_and_legal_lounge_importer(self) -> None:
        import importlib.util
        spec = importlib.util.spec_from_file_location("verify_airport_scope", str(vab.REPO_ROOT / "scripts/verify_airport_scope.py"))
        assert spec and spec.loader
        mod = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(mod)
        manifest = mod.build_manifest("2027-01-01")
        self.assertEqual(manifest["counts"]["G"], 200)
        self.assertEqual(manifest["counts"]["duplicate_physical_uuids"], 0)
        self.assertEqual(manifest["missing"]["PL_minus_P"], [])
        self.assertEqual(manifest["missing"]["W_minus_P"], [])
        self.assertEqual(manifest["missing"]["R_minus_P"], [])
        self.assertEqual(manifest["missing"]["E_minus_P"], ["KBP"])
        self.assertEqual(manifest["missing"]["G_minus_P"], ["KBP"])
        self.assertTrue(all(a["airportId"] for a in manifest["airports"]))

        imp_spec = importlib.util.spec_from_file_location("import_lounge_catalogue", str(vab.REPO_ROOT / "scripts/import_lounge_catalogue.py"))
        assert imp_spec and imp_spec.loader
        imp = importlib.util.module_from_spec(imp_spec)
        imp_spec.loader.exec_module(imp)
        bad_row = {
            "airportId": "f59690ac-f5d1-3655-a442-5dda609187fe",
            "branchId": "krk-b1",
            "terminal": "t1",
            "zone": "AIRSIDE",
            "program": "PRIORITY_PASS",
            "evidenceId": "ev-1",
            "sourceUrl": "https://airportloungelist.com/krk",
            "verifiedOn": "2027-01-01",
            "rightsBasis": "OWN_VERIFIED_FACT",
            "allowPublish": True,
            "allowOffline": True,
        }
        self.assertTrue(any("disallowed" in e for e in imp.validate_entry(bad_row, 0)))
        good_row = dict(bad_row, sourceUrl="https://krakowairport.pl/en/business-lounge-en")
        self.assertEqual(imp.validate_entry(good_row, 0), [])
        merged1, st1 = imp.merge_lounge_profiles([], [good_row])
        merged2, st2 = imp.merge_lounge_profiles(merged1, [good_row])
        self.assertEqual(st1["added"], 1)
        self.assertEqual(st2["unchanged"], 1)
        self.assertEqual(merged1, merged2)


if __name__ == "__main__":
    unittest.main()
