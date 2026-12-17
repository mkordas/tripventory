"""Contract tests for the read-only migration preflight generator."""
import hashlib
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
import uuid

from canonical_migration_preflight import build_sql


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
        self.assertTrue(sql.endswith("ROLLBACK;\n"))

    def test_rejects_malformed_or_empty_rosters(self):
        for rows in ("", "a';DROP TABLE x;\t1\tSAME_ENTITY\tReviewed\n",
                     "a\tbad\tSAME_ENTITY\tReviewed\n",
                     "a\t1\tSAME_ENTITY\tReviewed\na\t2\tRELATED_ONLY\tReviewed\n"):
            with self.subTest(rows=rows), self.assertRaises(ValueError):
                self.generate(HEADER + rows)
