"""Captured shared PostGIS contamination pattern and legitimate alternatives."""
import importlib.util
from pathlib import Path
import unittest

SPEC = importlib.util.spec_from_file_location(
    "demo_seed_guard", Path(__file__).resolve().parents[1] / "check-postgis-demo-seed.py"
)
GUARD = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(GUARD)


class PostgisDemoSeedGuardTest(unittest.TestCase):
    def test_explicit_demo_seed_cannot_use_shared_default(self):
        default = 'registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_test") }'
        dynamic = 'registry.add("tripventory.local.demo-data.enabled") { "true" }'
        annotation = '@SpringBootTest(properties = ["tripventory.local.demo-data.enabled=true"])'
        multiline = dynamic.replace(') {', ')\n{\n').replace('"true" }', '"true"\n}')
        for fixture in (dynamic, annotation, multiline, dynamic.replace('"true"', "true")):
            with self.subTest(fixture=fixture):
                self.assertTrue(GUARD.violation(fixture + "\n" + default))

    def test_legitimate_existing_fixture_shapes_remain_allowed(self):
        default = 'SharedPostgisContainer.jdbcUrlFor("tripventory_test")'
        seed = 'registry.add("tripventory.local.demo-data.enabled") { "true" }'
        for fixture in (
            default,
            default + '\nregistry.add("tripventory.local.demo-data.enabled") { "false" }',
            default + '\n// ' + seed,
            default + "\n/* " + seed + " */",
            default + "\n/* nested /* example */ " + seed + " */",
            seed + "\nval other = \"https://example.invalid\" // " + default,
            seed + '\nSharedPostgisContainer.jdbcUrlFor("tripventory_live_journey_test")',
            seed + '\nPostgreSQLContainer(image).withDatabaseName("tripventory_test")',
        ):
            with self.subTest(fixture=fixture):
                self.assertFalse(GUARD.violation(fixture))
