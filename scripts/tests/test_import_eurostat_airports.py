import importlib.util
import io
import pathlib
import unittest
import urllib.error
from unittest.mock import patch

SCRIPT = pathlib.Path(__file__).resolve().parents[1] / "import-eurostat-airports.py"
SPEC = importlib.util.spec_from_file_location("eurostat_airports", SCRIPT)
mod = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(mod)

HEADER = "iata\tpassengers\tyear\tsource\n"
LEGACY = "wikidata-p3872-2026-12-07"
CSV = "ident,gps_code,iata_code,iso_country,type\nEDAA,EDAA,AAA,DE,small_airport\nEDBB,EDBB,BBB,DE,medium_airport\nEDCC,EDCC,CCC,DE,medium_airport\nEDDD,EDDD,DDD,DE,medium_airport\nEDFF,EDFF,FFF,DE,medium_airport\nEDGG,EDGG,GGG,DE,medium_airport\nEDHH,EDHH,HHH,DE,medium_airport\nEDII,EDII,III,DE,medium_airport\nEGAA,EGAA,ZZZ,GB,medium_airport\n"
HISTORY = "iata\tident\nHHH\tEDHH\n"


def cube(codes, values, statuses=None):
    dims = {**mod.FILTERS, "time": "2025"}
    ids = ["freq", "rep_airp", "unit", "time", "schedule", "tra_cov", "tra_meas"]
    dimensions = {d: {"category": {"index": {code: i for i, code in enumerate(codes if d == "rep_airp" else [dims[d]])}}}
                  for d in ids}
    return {"class": "dataset", "source": "ESTAT", "extension": {"id": "AVIA_PAOA"}, "id": ids, "size": [len(codes) if d == "rep_airp" else 1 for d in ids],
            "dimension": dimensions, "value": values, "status": statuses or {}}


