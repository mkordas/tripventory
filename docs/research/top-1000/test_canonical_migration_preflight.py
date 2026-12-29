"""Contract tests for the read-only migration preflight generator."""
import hashlib
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
import uuid

from canonical_migration_preflight import ROOT, SUCCESSORS, build_sql, read_roster, replaced_achievements


HEADER = "curated_slug\tunesco_ref\trelation\treason\n"


class CanonicalMigrationPreflightTest(unittest.TestCase):
    def generate(self, text):
        with TemporaryDirectory() as directory:
            path = Path(directory) / "pending.tsv"
            path.write_text(text, encoding="utf-8")
            return build_sql(path)

    def test_owner_ids_use_each_loader_algorithm_and_actual_owners(self):
        sql = self.generate(HEADER + "yellowstone\t28\tSAME_ENTITY\tReviewed\n"
                            + "everest\t120\tRELATED_ONLY\tReviewed\n")
        curated = uuid.UUID(bytes=hashlib.md5(b"TRIPVENTORY_SIGHT:yellowstone").digest())
        unesco = uuid.UUID(bytes=hashlib.md5(b"UNESCO_WHC:SITE:28").digest(), version=3)
        self.assertIn(str(curated), sql)
        self.assertIn(str(unesco), sql)
        self.assertIn("actual_unesco_id", sql)
        self.assertIn("detail_owner_id", sql)
        self.assertIn("REPEATABLE READ READ ONLY", sql)
        self.assertIn("pg_constraint", sql)
        self.assertIn("attraction_achievement", sql)
        self.assertIn("count(*)", sql)
        self.assertIn("\\gexec", sql)
        self.assertTrue(sql.endswith("ROLLBACK;\n\\echo PREFLIGHT PASSED\n"))

    def test_rejects_malformed_or_empty_rosters(self):
        for rows in ("", "a';DROP TABLE x;\t1\tSAME_ENTITY\tReviewed\n",
                     "a\tbad\tSAME_ENTITY\tReviewed\n",
                     "a\t1\tSAME_ENTITY\tReviewed\na\t2\tRELATED_ONLY\tReviewed\n"):
            with self.subTest(rows=rows), self.assertRaises(ValueError):
                self.generate(HEADER + rows)

    def test_retiring_identities_and_replaced_achievements_fail_closed(self):
        with TemporaryDirectory() as directory:
            roster = Path(directory) / "roster.tsv"
            roster.write_text(HEADER + "peak\t7\tUNESCO_CANONICAL\tReviewed\n", encoding="utf-8")
            successors = Path(directory) / "successors.tsv"
            successors.write_text(
                "previous_parent_slug\tprevious_slug\tsuccessor_parent_slug\tsuccessor_slug\tsuccessor_state\n"
                "island\thike\tisland\thike-v2\tRETIRED\n"
                "island\thike-v2\tunesco-7\thike\tRETIRED\n"
                "unesco-7\thike\tunesco-7\thike-v2\tPUBLISHED\n"
                "island\tother\tisland\tother-v2\tPUBLISHED\n", encoding="utf-8")
            # The whole chain up to the surviving parent, but neither its own
            # later version nor an unrelated milestone of the old parent.
            self.assertEqual([("7", "island", "hike"), ("7", "island", "hike-v2")],
                             replaced_achievements(read_roster(roster), successors))
            sql = build_sql(roster, successors)
        island = uuid.UUID(bytes=hashlib.md5(b"TRIPVENTORY_SIGHT:island").digest())
        self.assertIn(f"('7', 'island', 'hike-v2', '{island}'::uuid)", sql)
        self.assertNotIn("'other'", sql)
        gate = sql[sql.index("DO $preflight$"):]
        for table in ("visit_episode", "attraction_achievement_confirmation", "place_want_episode",
                      "place_want_revision", "collection_member"):
            self.assertIn(table, gate)
        self.assertIn("RAISE EXCEPTION", gate)
        # Which identity survives, and any single record is enough to stop.
        self.assertIn("t.id <> CASE o.relation WHEN 'UNESCO_CANONICAL' THEN o.expected_unesco_id", gate)
        self.assertIn("ELSE o.expected_curated_id END", gate)
        self.assertIn("FROM evidence WHERE amount > 0;", gate)
        self.assertIn("c.system_code IS DISTINCT FROM 'WORLD_UNESCO'", gate)
        self.assertIn("o.relation = 'RELATED_ONLY' AND o.expected_curated_id = r.id", gate)
        # An empty or wrong database is not a pass.
        self.assertIn("IF NOT EXISTS (SELECT 1 FROM geo_entity_external_id WHERE source_code = 'UNESCO_WHC')", gate)
        self.assertTrue(gate.endswith("$preflight$;\nROLLBACK;\n\\echo PREFLIGHT PASSED\n"))

    def test_rosters_without_a_moved_achievement_stay_valid(self):
        sql = self.generate(HEADER + "yellowstone\t28\tSAME_ENTITY\tReviewed\n")
        self.assertIn("NULL::uuid WHERE FALSE", sql)

    def test_le_morne_inventory_covers_every_earlier_achievement_key(self):
        rows = read_roster(ROOT / "canonical-migrations.tsv")
        self.assertIn(("le-morne-brabant", "1259", "UNESCO_CANONICAL"), rows)
        self.assertIn(("1259", "mauritius", "le-morne-brabant-v2"),
                      replaced_achievements(rows, SUCCESSORS))
