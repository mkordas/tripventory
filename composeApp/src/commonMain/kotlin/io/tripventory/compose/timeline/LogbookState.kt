package io.tripventory.compose.timeline

import io.tripventory.shared.api.LogbookEntryDto
import io.tripventory.shared.api.LogbookEraDto
import io.tripventory.shared.api.LogbookPageDto
import io.tripventory.shared.offline.PrivateReadRevocations

/** Pure paging state so keyset appends and year switches are testable without UI. */
data class LogbookState(
    val entries: List<LogbookEntryDto> = emptyList(),
    val nextCursor: String? = null,
    val eras: List<LogbookEraDto> = emptyList(),
    val year: Int? = null,
    val loaded: Boolean = false,
    /** Shown from the device's saved records; replaced by the server's pages once it answers again. */
    val fromCopy: Boolean = false,
    val readStamp: PrivateReadRevocations? = null
) {
    val canLoadMore: Boolean get() = nextCursor != null

    /** First page replaces everything; later pages append, skipping ids already shown. Eras only arrive with the first page. */
    fun withPage(page: LogbookPageDto, append: Boolean): LogbookState {
        val merged = if (append) entries + page.entries.filter { n -> entries.none { it.activityId == n.activityId } } else page.entries
        return copy(entries = merged, nextCursor = page.nextCursor, eras = if (!append) page.eras else eras, loaded = true, fromCopy = false)
    }

    fun retireRead(): LogbookState = LogbookState(year = year)

    fun selectYear(selected: Int?): LogbookState = copy(year = if (selected == year) null else selected, entries = emptyList(), nextCursor = null, loaded = false)
}
