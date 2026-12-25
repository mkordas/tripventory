package io.tripventory.compose.imports

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.CsvPageWindow
import io.tripventory.compose.CsvRowFilter
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiTextAviation
import io.tripventory.compose.UiTextCsvLayouts
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.api.CsvImportPreviewDto
import io.tripventory.shared.api.CsvImportRowDto
import io.tripventory.shared.api.CsvImportRowPageDto
import io.tripventory.shared.api.CsvImportRowSummaryDto
import io.tripventory.shared.api.CsvImportTimePrecision

// Keep the full preview for source disclosure, keyboard jumps and batch-wide decisions.
// The row endpoint is the authority for linked activities. Compound filters need at most two reads.
internal suspend fun loadImportPage(
    batchId: String,
    window: CsvPageWindow,
    filter: CsvRowFilter,
    read: suspend (String?, Int, Int) -> CsvImportRowPageDto,
): Map<Int, CsvImportRowSummaryDto> {
    val result = mutableMapOf<Int, CsvImportRowSummaryDto>()
    for ((state, rows) in window.rows.groupBy { if (filter == CsvRowFilter.ALL) null else it.state }) {
        val page = read(state, (rows.first().rowNumber - 1).coerceAtLeast(0), rows.size)
        check(page.batchId == batchId && page.rows.size == rows.size)
        rows.zip(page.rows).forEach { (original, summary) ->
            check(original.rowNumber == summary.rowNumber && original.state == summary.state &&
                original.reviewed == summary.reviewed && original.removed == summary.removed &&
                (original.flightStatus == null || original.flightStatus == summary.flightStatus))
            result[summary.rowNumber] = summary
        }
    }
    return result
}

@Composable
internal fun rememberImportPage(
    api: TravelDataApi,
    source: ImportSourceKind,
    current: CsvImportPreviewDto,
    window: CsvPageWindow,
    filter: CsvRowFilter,
    revision: Int,
): Map<Int, CsvImportRowSummaryDto>? {
    var page by remember(api, current, window, filter, revision) {
        mutableStateOf<Map<Int, CsvImportRowSummaryDto>?>(null)
    }
    LaunchedEffect(api, current, window, filter, revision) {
        page = cancellableRunCatching {
            loadImportPage(current.batchId, window, filter) { state, cursor, limit ->
                api.flightImportRows(source, current.batchId, state, cursor, limit)
            }
        }.getOrElse { emptyMap() }
    }
    return page
}

internal fun CsvImportRowSummaryDto.withOriginal(original: CsvImportRowDto) = original.copy(
    flightNumber = flightNumber, originIata = originIata, destinationIata = destinationIata,
    departureLocal = departureLocal, arrivalLocal = arrivalLocal, timePrecision = timePrecision,
    passengerHint = passengerHint, issues = issues,
)

@Composable
internal fun ImportFlightLink(row: CsvImportRowSummaryDto?, onOpenFlight: ((String) -> Unit)?) {
    val id = row?.activityId?.takeIf { it.isNotBlank() } ?: return
    if (row.state != "COMMITTED" || row.timePrecision != CsvImportTimePrecision.EXACT_INSTANT ||
        row.flightStatus != "UNCONFIRMED" || onOpenFlight == null) return
    TextButton(onClick = { onOpenFlight(id) }, modifier = Modifier.testTag("import-flight-${row.rowNumber}")) {
        Text(LocalUiStrings.current.text(UiTextAviation.QUALITY_INBOX_OPEN_FLIGHT))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ImportPageControls(window: CsvPageWindow, kind: String, onPage: (Int) -> Unit) {
    if (window.pageCount <= 1) return
    val strings = LocalUiStrings.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = { onPage(window.page - 1) }, enabled = window.page > 0,
            modifier = Modifier.testTag("flight-$kind-page-previous"),
        ) { Text(strings.text(UiTextCsvLayouts.PAGE_PREVIOUS)) }
        Text(
            if (window.firstRow == window.lastRow) "${window.firstRow} / ${window.total}"
            else strings.text(UiTextCsvLayouts.PAGE_RANGE, window.firstRow, window.lastRow, window.total),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.align(Alignment.CenterVertically).testTag("flight-$kind-page-range"),
        )
        OutlinedButton(
            onClick = { onPage(window.page + 1) }, enabled = window.page < window.pageCount - 1,
            modifier = Modifier.testTag("flight-$kind-page-next"),
        ) { Text(strings.text(UiTextCsvLayouts.PAGE_NEXT)) }
    }
}
