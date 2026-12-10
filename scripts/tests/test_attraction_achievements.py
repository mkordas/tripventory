import importlib.util
import unittest
from pathlib import Path

SPEC = importlib.util.spec_from_file_location(
    "achievement_validator",
    Path(__file__).resolve().parents[1] / "validate-attraction-achievements.py",
)
validator = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(validator)


class AchievementValidationTest(unittest.TestCase):
    def catalogue(self):
        return {
            "schemaVersion": 1,
            "status": "EDITORIAL_DRAFT",
            "achievements": [{
                "parentSlug": "matterhorn",
                "achievementSlug": "summit",
                "confirmation": "MANUAL",
                "criterion": {"en": "Reach the summit."},
            }],
        }

    def test_valid(self):
        self.assertEqual(1, validator.validate(self.catalogue(), {"matterhorn"}))

    def test_invalid_records(self):
        for field, value in [
            ("parentSlug", "missing"),
            ("achievementSlug", "Invalid slug"),
            ("confirmation", "AUTO"),
            ("criterion", {"en": " "}),
        ]:
            with self.subTest(field=field):
                data = self.catalogue()
                data["achievements"][0][field] = value
                with self.assertRaises(ValueError):
                    validator.validate(data, {"matterhorn"})

    def test_duplicate(self):
        data = self.catalogue()
        data["achievements"].append(dict(data["achievements"][0]))
        with self.assertRaises(ValueError):
            validator.validate(data, {"matterhorn"})

    def test_same_slug_different_parent(self):
        data = self.catalogue()
        data["achievements"].append(dict(data["achievements"][0], parentSlug="everest"))
        self.assertEqual(2, validator.validate(data, {"matterhorn", "everest"}))


if __name__ == "__main__":
    unittest.main()
