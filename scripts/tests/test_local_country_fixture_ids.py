"""Catch literal fixture UUIDs that would reclassify a migrated territory."""
import re
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
MIGRATIONS = ROOT / "backend/src/main/resources/db/migration"
LOCAL = ROOT / "backend/src/main/kotlin/io/tripventory/backend/LocalReferenceDataSeeder.kt"
UUID = r"[0-9A-Fa-f]{8}(?:-[0-9A-Fa-f]{4}){3}-[0-9A-Fa-f]{12}"
TERRITORY_INSERT = re.compile(
    r"INSERT\s+INTO\s+territorial_unit_detail\s*\(\s*geo_entity_id\s*,\s*unit_kind\s*,"
    r"\s*iso_3166_1_alpha2\s*,\s*iso_3166_1_alpha3\b[^;]*?\)\s*VALUES(?P<rows>[^;]+)",
    re.IGNORECASE,
)
TERRITORY_ROW = re.compile(
    rf"\(\s*'({UUID})'\s*,\s*'[A-Z_]+'\s*,\s*(?:'([A-Z]{{2}})'|NULL)"
    r"\s*,\s*(?:'[A-Z]{3}'|NULL)\s*,",
)
LOCAL_ROW = re.compile(rf'\bCountrySeed\s*\(\s*"({UUID})"\s*,\s*"[^"]+"\s*,\s*"([A-Z]{{2}})"')


def mismatches(local_source, migration_sources):
    reserved = {}
    for sql in migration_sources:
        for insert in TERRITORY_INSERT.finditer(sql):
            for identifier, iso in TERRITORY_ROW.findall(insert["rows"]):
                reserved.setdefault(identifier.lower(), set()).add(iso or "(no ISO code)")
    return [
        (identifier, iso, sorted(reserved[identifier]))
        for raw_identifier, iso in LOCAL_ROW.findall(local_source)
        for identifier in (raw_identifier.lower(),)
        if identifier in reserved and reserved[identifier] != {iso}
    ]


class LocalCountryFixtureIdsTest(unittest.TestCase):
    def test_literal_country_ids_do_not_relabel_a_migrated_territory(self):
        issues = mismatches(LOCAL.read_text(encoding="utf-8"), (
            p.read_text(encoding="utf-8") for p in MIGRATIONS.glob("V*.sql")
        ))
        self.assertEqual(issues, [], "Use a namespaced fixture ID, or reuse the same ISO territory.")

    def test_colliding_us_fixture_is_caught_but_montserrat_reuse_is_allowed(self):
        reserved = "10000000-0000-4000-8000-000000000004"
        old = f'CountrySeed("{reserved}", "United States", "US", "USA", 0.0, 0.0)'
        same = f'CountrySeed("{reserved}", "Montserrat", "MS", "MSR", 0.0, 0.0)'
        sql = (MIGRATIONS / "V14__country_definitions_flags_and_progress.sql").read_text(encoding="utf-8")
        self.assertEqual(mismatches(old, [sql]), [(reserved, "US", ["MS"])])
        self.assertEqual(mismatches(same, [sql]), [])
        self.assertEqual(mismatches('CountrySeed(fixtureUsId, "United States", "US", "USA")', [sql]), [])


    def test_literal_uuid_case_and_kotlin_call_spacing_cannot_hide_a_collision(self):
        identifier = "a0000000-0000-4000-8000-000000000004"

        def insert(sql_id):
            return (
                "INSERT INTO territorial_unit_detail "
                "(geo_entity_id, unit_kind, iso_3166_1_alpha2, iso_3166_1_alpha3, active) VALUES "
                f"('{sql_id}', 'TERRITORY', 'MS', 'MSR', TRUE);"
            )

        for kotlin_id, sql_id, gap in ((identifier.upper(), identifier, " "),
                                       (identifier, identifier.upper(), "")):
            with self.subTest(kotlin_id=kotlin_id, sql_id=sql_id):
                bad = f'CountrySeed{gap}("{kotlin_id}", "United States", "US", "USA")'
                good = f'CountrySeed{gap}("{kotlin_id}", "Montserrat", "MS", "MSR")'
                self.assertEqual(mismatches(bad, [insert(sql_id)]), [(identifier, "US", ["MS"])])
                self.assertEqual(mismatches(good, [insert(sql_id)]), [])


if __name__ == "__main__":
    unittest.main()
