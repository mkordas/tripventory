import importlib.util
import tempfile
import unittest
from pathlib import Path

SPEC = importlib.util.spec_from_file_location(
    "achievement_validator",
    Path(__file__).resolve().parents[1] / "validate-attraction-achievements.py",
)
validator = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(validator)


def copy_for(*keys):
    return {lang: {f"{k}.{f}": "x" for k in keys for f in ("title", "criterion")} for lang in validator.LOCALES}


class AchievementValidationTest(unittest.TestCase):
    def test_access_evidence_needs_provenance_and_a_matching_milestone(self):
        relative = "attraction-achievements-evidence/access.tsv"
        header, first, *_ = (validator.CATALOGUE / relative).read_text(encoding="utf-8").splitlines()
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / relative
            path.parent.mkdir()
            for field in (2, 3, 4, 5, 6):
                with self.subTest(field=field):
                    cells = first.split("\t")
                    cells[field] = ""
                    path.write_text(header + "\n" + "\t".join(cells), encoding="utf-8")
                    with self.assertRaises(ValueError):
                        validator.access_evidence(Path(directory))
        with self.assertRaisesRegex(ValueError, "Orphan access evidence"):
            validator.published_rows([], [], {("unknown", "forest"): (3, 2)})

    def test_rarity_catalogue_has_exact_weights_and_versioned_successors(self):
        def read(name):
            lines = (validator.CATALOGUE / name).read_text(encoding="utf-8").splitlines()
            return [line.split("\t") for line in lines[1:]]

        rows = read("attraction-achievements.tsv")
        edges = read("attraction-achievement-successors.tsv")
        evidence = validator.access_evidence(validator.CATALOGUE)
        self.assertEqual((3, 2), evidence[("unesco-850", "cedars-of-god")])
        self.assertEqual((0, 2), evidence[("unesco-850", "qadisha-valley")])
        published = validator.published_rows(rows, edges, evidence)
        parents = {row[0]: row[0] for row in rows + edges}
        validator.validate_successors(edges, parents, published)
        self.assertEqual(len(rows), len({(row[0], row[1]) for row in published}))
        for raw, current in zip(rows, published):
            a, e, c = map(int, raw[5:8])
            reach, logistics = evidence.get(tuple(raw[:2]), (0, 0))
            score = (45 * max(a, reach) + 35 * e + 20 * max(c, logistics)) // 5
            self.assertEqual(validator.TIERS[sum(score >= n for n in (16, 32, 49, 68, 88))], current[2])

    def test_rarity_rejects_stale_tier_bad_axes_and_missing_history(self):
        row = ["doges-palace", "venice-carnival", "UNCOMMON", "", "", "0", "1", "4", "2"]
        edge = [row[0], row[1], row[0], "venice-carnival-v2", "PUBLISHED"]
        self.assertEqual(edge[3], validator.published_rows([row], [edge])[0][1])
        with self.assertRaisesRegex(ValueError, "Missing successor"):
            validator.published_rows([row], [])
        for i, bad in [(2, "RARE"), (5, "-1"), (6, "6"), (7, ""), (8, "02")]:
            with self.subTest(i=i), self.assertRaises(ValueError):
                validator.published_rows([row[:i] + [bad] + row[i + 1:]], [edge])

    def test_valid(self):
        self.assertEqual(1, validator.validate([("matterhorn", "summit", "EPIC")], {"matterhorn"}, copy_for("matterhorn.summit")))

    def test_invalid_records(self):
        for row in [("missing", "summit", "EPIC"), ("matterhorn", "Invalid slug", "EPIC"), ("matterhorn", "summit", "HUGE")]:
            with self.subTest(row=row), self.assertRaises(ValueError):
                validator.validate([row], {"matterhorn"}, copy_for("matterhorn.summit"))

    def test_exact_point_is_validated(self):
        copy = copy_for("matterhorn.summit")
        self.assertEqual(1, validator.validate([("matterhorn", "summit", "EPIC", "45.9764", "7.6586")], {"matterhorn"}, copy))
        self.assertEqual(1, validator.validate([("matterhorn", "summit", "EPIC", "", "")], {"matterhorn"}, copy))
        for point in (("45.9", ""), ("", "7.6"), ("91", "7"), ("45", "181"), ("north", "7")):
            with self.assertRaises(ValueError, msg=str(point)):
                validator.validate([("matterhorn", "summit", "EPIC", *point)], {"matterhorn"}, copy)

    def test_duplicate(self):
        with self.assertRaises(ValueError):
            validator.validate([("matterhorn", "summit", "EPIC")] * 2, {"matterhorn"}, copy_for("matterhorn.summit"))

    def test_same_slug_under_two_aliases_of_one_canonical_parent(self):
        rows = [("curated", "summit", "EPIC"), ("unesco-123", "summit", "EPIC")]
        parents = {"curated": "curated", "unesco-123": "curated"}
        with self.assertRaisesRegex(ValueError, "canonical parent"):
            validator.validate(rows, parents, copy_for("curated.summit", "unesco-123.summit"))

    def test_same_slug_different_parent(self):
        rows = [("matterhorn", "summit", "EPIC"), ("everest", "summit", "MYTHIC")]
        copy = copy_for("matterhorn.summit", "everest.summit")
        self.assertEqual(2, validator.validate(rows, {"matterhorn", "everest"}, copy))

    def test_successor_chains_and_explicit_retirement(self):
        parents = {"legacy": "legacy", "middle": "middle", "canonical": "canonical", "alias": "canonical"}
        rows = [("canonical", "peak", "RARE")]
        chain = [("legacy", "peak", "middle", "peak", "RETIRED"),
                 ("middle", "peak", "canonical", "peak", "PUBLISHED")]
        self.assertEqual(2, validator.validate_successors(chain, parents, rows))
        self.assertEqual(2, validator.validate_successors([chain[0], (*chain[1][:4], "RETIRED")], parents, []))
        for bad in ([("legacy", "peak", "canonical", "missing", "PUBLISHED")],
                    [("alias", "peak", "canonical", "peak", "PUBLISHED")],
                    [("legacy", "peak", "canonical", "peak", "PUBLISHED"),
                     ("middle", "peak", "canonical", "peak", "PUBLISHED")],
                    [chain[0], ("middle", "peak", "legacy", "peak", "RETIRED")]):
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                validator.validate_successors(bad, parents, rows)

    def test_missing_or_blank_locale_copy(self):
        for locale, field in [("pl", "title"), ("pt", "criterion")]:
            with self.subTest(locale=locale):
                copy = copy_for("matterhorn.summit")
                copy[locale][f"matterhorn.summit.{field}"] = " "
                with self.assertRaises(ValueError):
                    validator.validate([("matterhorn", "summit", "EPIC")], {"matterhorn"}, copy)

    def test_locale_report_lists_missing_blank_and_obsolete_keys_together(self):
        copy = copy_for("matterhorn.summit")
        del copy["en"]["matterhorn.summit.title"]
        copy["pl"]["matterhorn.summit.criterion"] = " "
        copy["pt"]["matterhorn.old.title"] = "Old"
        with self.assertRaises(ValueError) as failure:
            validator.validate([("matterhorn", "summit", "EPIC")], {"matterhorn"}, copy)
        message = str(failure.exception)
        self.assertIn("en missing/blank (1): matterhorn.summit.title", message)
        self.assertIn("pl missing/blank (1): matterhorn.summit.criterion", message)
        self.assertIn("pt unexpected (1): matterhorn.old.title", message)

    def test_locale_report_caps_each_list_but_counts_all_errors(self):
        with self.assertRaises(ValueError) as failure:
            validator.validate_locales({f"key-{i:02}" for i in range(12)}, {}, "Example")
        message = str(failure.exception)
        self.assertIn("en missing/blank (12): key-00, key-01", message)
        self.assertIn("(+4 more)", message)
        self.assertNotIn("key-11", message)

    def test_orphan_copy_rejected(self):
        copy = copy_for("matterhorn.summit", "matterhorn.other")
        with self.assertRaises(ValueError):
            validator.validate([("matterhorn", "summit", "EPIC")], {"matterhorn"}, copy)


if __name__ == "__main__":
    unittest.main()
