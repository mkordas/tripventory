import importlib.util
import pathlib
import unittest

SPEC = importlib.util.spec_from_file_location("travel_advisories", pathlib.Path(__file__).parents[1] / "sync-travel-advisories.py")
ADVICE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(ADVICE)


class TravelAdvisoriesTest(unittest.TestCase):
    def test_missing_unknown_or_malformed_status_is_not_no_warning(self):
        for value in (None, {}, "", ["unrecognized"], ["avoid_all_travel_to_whole_country", None]):
            self.assertIsNone(ADVICE.level(value))
        self.assertEqual("NO_WARNING", ADVICE.level([]))
        self.assertEqual("DO_NOT_TRAVEL", ADVICE.level(["avoid_all_travel_to_whole_country"]))
        self.assertEqual("ESSENTIAL_ONLY", ADVICE.level(["avoid_all_but_essential_travel_to_whole_country"]))

    def test_partial_warning_values_used_by_the_live_api_are_recognised(self):
        for value in ("avoid_all_travel_to_parts", "avoid_all_but_essential_travel_to_parts"):
            self.assertEqual("PARTS_OF_COUNTRY", ADVICE.level([value]))

    def test_country_floor_needs_the_proving_sentence_and_never_lowers(self):
        sentence = "FCDO advises against all but essential travel to the rest of Chad"
        self.assertEqual("ESSENTIAL_ONLY", ADVICE.floored("chad", "PARTS_OF_COUNTRY", sentence))
        self.assertEqual("PARTS_OF_COUNTRY", ADVICE.floored("chad", "PARTS_OF_COUNTRY", "advice changed"))
        self.assertEqual("DO_NOT_TRAVEL", ADVICE.floored("chad", "DO_NOT_TRAVEL", sentence))
        self.assertIsNone(ADVICE.floored("chad", None, sentence))
        page = {"details": {"parts": [{"slug": "warnings-and-insurance", "body": "<p>the rest of <b>Chad</b></p>"}]}}
        self.assertEqual("the rest of Chad", ADVICE.warning_text(page))

    def test_incomplete_coverage_cannot_assert_no_warning_or_downgrade_known_warning(self):
        countries = {"ESP": ("NO_WARNING", "spain"), "SYR": ("DO_NOT_TRAVEL", "syria")}
        self.assertIsNone(ADVICE.place_advice(("ESP", "MISSING"), countries))
        self.assertEqual(("DO_NOT_TRAVEL", "syria"), ADVICE.place_advice(("ESP", "SYR"), countries))
        self.assertEqual(("DO_NOT_TRAVEL", "syria"), ADVICE.place_advice(("SYR", "MISSING"), countries))
        self.assertEqual(("NO_WARNING", "spain"), ADVICE.place_advice(("ESP",), countries))

    def test_regional_override_cannot_invent_official_country_or_cross_border_warning(self):
        today = "2027-01-02"
        reviewed = "2026-12-15"
        self.assertEqual(("NO_WARNING", today), ADVICE.qualified_override(
            "NO_WARNING", ("ESP",), "DO_NOT_TRAVEL", today, reviewed))
        self.assertEqual(("PARTS_OF_COUNTRY", today), ADVICE.qualified_override(
            "PARTS_OF_COUNTRY", ("ESP", "FRA"), "DO_NOT_TRAVEL", today, reviewed))
        self.assertEqual(("DO_NOT_TRAVEL", reviewed), ADVICE.qualified_override(
            "PARTS_OF_COUNTRY", ("SYR",), "DO_NOT_TRAVEL", today, reviewed))
        self.assertEqual(("DO_NOT_TRAVEL", today), ADVICE.qualified_override(
            "DO_NOT_TRAVEL", ("SYR",), "PARTS_OF_COUNTRY", today, reviewed))

    def test_duplicate_country_alias_cannot_downgrade_or_detach_source(self):
        entries = [("DO_NOT_TRAVEL", "https://www.gov.uk/foreign-travel-advice/warning"),
                   ("NO_WARNING", "https://www.gov.uk/foreign-travel-advice/clear"),
                   ("DO_NOT_TRAVEL", "https://www.gov.uk/foreign-travel-advice/another-warning")]
        expected = ("DO_NOT_TRAVEL", "https://www.gov.uk/foreign-travel-advice/another-warning")
        for order in (entries, list(reversed(entries))):
            countries = {}
            for level, url in order:
                ADVICE.record_country_advice(countries, "XYZ", level, url)
            self.assertEqual(expected, countries["XYZ"])
            self.assertEqual(expected, ADVICE.place_advice(("XYZ",), countries))

    def test_regional_review_date_must_be_canonical_and_not_future(self):
        prefix = "# Sites judged to lie inside an area FCDO advises against, read from the regional advice on "
        today = "2027-01-02"
        self.assertEqual(today, ADVICE.reviewed_date(prefix + today + ".", today))
        for raw in ("2027-01-03", "2027-02-30", "20270102", "not-a-date", ""):
            with self.subTest(raw=raw), self.assertRaises(ValueError):
                ADVICE.reviewed_date(prefix + raw + ".", today)
        with self.assertRaises(ValueError):
            ADVICE.reviewed_date("unqualified 2027-01-02.", today)
        with self.assertRaises(ValueError):
            ADVICE.qualified_override("PARTS_OF_COUNTRY", ("XYZ",), "DO_NOT_TRAVEL", today, "2027-01-03")
