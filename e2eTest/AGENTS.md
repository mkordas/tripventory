# E2E fixtures

- Use synthetic, local test data. If a browser test overrides one field of a seeded API response, preserve the existing identifiers, links and unrelated fields. When the application reuses an identifier in a real follow-on request, do not invent a replacement ID. Assert the fixture change actually took effect.
- Keep unexpected HTTP errors and browser diagnostics enabled. Assert the user-visible result after the controlled response; a rendered screen alone does not prove its follow-on requests worked.
