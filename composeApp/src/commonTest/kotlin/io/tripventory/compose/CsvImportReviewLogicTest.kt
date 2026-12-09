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
    fun `jumpToCsvRow switches filter to ALL and expands page limit when needed`() {
        val manyRows = (2..121).map { rowNum ->
            CsvImportRowDto(rowNum, "LO$rowNum,...", if (rowNum == 115) "REQUIRES_REVIEW" else "READY", flightNumber = "LO$rowNum")
        }
        val jumped = jumpToCsvRow(
            allRows = manyRows,
            targetRowNumber = 115,
            currentFilter = CsvRowFilter.READY,
            currentVisibleLimit = 50,
            pageSize = 50
        )
        assertEquals(CsvRowFilter.ALL, jumped.filter)
        assertEquals(150, jumped.visibleLimit)
        assertEquals(115, jumped.focusedRowNumber)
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

        assertEquals(
            "Flight is marked as canceled in the export",
            UiStrings.csvIssue(strings, CsvImportIssueDto("CANCELED_FLIGHT", "canceled"))
        )
        assertEquals("Flighty", io.tripventory.compose.imports.displaySourceSchema("FLIGHTY"))
        assertEquals("App in the Air", io.tripventory.compose.imports.displaySourceSchema("APP_IN_THE_AIR"))
        assertEquals("Calendar (.ics)", io.tripventory.compose.imports.displaySourceSchema("ICS"))
    }
}
