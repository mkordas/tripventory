package io.tripventory.e2e

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("smoke")
class ApiConflictDiagnosticsTest {
    @Test
    fun `response summary records only safe route families`() {
        val diagnostics = ApiConflictDiagnostics()
        diagnostics.record("GET", "https://example.test/api/v1/explore/state/history?revision=fixture-id")
        diagnostics.record("fixture-method", "https://example.test/api/v1/visits/fixture-id?access_token=synthetic")
        diagnostics.record("POST", "https://example.test/non-api")
        diagnostics.record("GET", "malformed url")
        assertEquals("\nRecent API conflicts: 409 GET explore-history | 409 OTHER other-api", diagnostics.suffix())
    }

    @Test
    fun `response summary keeps only eight recent observations and resets`() {
        val diagnostics = ApiConflictDiagnostics()
        diagnostics.record("GET", "https://example.test/api/v1/explore/state")
        repeat(8) { diagnostics.record("POST", "https://example.test/api/v1/sync/mutations") }
        val expected = List(8) { "409 POST sync-mutations" }.joinToString(" | ")
        assertEquals("\nRecent API conflicts: $expected", diagnostics.suffix())
        diagnostics.clear()
        assertEquals("", diagnostics.suffix())
    }
}
