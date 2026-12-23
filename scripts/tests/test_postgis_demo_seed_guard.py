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
        raw_annotation = annotation.replace('"tripventory.local.demo-data.enabled=true"', '"""tripventory.local.demo-data.enabled=true"""')
        for fixture in (dynamic, annotation, raw_annotation, multiline, dynamic.replace('"true"', "true")):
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
            default + '\nval example = """' + seed + '"""',
            seed + '\nval example = """' + default + '"""',
            default + '\nval example = """properties = ["tripventory.local.demo-data.enabled=true"]"""',
        ):
            with self.subTest(fixture=fixture):
                self.assertFalse(GUARD.violation(fixture))

    def test_literal_database_arguments_and_formatting(self):
        seed = '@SpringBootTest(properties = ["tripventory.local.demo-data.enabled=true"])'
        for call in (
            'SharedPostgisContainer.jdbcUrlFor(databaseName = "tripventory_test")',
            'SharedPostgisContainer.jdbcUrlFor("tripventory_test",)',
            'SharedPostgisContainer.jdbcUrlFor("""tripventory_test""")',
            'SharedPostgisContainer.jdbcUrlFor ("tripventory_test")',
            'SharedPostgisContainer . jdbcUrlFor (\n  databaseName = """tripventory_test""",\n)',
            'SharedPostgisContainer./* comment */jdbcUrlFor("tripventory_test", /* comment */)',
        ):
            with self.subTest(call=call):
                self.assertTrue(GUARD.violation(seed + "\n" + call))

    def test_dynamic_registry_supplier_forms(self):
        default = 'SharedPostgisContainer.jdbcUrlFor("tripventory_test")'
        key = '"tripventory.local.demo-data.enabled"'
        for fixture in (
            f'registry.add ({key}) {{ "true" }}',
            f'registry.add({key}, {{ true }})',
            f'registry.add({key}, {{ "true" }},)',
            f'registry.add({key},) {{ """true""" }}',
            'registry.add("""tripventory.local.demo-data.enabled""") { """true""" }',
            f'fun configure(props: DynamicPropertyRegistry) {{ props.add({key}) {{ true }} }}',
            f'fun configure(props: org.springframework.test.context.DynamicPropertyRegistry) {{ props.add({key}) {{ true }} }}',
            f'registry.apply {{ add({key}) {{ true }} }}',
            f'registry.run {{ this.add({key}) {{ true }} }}',
            f'with(registry) {{ add({key}) {{ true }} }}',
        ):
            with self.subTest(fixture=fixture):
                self.assertTrue(GUARD.violation(default + "\n" + fixture))

    def test_spring_annotation_property_contexts(self):
        default = 'SharedPostgisContainer.jdbcUrlFor("tripventory_test")'
        key = "tripventory.local.demo-data.enabled"
        for fixture in (
            f'@SpringBootTest(properties = ["other=1", "{key}=true",])',
            f'@SpringBootTest(value = ["{key}=true"])',
            f'@SpringBootTest("{key}=true")',
            f'@TestPropertySource(properties = ["{key}: true"])',
            f'@TestPropertySource(properties = arrayOf("{key}=true"))',
            f'@org.springframework.boot.test.context.SpringBootTest(properties = ["{key}=true"])',
            f'@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = ["{key}=TRUE"])',
        ):
            with self.subTest(fixture=fixture):
                self.assertTrue(GUARD.violation(default + "\n" + fixture))

    def test_unrelated_whole_literals_are_not_configuration(self):
        default = 'SharedPostgisContainer.jdbcUrlFor("tripventory_test")'
        key = "tripventory.local.demo-data.enabled"
        disabled = f'@SpringBootTest(properties = ["{key}=false"])'
        for fixture in (
            f'val message = "{key}=true"',
            f'val message = """{key}=true"""',
            f'@DisplayName("{key}=true")',
            f'fun parsing() {{ assertTrue(parse("{key}=true")) }}',
            f'@SpringBootTest(args = ["{key}=true"])',
            f'@TestPropertySource(value = ["{key}=true"])',
            f'val example = "@SpringBootTest(properties = [\\"{key}=true\\"])"',
            f'other.add("{key}", {{ true }})',
            f'registry.apply {{ other.add("{key}", {{ true }}) }}',
            f'registry.apply {{ other.apply {{ add("{key}", {{ true }}) }} }}',
            f'registry.add("{key}") {{ false }}',
        ):
            with self.subTest(fixture=fixture):
                self.assertFalse(GUARD.violation(default + "\n" + disabled + "\n" + fixture))

    def test_nonliteral_values_and_isolated_databases_are_not_matched(self):
        seed = '@SpringBootTest(properties = ["tripventory.local.demo-data.enabled=true"])'
        for call in (
            'SharedPostgisContainer.jdbcUrlFor(databaseName = "tripventory_own_test",)',
            'SharedPostgisContainer.jdbcUrlFor(databaseNameVariable)',
            'SharedPostgisContainer.jdbcUrlFor("tripventory_" + "test")',
            'val sample = """SharedPostgisContainer.jdbcUrlFor("tripventory_test")"""',
        ):
            with self.subTest(call=call):
                self.assertFalse(GUARD.violation(seed + "\n" + call))
