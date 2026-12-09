package io.tripventory.compose

import io.tripventory.shared.api.CsvImportPreviewDto
import io.tripventory.shared.api.CsvImportRowDto
import io.tripventory.shared.api.CsvImportTimePrecision
import io.tripventory.shared.api.CsvRowDecisionDto
import io.tripventory.shared.api.CsvSourceSchema

/** Rows rendered at once: a 5,000-row batch is reviewed page by page so the screen never renders thousands of cards. */
internal const val CSV_PAGE_SIZE = 50

/** Informational issue (`TV-252`): the row is still importable, just without clock times. */
internal const val CSV_ISSUE_TIMES_NOT_USED = "TIMES_NOT_USED_DATE_ONLY"

internal enum class CsvRowFilter {
    ALL,
    NEEDS_REVIEW,
    READY,
    ISSUES,
    DONE
}

internal data class CsvPreviewSummary(
    val total: Int,
    val ready: Int,
    val needsReview: Int,
    val duplicates: Int,
    val invalid: Int,
    val skipped: Int,
    val committed: Int,
    val reviewedPending: Int,
    val dateOnly: Int = 0
)

internal enum class CsvKeyboardAction {
    MOVE_NEXT,
    MOVE_PREV,
    TOGGLE_SELECT,
    KEEP_FOCUSED,
    SKIP_FOCUSED
}

internal data class CsvKeyboardResult(
    val focusedRowNumber: Int?,
    val selectedRowNumbers: Set<Int>,
    val decisionToSubmit: CsvRowDecisionDto? = null
)

internal data class CsvJumpResult(
    val filter: CsvRowFilter,
    val page: Int,
    val focusedRowNumber: Int
)

/** One page of [rows]: [firstRow]/[lastRow] are 1-based positions within the filtered list (0/0 when it is empty). */
internal data class CsvPageWindow(
    val page: Int,
    val pageCount: Int,
    val firstRow: Int,
    val lastRow: Int,
    val total: Int,
    val rows: List<CsvImportRowDto>
)

internal fun csvPageWindow(rows: List<CsvImportRowDto>, page: Int, pageSize: Int = CSV_PAGE_SIZE): CsvPageWindow {
    val pageCount = maxOf(1, (rows.size + pageSize - 1) / pageSize)
    val clamped = page.coerceIn(0, pageCount - 1)
    val from = clamped * pageSize
    val to = minOf(rows.size, from + pageSize)
    return CsvPageWindow(
        page = clamped,
        pageCount = pageCount,
        firstRow = if (rows.isEmpty()) 0 else from + 1,
        lastRow = to,
        total = rows.size,
        rows = if (from < to) rows.subList(from, to) else emptyList()
    )
}

private val CSV_SAVEABLE_STATES = setOf("READY", "REQUIRES_REVIEW", "COMMITTED")

internal data class CsvPageTurn(val page: Int, val focusedRowNumber: Int)

/**
 * Keyboard Down on the last row of a page (or Up on the first) continues on the neighbouring page,
 * so a 5,000-row review never has to leave the keyboard. Null when the move stays inside the page.
 */
internal fun csvKeyboardPageTurn(
    action: CsvKeyboardAction,
    filteredRows: List<CsvImportRowDto>,
    window: CsvPageWindow,
    focusedRowNumber: Int?,
    pageSize: Int = CSV_PAGE_SIZE
): CsvPageTurn? {
    val rows = window.rows
    if (rows.isEmpty() || focusedRowNumber == null) return null
    return when (action) {
        CsvKeyboardAction.MOVE_NEXT ->
            if (focusedRowNumber == rows.last().rowNumber && window.page < window.pageCount - 1) {
                val next = window.page + 1
                filteredRows.getOrNull(next * pageSize)?.let { CsvPageTurn(next, it.rowNumber) }
            } else null
        CsvKeyboardAction.MOVE_PREV ->
            if (focusedRowNumber == rows.first().rowNumber && window.page > 0) {
                val prev = window.page - 1
                filteredRows.getOrNull(prev * pageSize + pageSize - 1)?.let { CsvPageTurn(prev, it.rowNumber) }
            } else null
        else -> null
    }
}

internal fun isDateOnlyCsvRow(row: CsvImportRowDto): Boolean = row.timePrecision == CsvImportTimePrecision.DATE_ONLY

internal fun isInformationalCsvIssue(code: String): Boolean = code == CSV_ISSUE_TIMES_NOT_USED

/** i18n key naming the recognised export layout, or null for a layout this client does not know yet. */
internal fun csvSourceSchemaLabelKey(sourceSchema: String?): String? = when (sourceSchema) {
    CsvSourceSchema.NATIVE -> UiTextCsvLayouts.LAYOUT_NATIVE
    CsvSourceSchema.MYFLIGHTRADAR24 -> UiTextCsvLayouts.LAYOUT_MYFLIGHTRADAR24
    CsvSourceSchema.OPENFLIGHTS -> UiTextCsvLayouts.LAYOUT_OPENFLIGHTS
    else -> null
}

