# E2E fixtures

- Use synthetic, local test data. If a browser test overrides one field of a seeded API response, preserve the existing identifiers, links and unrelated fields. When the application reuses an identifier in a real follow-on request, do not invent a replacement ID. Assert the fixture change actually took effect.
- Keep unexpected HTTP errors and browser diagnostics enabled. For a required follow-on request that could fail after the screen first renders, match its method and route before triggering the action, assert the expected response status, then assert the user-visible result. Do not stub the follow-on response just to pass the check.
