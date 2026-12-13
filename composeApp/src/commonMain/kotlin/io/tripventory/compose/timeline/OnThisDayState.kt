package io.tripventory.compose.timeline

import io.tripventory.compose.UiTextWorld
import io.tripventory.shared.api.OnThisDayEntryDto
import io.tripventory.shared.api.OnThisDayPageDto

/** Pure state for the Logbook "On this day" section: three highlights, expandable into the paged list. Empty hides the section. */
data class OnThisDayState(
    val highlights: List<OnThisDayEntryDto> = emptyList(),
    val entries: List<OnThisDayEntryDto> = emptyList(),
    val nextCursor: String? = null,
    val expanded: Boolean = false
) {
    val visible: Boolean get() = highlights.isNotEmpty()
    val shown: List<OnThisDayEntryDto> get() = if (expanded) entries else highlights
    val canExpand: Boolean get() = !expanded && (entries.size > highlights.size || nextCursor != null)
    val canLoadMore: Boolean get() = expanded && nextCursor != null

    fun withPage(page: OnThisDayPageDto, append: Boolean): OnThisDayState {
        val merged = if (append) entries + page.entries.filter { n -> entries.none { it.activityId == n.activityId } } else page.entries
        return copy(highlights = if (append) highlights else page.highlights, entries = merged, nextCursor = page.nextCursor)
    }

    fun expand() = copy(expanded = true)
    fun collapse() = copy(expanded = false)
}

/** "1 year ago" / "N years ago"; Slavic "few" (2–4) forms are separate. Whole years only, never elapsed days. */
fun yearsAgoKey(years: Int): String = when {
    years == 1 -> UiTextWorld.LOGBOOK_TODAY_YEARS_ONE
    years % 10 in 2..4 && years % 100 !in 12..14 -> UiTextWorld.LOGBOOK_TODAY_YEARS_FEW
    else -> UiTextWorld.LOGBOOK_TODAY_YEARS_MANY
}