class EurostatAirportTest(unittest.TestCase):
    def test_live_retry_recovers_http_500_and_rate_limit(self):
        errors = [
            urllib.error.HTTPError(mod.url(2025), 500, "temporary", {}, None),
            urllib.error.HTTPError(mod.url(2025), 429, "rate limited", {"Retry-After": "9"}, None),
            io.BytesIO(b"snapshot"),
        ]
        with patch.object(mod.urllib.request, "urlopen", side_effect=errors) as fetch, patch.object(mod.time, "sleep") as sleep:
            self.assertEqual(b"snapshot", mod.fetch_live(2025))
        self.assertEqual(3, fetch.call_count)
        self.assertEqual([(2,), (9,)], [call.args for call in sleep.call_args_list])

    def test_live_retry_fails_closed_after_three_attempts(self):
        errors = [urllib.error.HTTPError(mod.url(2025), 503, "unavailable", {}, None) for _ in range(3)]
        with patch.object(mod.urllib.request, "urlopen", side_effect=errors) as fetch, patch.object(mod.time, "sleep") as sleep:
            with self.assertRaises(urllib.error.HTTPError):
                mod.fetch_live(2025)
        self.assertEqual(3, fetch.call_count)
        self.assertEqual([(2,), (4,)], [call.args for call in sleep.call_args_list])

    def test_live_retry_does_not_mask_permanent_http_error(self):
        error = urllib.error.HTTPError(mod.url(2025), 404, "not found", {}, None)
        with patch.object(mod.urllib.request, "urlopen", side_effect=error) as fetch, patch.object(mod.time, "sleep") as sleep:
            with self.assertRaises(urllib.error.HTTPError):
                mod.fetch_live(2025)
        self.assertEqual(1, fetch.call_count)
        sleep.assert_not_called()

    def test_live_retry_handles_timeout_but_not_other_url_errors(self):
        with patch.object(mod.urllib.request, "urlopen", side_effect=[urllib.error.URLError(TimeoutError()), io.BytesIO(b"ok")]) as fetch, patch.object(mod.time, "sleep") as sleep:
            self.assertEqual(b"ok", mod.fetch_live(2025))
            self.assertEqual(2, fetch.call_count)
            sleep.assert_called_once_with(2)
        with patch.object(mod.urllib.request, "urlopen", side_effect=urllib.error.URLError("invalid certificate")) as fetch, patch.object(mod.time, "sleep") as sleep:
            with self.assertRaises(urllib.error.URLError):
                mod.fetch_live(2025)
            self.assertEqual(1, fetch.call_count)
            sleep.assert_not_called()

    def test_strict_slice(self):
        doc = cube(["DE_EDAA", "DE_EDBB"], {"0": 123}, {"1": "c"})
        self.assertEqual([("DE_EDAA", 123, None), ("DE_EDBB", None, "c")], mod.observations(doc, 2025))
        doc["dimension"]["tra_meas"]["category"]["index"] = {"PAS_BRD": 0}
        with self.assertRaises(ValueError):
            mod.observations(doc, 2025)

    def test_rejects_bad_indices_and_empty_values(self):
        for values in ({"2": 1}, {"01": 1}, {"-1": 1}, {}, [1, 2]):
            with self.subTest(values=values), self.assertRaises(ValueError):
                mod.observations(cube(["DE_EDAA"], values), 2025)

    def test_preserves_reviewed_newer_zero_flagged_and_history(self):
        catalogue = HEADER + "".join(f"{k}\t9\t{2026 if k == 'CCC' else 2022}\t{('https://example.org/report' if k == 'BBB' else LEGACY)}\n"
                                      for k in ("AAA", "BBB", "CCC", "DDD", "FFF", "GGG", "HHH", "III", "ZZZ"))
        codes = ["DE_EDAA", "DE_EDBB", "DE_EDCC", "DE_EDDD", "DE_EDFF", "DE_EDGG", "DE_EDHH", "DE_EDII", "GB_EGAA", "DE"]
        doc = cube(codes, {"0": 100, "1": 200, "2": 300, "3": 0, "4": 400, "6": 600, "7": 700, "8": 800, "9": 900}, {"4": "p"})
        candidates, review = mod.plan(doc, 2025, CSV + "EDJJ,EDJJ,III,DE,small_airport\n", catalogue, HISTORY)
        self.assertEqual(["AAA"], [r["iata"] for r in candidates])
        self.assertEqual({"preserve_reviewed_source", "preserve_newer_observation", "zero_or_invalid", "flagged_observation",
                          "missing", "historical_or_alias_review", "ambiguous_identity", "outside_reuse_scope", "aggregate_or_non_icao"},
                         {r["reason"] for r in review})
        proposed = mod.proposed_catalogue(catalogue, candidates)
        self.assertIn("AAA\t100\t2025\t" + mod.url(2025, "DE_EDAA"), proposed)
        self.assertIn("BBB\t9\t2022\thttps://example.org/report", proposed)
        self.assertIn("DDD\t9\t2022\t" + LEGACY, proposed)
        self.assertEqual(len(mod.read_tsv(catalogue)), len(mod.read_tsv(proposed)))

    def test_country_mismatch_and_duplicate_icao(self):
        doc = cube(["FR_EDAA", "DE_EDBB"], [12, 13])
        cat = HEADER + "AAA\t9\t2022\t" + LEGACY + "\nBBB\t9\t2022\t" + LEGACY + "\n"
        candidates, review = mod.plan(doc, 2025, CSV + "EDBX,EDBB,BBX,DE,small_airport\n", cat, HISTORY)
        self.assertFalse(candidates)
        self.assertEqual({"ambiguous_identity", "missing_or_ambiguous_icao"}, {r["reason"] for r in review})

    def test_duplicate_reporting_identity_is_blocked_even_if_one_value_is_missing_or_flagged(self):
        csv_text = "ident,gps_code,iata_code,iso_country,type\nLGAA,LGAA,AAA,GR,small_airport\n"
        cat = HEADER + "AAA\t9\t2022\t" + LEGACY + "\n"
        for values, flags in (({"0": 100}, {}), ([100, 200], {"1": "p"})):
            with self.subTest(values=values, flags=flags):
                candidates, review = mod.plan(cube(["EL_LGAA", "GR_LGAA"], values, flags), 2025, csv_text, cat, HISTORY)
                self.assertFalse(candidates)
                self.assertEqual(["duplicate_reporting_identity"] * 2, [r["reason"] for r in review])

    def test_candidate_countries_and_redaction(self):
        csv_text = "ident,gps_code,iata_code,iso_country,type\nLYPG,LYPG,TGD,ME,medium_airport\nEGAA,EGAA,ZZZ,GB,medium_airport\n"
        cat = HEADER + "TGD\t9\t2022\t" + LEGACY + "\nZZZ\t8\t2022\t" + LEGACY + "\n"
        candidates, review = mod.plan(cube(["ME_LYPG", "GB_EGAA"], [100, 999]), 2025, csv_text, cat, HISTORY)
        self.assertEqual(["TGD"], [r["iata"] for r in candidates])
        self.assertEqual("outside_reuse_scope", review[0]["reason"])
        self.assertIsNone(review[0]["value"])

    def test_wrong_dataset_rejected(self):
        doc = cube(["DE_EDAA"], [100])
        doc["extension"]["id"] = "AVIA_OTHER"
        with self.assertRaises(ValueError):
            mod.observations(doc, 2025)

    def test_duplicate_reporting_identity_is_not_summed(self):
        csv_text = "ident,gps_code,iata_code,iso_country,type\nLGAA,LGAA,AAA,GR,small_airport\n"
        cat = HEADER + "AAA\t9\t2022\t" + LEGACY + "\n"
        candidates, review = mod.plan(cube(["EL_LGAA", "GR_LGAA"], [10, 20]), 2025, csv_text, cat, HISTORY)
        self.assertFalse(candidates)
        self.assertEqual(["duplicate_reporting_identity"] * 2, [r["reason"] for r in review])


if __name__ == "__main__":
    unittest.main()
