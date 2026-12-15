import importlib.util
import pathlib
import unittest

SPEC = importlib.util.spec_from_file_location("anac", pathlib.Path(__file__).resolve().parents[1] / "import-anac-airports.py")
mod = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(mod)

HEADER = "ANO;MES;NR_AEROPORTO;NR_MOVIMENTO_TIPO;NR_SERVICE_TYPE;QT_PAX_LOCAL;QT_PAX_CONEXAO_DOMESTICO;QT_PAX_CONEXAO_INTERNACIONAL\n"
AIRPORTS = "ident,gps_code,iata_code,iso_country,type\nSAAA,SAAA,AAA,BR,medium_airport\nSBBB,SBBB,BBB,BR,medium_airport\n"
CAT = "iata\tpassengers\tyear\tsource\nAAA\t9\t2022\twikidata-p3872-2026-12-07\nBBB\t7\t2022\thttps://example.org\n"
HISTORY = "iata\tident\n"


def row(month, code="SAAA", direction="Pouso", service="J", local="10", domestic="2", international="3"):
    return f"2025;{month};{code};{direction};{service};{local};{domestic};{international}\n"


def month(n, extra=""):
    text = HEADER + row(n) + row(n, direction="Decolagem") + row(n, code="SBBB") + row(n, code="SBBB", direction="Decolagem") + extra
    return mod.monthly(text.encode(), 2025, n)


class AnacTest(unittest.TestCase):
    def plan(self, months, airports=AIRPORTS, catalogue=CAT, history=HISTORY):
        return mod.plan(months, 2025, airports, catalogue, history)

    def test_exact_annual_total_and_preserve_sources(self):
        candidates, review = self.plan({n: month(n) for n in range(1, 13)})
        self.assertEqual(["AAA"], [r["iata"] for r in candidates])
        self.assertEqual(360, candidates[0]["passengers"])
        self.assertEqual("preserve_reviewed_source", review[0]["reason"])
        self.assertIn("AAA\t360\t2025\t" + mod.source_url(2025), mod.proposed_catalogue(CAT, candidates))

    def test_all_twelve_months_required_and_missing_airport_month_rejected(self):
        with self.assertRaises(ValueError):
            self.plan({n: month(n) for n in range(1, 12)})
        months = {n: month(n) for n in range(1, 13)}
        months[12] = mod.monthly((HEADER + row(12, code="SBBB")).encode(), 2025, 12)
        candidates, review = self.plan(months)
        self.assertFalse(candidates)
        self.assertEqual("incomplete_airport_year", review[0]["reason"])

    def test_duplicate_and_missing_fields_reject_airport(self):
        for extra in (row(1), row(1, local=""), row(1, service="?", local="1")):
            months = {n: month(n) for n in range(1, 13)}
            months[1] = month(1, extra)
            self.assertFalse(self.plan(months)[0])

    def test_ignores_general_aviation_and_rejects_wrong_period(self):
        total, _, issues, _ = month(1, row(1, service="D", local="500"))
        self.assertEqual(30, total["SAAA"])
        self.assertFalse(issues)
        with self.assertRaises(ValueError):
            mod.monthly((HEADER + row(2)).encode(), 2025, 1)

    def test_requires_matching_identity_and_historical_guard(self):
        months = {n: month(n) for n in range(1, 13)}
        self.assertFalse(self.plan(months, airports=AIRPORTS.replace(",BR,", ",US,"))[0])
        self.assertFalse(self.plan(months, history=HISTORY + "AAA\tSAAA\n")[0])


if __name__ == "__main__":
    unittest.main()
