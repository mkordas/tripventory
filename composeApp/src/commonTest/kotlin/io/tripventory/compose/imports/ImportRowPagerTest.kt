package io.tripventory.compose.imports

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.compose.KtorTravelDataApi
import io.tripventory.compose.CsvRowFilter
import io.tripventory.compose.csvPageWindow
import io.tripventory.compose.filterCsvRows
import io.tripventory.shared.api.CsvImportRowDto
import io.tripventory.shared.api.CsvImportRowPageDto
import io.tripventory.shared.api.CsvImportRowSummaryDto
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ImportRowPagerTest {
    @Test
    fun offlinePageCanBeReadAgainWithoutPostingContent() = runTest {
        var offline = true
        val client = HttpClient(MockEngine { request ->
            assertEquals(HttpMethod.Get, request.method)
            assertEquals("/api/v1/imports/flights/ics/TEST/rows", request.url.encodedPath)
            assertEquals("READY", request.url.parameters["state"])
            assertEquals("42", request.url.parameters["cursor"])
            assertEquals("5", request.url.parameters["limit"])
            if (offline) error("Offline")
            respond("""{"batchId":"TEST","rows":[{"rowNumber":43,"state":"READY"}]}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { install(ContentNegotiation) { json() } }
        try {
            val api = KtorTravelDataApi(client, "https://example.test")
            suspend fun load() = api.flightImportRows(ImportSourceKind.ICS, "TEST", "READY", 42, 5)
            assertFailsWith<IllegalStateException> { load() }
            offline = false
            assertEquals(43, load().rows.single().rowNumber)
        } finally {
            client.close()
        }
    }

    @Test
    fun mixedPagesUseBoundedReadsEvenForSparseFilters() = runTest {
        val states = listOf("READY", "DUPLICATE", "INVALID", "SKIPPED", "COMMITTED", "REQUIRES_REVIEW")
        for (size in listOf(100, 5000)) {
            val rows = List(size) { CsvImportRowDto(2 + it * 2, "SYNTH", states[it % states.size]) }
            for (filter in CsvRowFilter.entries) {
                val filtered = filterCsvRows(rows, filter)
                for (index in listOf(0, 1, 999)) {
                    val window = csvPageWindow(filtered, index)
                    var calls = 0
                    val page = loadImportPage("TEST", window, filter) { state, cursor, limit ->
                        calls++
                        assertTrue(limit in 1..50)
                        val selected = rows.filter { it.rowNumber > cursor && (state == null || state == it.state) }
                        CsvImportRowPageDto("TEST", selected.take(limit).map { CsvImportRowSummaryDto(it.rowNumber, it.state) })
                    }
                    assertTrue(calls in 1..2)
                    assertEquals(window.rows.map { it.rowNumber }, page.keys.sorted())
                }
            }
        }
    }

    @Test
    fun rejectForeignOrChangedRowsBeforeExposingAnActivity() = runTest {
        val window = csvPageWindow(listOf(CsvImportRowDto(2, "SYNTH", "READY")), 0)
        val ready = CsvImportRowSummaryDto(2, "READY")
        for (response in listOf(
            CsvImportRowPageDto("OTHER", listOf(ready)),
            CsvImportRowPageDto("TEST", listOf(ready.copy(state = "COMMITTED"))),
            CsvImportRowPageDto("TEST", listOf(ready.copy(rowNumber = 3))),
            CsvImportRowPageDto("TEST", emptyList()),
        )) {
            assertFailsWith<IllegalStateException> {
                loadImportPage("TEST", window, CsvRowFilter.ALL) { _, _, _ -> response }
            }
        }
    }
}
