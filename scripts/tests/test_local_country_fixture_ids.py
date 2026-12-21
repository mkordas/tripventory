"""Catch literal fixture UUIDs that would reclassify a migrated territory."""
import re
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
MIGRATIONS = ROOT / "backend/src/main/resources/db/migration"
LOCAL = ROOT / "backend/src/main/kotlin/io/tripventory/backend/LocalReferenceDataSeeder.kt"
UUID = r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}"
TERRITORY_INSERT = re.compile(
    r"INSERT\s+INTO\s+territorial_unit_detail\s*\(\s*geo_entity_id\s*,\s*unit_kind\s*,"
    r"\s*iso_3166_1_alpha2\s*,\s*iso_3166_1_alpha3\b[^;]*?\)\s*VALUES(?P<rows>[^;]+)",
    re.IGNORECASE,
)
TERRITORY_ROW = re.compile(
    rf"\(\s*'({UUID})'\s*,\s*'[A-Z_]+'\s*,\s*(?:'([A-Z]{{2}})'|NULL)"
    r"\s*,\s*(?:'[A-Z]{3}'|NULL)\s*,",
)
LOCAL_ROW = re.compile(rf'\bCountrySeed\(\s*"({UUID})"\s*,\s*"[^"]+"\s*,\s*"([A-Z]{{2}})"')


def mismatches(local_source, migration_sources):
    reserved = {}
    for sql in migration_sources:
        for insert in TERRITORY_INSERT.finditer(sql):
            for identifier, iso in TERRITORY_ROW.findall(insert["rows"]):
                reserved.setdefault(identifier, set()).add(iso or "(no ISO code)")
    return [
        (identifier, iso, sorted(reserved[identifier]))
        for identifier, iso in LOCAL_ROW.findall(local_source)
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


if __name__ == "__main__":
    unittest.main()
