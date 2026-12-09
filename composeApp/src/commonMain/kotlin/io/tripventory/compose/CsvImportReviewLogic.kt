package io.tripventory.compose

import io.tripventory.shared.api.CsvImportPreviewDto
import io.tripventory.shared.api.CsvImportRowDto
import io.tripventory.shared.api.CsvRowDecisionDto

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
    val reviewedPending: Int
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
    val visibleLimit: Int,
    val focusedRowNumber: Int
)

internal fun summarizeCsvPreview(preview: CsvImportPreviewDto): CsvPreviewSummary {
    var ready = 0
    var needsReview = 0
    var duplicates = 0
    var invalid = 0
    var skipped = 0
    var committed = 0
    var reviewedPending = 0
    preview.rows.forEach { row ->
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
        reviewedPending = reviewedPending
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
    currentVisibleLimit: Int,
    pageSize: Int = 50
): CsvJumpResult {
    val inCurrentFilter = filterCsvRows(allRows, currentFilter)
    val indexInCurrent = inCurrentFilter.indexOfFirst { it.rowNumber == targetRowNumber }
    val nextFilter = if (indexInCurrent >= 0) currentFilter else CsvRowFilter.ALL
    val effectiveRows = if (nextFilter == currentFilter) inCurrentFilter else allRows
    val targetIndex = effectiveRows.indexOfFirst { it.rowNumber == targetRowNumber }
    val requiredLimit = if (targetIndex >= 0) {
        val pages = (targetIndex / pageSize) + 1
        maxOf(currentVisibleLimit, pages * pageSize)
    } else {
        currentVisibleLimit
    }
    return CsvJumpResult(
        filter = nextFilter,
        visibleLimit = requiredLimit,
        focusedRowNumber = targetRowNumber
    )
}
