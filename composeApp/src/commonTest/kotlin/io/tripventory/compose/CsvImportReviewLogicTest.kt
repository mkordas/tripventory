package io.tripventory.compose

import io.tripventory.shared.api.CsvImportIssueDto
import io.tripventory.shared.api.CsvImportPreviewDto
import io.tripventory.shared.api.CsvImportRowDto
import io.tripventory.shared.api.CsvRowDecisionDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CsvImportReviewLogicTest {

    private fun samplePreview(): CsvImportPreviewDto = CsvImportPreviewDto(
        batchId = "batch-1234",
        status = "PREVIEWED",
        rows = listOf(
            CsvImportRowDto(2, "LO100,...", "READY", flightNumber = "LO100"),
            CsvImportRowDto(
                3,
                "LO100,...",
                "DUPLICATE",
                issues = listOf(CsvImportIssueDto("DUPLICATE_IN_FILE", "Duplicate of row 2", sourceRowNumber = 3, relatedRowNumbers = listOf(2))),
                flightNumber = "LO100"
            ),
            CsvImportRowDto(
                4,
                "AF200,...",
                "REQUIRES_REVIEW",
                issues = listOf(CsvImportIssueDto("TIMELINE_OVERLAP", "Overlaps row 2", sourceRowNumber = 4, relatedRowNumbers = listOf(2))),
                flightNumber = "AF200"
            ),
            CsvImportRowDto(
                5,
                "LH300,...",
                "REQUIRES_REVIEW",
                issues = listOf(CsvImportIssueDto("TIMELINE_OVERLAP", "Overlaps row 2 and timeline", sourceRowNumber = 5, relatedRowNumbers = listOf(2), relatedActivityId = "act-1")),
                flightNumber = "LH300"
            ),
            CsvImportRowDto(6, "BAD,...", "INVALID", issues = listOf(CsvImportIssueDto("UNKNOWN_ORIGIN", "Unknown")), flightNumber = "BAD"),
            CsvImportRowDto(7, "LO400,...", "SKIPPED", flightNumber = "LO400", reviewed = true)
        )
    )

    @Test
    fun `summarizeCsvPreview counts every state and reviewed pending rows`() {
        val summary = summarizeCsvPreview(samplePreview())
        assertEquals(6, summary.total)
        assertEquals(1, summary.ready)
        assertEquals(2, summary.needsReview)
        assertEquals(1, summary.duplicates)
        assertEquals(1, summary.invalid)
        assertEquals(1, summary.skipped)
        assertEquals(0, summary.committed)
        assertEquals(1, summary.reviewedPending)
    }

    @Test
    fun `filterCsvRows partitions rows by filter category`() {
        val rows = samplePreview().rows
        assertEquals(6, filterCsvRows(rows, CsvRowFilter.ALL).size)
        assertEquals(listOf(4, 5), filterCsvRows(rows, CsvRowFilter.NEEDS_REVIEW).map { it.rowNumber })
        assertEquals(listOf(2), filterCsvRows(rows, CsvRowFilter.READY).map { it.rowNumber })
        assertEquals(listOf(3, 6), filterCsvRows(rows, CsvRowFilter.ISSUES).map { it.rowNumber })
        assertEquals(listOf(7), filterCsvRows(rows, CsvRowFilter.DONE).map { it.rowNumber })
    }

    @Test
    fun `buildBatchReviewDecisions targets selected rows or all pending review rows`() {
        val preview = samplePreview()
        val allKeep = buildBatchReviewDecisions(preview.rows, emptySet(), keep = true, batchStatus = "PREVIEWED")
        assertEquals(listOf(CsvRowDecisionDto(4, true), CsvRowDecisionDto(5, true)), allKeep)

        val selectedSkip = buildBatchReviewDecisions(preview.rows, setOf(2, 4, 7), keep = false, batchStatus = "PREVIEWED")
        // Row 2 is unreviewed READY (not reviewable); rows 4 (REQUIRES_REVIEW) and 7 (reviewed SKIPPED) are reviewable
        assertEquals(listOf(CsvRowDecisionDto(4, false), CsvRowDecisionDto(7, false)), selectedSkip)

        val committedBatch = buildBatchReviewDecisions(preview.rows, setOf(4), keep = true, batchStatus = "COMMITTED")
        assertTrue(committedBatch.isEmpty())
    }

    @Test
    fun `keyboard navigation moves focus toggles selection and submits keep or skip`() {
        val rows = samplePreview().rows

        val firstMove = applyCsvKeyboardAction(CsvKeyboardAction.MOVE_NEXT, rows, null, emptySet(), "PREVIEWED")
        assertEquals(2, firstMove.focusedRowNumber)

        // Row 2 is unreviewed READY -> toggle select is a no-op
        val selectUnreviewable = applyCsvKeyboardAction(CsvKeyboardAction.TOGGLE_SELECT, rows, 2, emptySet(), "PREVIEWED")
        assertTrue(selectUnreviewable.selectedRowNumbers.isEmpty())

        // Move to row 4 (REQUIRES_REVIEW) and toggle select
        val selectRow4 = applyCsvKeyboardAction(CsvKeyboardAction.TOGGLE_SELECT, rows, 4, emptySet(), "PREVIEWED")
        assertEquals(setOf(4), selectRow4.selectedRowNumbers)

        // Keep focused row 4
        val keepRow4 = applyCsvKeyboardAction(CsvKeyboardAction.KEEP_FOCUSED, rows, 4, selectRow4.selectedRowNumbers, "PREVIEWED")
        assertEquals(CsvRowDecisionDto(4, true), keepRow4.decisionToSubmit)

        // Skip focused row 5
        val skipRow5 = applyCsvKeyboardAction(CsvKeyboardAction.SKIP_FOCUSED, rows, 5, emptySet(), "PREVIEWED")
        assertEquals(CsvRowDecisionDto(5, false), skipRow5.decisionToSubmit)

        // Keep on non-reviewable row 3 produces no decision
        val keepDup = applyCsvKeyboardAction(CsvKeyboardAction.KEEP_FOCUSED, rows, 3, emptySet(), "PREVIEWED")
        assertNull(keepDup.decisionToSubmit)

        // Clamp at start/end
        val prevAtStart = applyCsvKeyboardAction(CsvKeyboardAction.MOVE_PREV, rows, 2, emptySet(), "PREVIEWED")
        assertEquals(2, prevAtStart.focusedRowNumber)
        val nextAtEnd = applyCsvKeyboardAction(CsvKeyboardAction.MOVE_NEXT, rows, 7, emptySet(), "PREVIEWED")
        assertEquals(7, nextAtEnd.focusedRowNumber)
    }

    @Test
    fun `jumpToCsvRow switches filter to ALL and opens the page holding the row`() {
        val manyRows = (2..121).map { rowNum ->
            CsvImportRowDto(rowNum, "LO$rowNum,...", if (rowNum == 115) "REQUIRES_REVIEW" else "READY", flightNumber = "LO$rowNum")
        }
        val jumped = jumpToCsvRow(
            allRows = manyRows,
            targetRowNumber = 115,
            currentFilter = CsvRowFilter.READY,
            currentPage = 0,
            pageSize = 50
        )
        assertEquals(CsvRowFilter.ALL, jumped.filter)
        assertEquals(2, jumped.page)
        assertEquals(115, jumped.focusedRowNumber)

        val inFilter = jumpToCsvRow(manyRows, targetRowNumber = 60, currentFilter = CsvRowFilter.READY, currentPage = 0, pageSize = 50)
        assertEquals(CsvRowFilter.READY, inFilter.filter)
        assertEquals(1, inFilter.page)

        val missing = jumpToCsvRow(manyRows, targetRowNumber = 999, currentFilter = CsvRowFilter.READY, currentPage = 1, pageSize = 50)
        assertEquals(CsvRowFilter.READY, missing.filter)
        assertEquals(1, missing.page)
    }

    @Test
    fun `keyboard Down on a page's last row continues on the next page and Up goes back`() {
        val rows = (2..121).map { CsvImportRowDto(it, "LO$it,...", "READY", flightNumber = "LO$it") }
        val first = csvPageWindow(rows, page = 0, pageSize = 50)
        assertEquals(CsvPageTurn(1, 52), csvKeyboardPageTurn(CsvKeyboardAction.MOVE_NEXT, rows, first, focusedRowNumber = 51, pageSize = 50))
        assertNull(csvKeyboardPageTurn(CsvKeyboardAction.MOVE_NEXT, rows, first, focusedRowNumber = 40, pageSize = 50))
        assertNull(csvKeyboardPageTurn(CsvKeyboardAction.MOVE_PREV, rows, first, focusedRowNumber = 2, pageSize = 50))

        val second = csvPageWindow(rows, page = 1, pageSize = 50)
        assertEquals(CsvPageTurn(0, 51), csvKeyboardPageTurn(CsvKeyboardAction.MOVE_PREV, rows, second, focusedRowNumber = 52, pageSize = 50))
        assertNull(csvKeyboardPageTurn(CsvKeyboardAction.KEEP_FOCUSED, rows, second, focusedRowNumber = 101, pageSize = 50))

        val last = csvPageWindow(rows, page = 2, pageSize = 50)
        assertNull(csvKeyboardPageTurn(CsvKeyboardAction.MOVE_NEXT, rows, last, focusedRowNumber = 121, pageSize = 50))
    }

    @Test
    fun `a 5,000-row batch is reviewed in fixed pages so only one page is rendered`() {
        val rows = (2..5001).map { CsvImportRowDto(it, "LO$it,...", "READY", flightNumber = "LO$it") }
        val first = csvPageWindow(rows, page = 0)
        assertEquals(CSV_PAGE_SIZE, first.rows.size)
        assertEquals(100, first.pageCount)
        assertEquals(1, first.firstRow)
        assertEquals(50, first.lastRow)
        assertEquals(5000, first.total)

        val last = csvPageWindow(rows, page = 99)
        assertEquals(4951, last.firstRow)
        assertEquals(5000, last.lastRow)
        assertEquals(5001, last.rows.last().rowNumber)

        // A page past the end (after rows left the current filter) clamps to the last page.
        assertEquals(99, csvPageWindow(rows, page = 140).page)
        assertEquals(0, csvPageWindow(rows, page = -3).page)

        val empty = csvPageWindow(emptyList(), page = 4)
        assertEquals(0, empty.page)
        assertEquals(1, empty.pageCount)
        assertEquals(0, empty.firstRow)
        assertEquals(0, empty.lastRow)
        assertTrue(empty.rows.isEmpty())

        val partial = csvPageWindow(rows.take(120), page = 2)
        assertEquals(101, partial.firstRow)
        assertEquals(120, partial.lastRow)
        assertEquals(20, partial.rows.size)
    }

    @Test
    fun `date-only rows are counted and labelled and the detected layout is named in every locale`() {
        val preview = CsvImportPreviewDto(
            batchId = "b",
            status = "PREVIEWED",
            sourceSchema = "OPENFLIGHTS",
            rows = listOf(
                CsvImportRowDto(2, "2019-05-01,WAW,CDG,", "READY", timePrecision = "DATE_ONLY", departureLocal = "2019-05-01"),
                CsvImportRowDto(
                    3, "...", "READY", timePrecision = "DATE_ONLY",
                    issues = listOf(CsvImportIssueDto("TIMES_NOT_USED_DATE_ONLY", "Times not used"))
                ),
                CsvImportRowDto(4, "...", "READY", flightNumber = "LO1"),
                // Never saved, so not counted in "are saved with their date".
                CsvImportRowDto(5, "...", "INVALID", timePrecision = "DATE_ONLY"),
                CsvImportRowDto(6, "...", "SKIPPED", timePrecision = "DATE_ONLY", reviewed = true)
            )
        )
        assertEquals(2, summarizeCsvPreview(preview).dateOnly)
        assertNull(csvSourceSchemaLabelKey(null))
        assertTrue(isDateOnlyCsvRow(preview.rows[0]))
        assertTrue(!isDateOnlyCsvRow(preview.rows[2]))
        assertTrue(isInformationalCsvIssue("TIMES_NOT_USED_DATE_ONLY"))
        assertTrue(!isInformationalCsvIssue("INVALID_DATE"))
        assertNull(csvSourceSchemaLabelKey("SOMETHING_NEW"))

        val en = UiStrings(UiLanguages.supported.first { it.code == "en" })
        assertEquals("Recognised format: OpenFlights flight log", en.text(UiTextCsvLayouts.LAYOUT_DETECTED, en.text(csvSourceSchemaLabelKey(preview.sourceSchema)!!)))
        assertEquals("Date only, no time", en.text(UiTextCsvLayouts.DATE_ONLY_ROW))
        assertEquals("Rows 51–100 of 5000", en.text(UiTextCsvLayouts.PAGE_RANGE, 51, 100, 5000))
        assertTrue(en.text(UiTextAviation.CSV_REQUIRED).contains("5,000"))

        val codes = listOf(
            "TIMES_NOT_USED_DATE_ONLY", "INVALID_DATE", "INVALID_FLIGHT_NUMBER", "FUTURE_FLIGHT_WITHOUT_TIME",
            "ORIGIN_AIRPORT_NOT_VALID_ON_DATE", "DESTINATION_AIRPORT_NOT_VALID_ON_DATE"
        )
        UiLanguages.supported.forEach { locale ->
            val strings = UiStrings(locale)
            listOf("NATIVE", "MYFLIGHTRADAR24", "OPENFLIGHTS").forEach { schema ->
                val label = strings.text(csvSourceSchemaLabelKey(schema)!!)
                assertTrue(!label.startsWith("csv."), "${locale.code}: $schema")
            }
            val texts = codes.map { UiStrings.csvIssue(strings, CsvImportIssueDto(it, "server text")) }
            assertTrue(texts.none { it == strings.text(UiText.GENERIC_ERROR) }, "${locale.code}: $texts")
            assertEquals(texts.size, texts.toSet().size, "${locale.code}: each code needs its own text")
        }
    }

    @Test
    fun `UiStrings csvIssue formats duplicate and overlap issues with source row references`() {
        val strings = UiStrings(UiLanguages.supported.first { it.code == "en" })

        val dup = CsvImportIssueDto("DUPLICATE_IN_FILE", "Row 3 is an exact duplicate of CSV row 2", sourceRowNumber = 3, relatedRowNumbers = listOf(2))
        assertEquals("Exact duplicate of CSV row 2", UiStrings.csvIssue(strings, dup))

        val csvOverlap = CsvImportIssueDto("TIMELINE_OVERLAP", "Row 4 overlaps CSV row(s) 2, 3", sourceRowNumber = 4, relatedRowNumbers = listOf(2, 3))
        assertEquals("Overlaps CSV row(s) 2, 3", UiStrings.csvIssue(strings, csvOverlap))

        val bothOverlap = CsvImportIssueDto("TIMELINE_OVERLAP", "Row 5 overlaps", sourceRowNumber = 5, relatedRowNumbers = listOf(2), relatedActivityId = "act-1")
        assertEquals("Overlaps CSV row(s) 2 and an existing activity in your timeline", UiStrings.csvIssue(strings, bothOverlap))

        val timelineOnly = CsvImportIssueDto("TIMELINE_OVERLAP", "Row 6 overlaps", sourceRowNumber = 6, relatedActivityId = "act-1")
        assertEquals("This flight overlaps an existing or earlier imported activity", UiStrings.csvIssue(strings, timelineOnly))
    }
}