internal fun summarizeCsvPreview(preview: CsvImportPreviewDto): CsvPreviewSummary {
    var ready = 0
    var needsReview = 0
    var duplicates = 0
    var invalid = 0
    var skipped = 0
    var committed = 0
    var reviewedPending = 0
    var dateOnly = 0
    preview.rows.forEach { row ->
        // Only rows that are (or will be) saved: the banner promises they are stored with their date.
        if (isDateOnlyCsvRow(row) && !row.removed && row.state in CSV_SAVEABLE_STATES) dateOnly++
        when (row.state) {
            "READY" -> ready++
            "REQUIRES_REVIEW" -> needsReview++
            "DUPLICATE" -> duplicates++
            "INVALID" -> invalid++
            "SKIPPED" -> skipped++
            "COMMITTED" -> committed++
        }
        if (row.reviewed && (row.state == "READY" || row.state == "SKIPPED")) {
            reviewedPending++
        }
    }
    return CsvPreviewSummary(
        total = preview.rows.size,
        ready = ready,
        needsReview = needsReview,
        duplicates = duplicates,
        invalid = invalid,
        skipped = skipped,
        committed = committed,
        reviewedPending = reviewedPending,
        dateOnly = dateOnly
    )
}

internal fun filterCsvRows(rows: List<CsvImportRowDto>, filter: CsvRowFilter): List<CsvImportRowDto> = when (filter) {
    CsvRowFilter.ALL -> rows
    CsvRowFilter.NEEDS_REVIEW -> rows.filter { it.state == "REQUIRES_REVIEW" }
    CsvRowFilter.READY -> rows.filter { it.state == "READY" }
    CsvRowFilter.ISSUES -> rows.filter { it.state == "DUPLICATE" || it.state == "INVALID" }
    CsvRowFilter.DONE -> rows.filter { it.state == "SKIPPED" || it.state == "COMMITTED" }
}

internal fun isReviewableRow(row: CsvImportRowDto, batchStatus: String): Boolean {
    if (batchStatus == "COMMITTED" || row.removed) return false
    return row.state == "REQUIRES_REVIEW" || (row.reviewed && (row.state == "READY" || row.state == "SKIPPED"))
}

internal fun buildBatchReviewDecisions(
    rows: List<CsvImportRowDto>,
    selectedRowNumbers: Set<Int>,
    keep: Boolean,
    batchStatus: String
): List<CsvRowDecisionDto> {
    if (batchStatus == "COMMITTED") return emptyList()
    val targets = if (selectedRowNumbers.isNotEmpty()) {
        rows.filter { it.rowNumber in selectedRowNumbers && isReviewableRow(it, batchStatus) }
    } else {
        rows.filter { it.state == "REQUIRES_REVIEW" }
    }
    return targets.map { CsvRowDecisionDto(it.rowNumber, keep) }
}

internal fun applyCsvKeyboardAction(
    action: CsvKeyboardAction,
    visibleRows: List<CsvImportRowDto>,
    focusedRowNumber: Int?,
    selectedRowNumbers: Set<Int>,
    batchStatus: String
): CsvKeyboardResult {
    if (visibleRows.isEmpty()) {
        return CsvKeyboardResult(focusedRowNumber = null, selectedRowNumbers = selectedRowNumbers)
    }
    val currentIndex = visibleRows.indexOfFirst { it.rowNumber == focusedRowNumber }
    return when (action) {
        CsvKeyboardAction.MOVE_NEXT -> {
            val nextIndex = if (currentIndex < 0) 0 else (currentIndex + 1).coerceAtMost(visibleRows.lastIndex)
            CsvKeyboardResult(visibleRows[nextIndex].rowNumber, selectedRowNumbers)
        }
        CsvKeyboardAction.MOVE_PREV -> {
            val prevIndex = if (currentIndex <= 0) 0 else currentIndex - 1
            CsvKeyboardResult(visibleRows[prevIndex].rowNumber, selectedRowNumbers)
        }
        CsvKeyboardAction.TOGGLE_SELECT -> {
            val row = visibleRows.getOrNull(currentIndex)
                ?: return CsvKeyboardResult(focusedRowNumber, selectedRowNumbers)
            if (!isReviewableRow(row, batchStatus)) {
                return CsvKeyboardResult(focusedRowNumber, selectedRowNumbers)
            }
            val nextSelected = if (row.rowNumber in selectedRowNumbers) {
                selectedRowNumbers - row.rowNumber
            } else {
                selectedRowNumbers + row.rowNumber
            }
            CsvKeyboardResult(row.rowNumber, nextSelected)
        }
        CsvKeyboardAction.KEEP_FOCUSED -> {
            val row = visibleRows.getOrNull(currentIndex)
            val decision = if (row != null && isReviewableRow(row, batchStatus)) {
                CsvRowDecisionDto(row.rowNumber, true)
            } else null
            CsvKeyboardResult(focusedRowNumber, selectedRowNumbers, decision)
        }
        CsvKeyboardAction.SKIP_FOCUSED -> {
            val row = visibleRows.getOrNull(currentIndex)
            val decision = if (row != null && isReviewableRow(row, batchStatus)) {
                CsvRowDecisionDto(row.rowNumber, false)
            } else null
            CsvKeyboardResult(focusedRowNumber, selectedRowNumbers, decision)
        }
    }
}

internal fun jumpToCsvRow(
    allRows: List<CsvImportRowDto>,
    targetRowNumber: Int,
    currentFilter: CsvRowFilter,
    currentPage: Int,
    pageSize: Int = CSV_PAGE_SIZE
): CsvJumpResult {
    val indexInCurrent = filterCsvRows(allRows, currentFilter).indexOfFirst { it.rowNumber == targetRowNumber }
    if (indexInCurrent >= 0) return CsvJumpResult(currentFilter, indexInCurrent / pageSize, targetRowNumber)
    val indexInAll = allRows.indexOfFirst { it.rowNumber == targetRowNumber }
    // A row that is not in the batch at all leaves the view where it is.
    if (indexInAll < 0) return CsvJumpResult(currentFilter, currentPage, targetRowNumber)
    return CsvJumpResult(CsvRowFilter.ALL, indexInAll / pageSize, targetRowNumber)
}
