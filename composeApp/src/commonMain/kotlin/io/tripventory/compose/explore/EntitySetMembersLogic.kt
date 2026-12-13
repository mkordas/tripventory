package io.tripventory.compose.explore

import io.tripventory.shared.api.SetProgressDto
import io.tripventory.shared.api.SetMemberDto
import io.tripventory.shared.api.SetMemberPageDto

/** Members shown as tiles before the rest sit behind "show more" (TV-336). */
internal const val SET_TILE_PREVIEW = 12

/** Which members of a set the entity card lists. */
internal enum class SetMemberFilter { ALL, COLLECTED, MISSING }

/** How many members the chosen filter matches, from the single progress call; null when the set is unavailable. */
internal fun SetProgressDto.matching(filter: SetMemberFilter): Int? {
    val total = total ?: return null
    val collected = collected ?: return null
    return when (filter) {
        SetMemberFilter.ALL -> total
        SetMemberFilter.COLLECTED -> collected
        SetMemberFilter.MISSING -> (total - collected).coerceAtLeast(0)
    }
}

/** Members not yet on screen: the filter's total minus what is shown, never negative. */
internal fun remainingMembers(matching: Int?, shown: Int): Int = ((matching ?: shown) - shown).coerceAtLeast(0)


/** One request at a time; a new filter, reload or edition owns a fresh state in the caller. */
internal data class SetMemberState(
    val members: List<SetMemberDto> = emptyList(),
    val next: String? = null,
    val edition: Long? = null,
    val pending: Boolean = true,
    val failed: Boolean = false,
    val request: Int = 0,
) {
    val loaded: Boolean get() = edition != null

    fun requestMore(): SetMemberState =
        if (pending || (!failed && next == null)) this
        else copy(pending = true, failed = false, request = request + 1)

    fun restart(): SetMemberState = SetMemberState(request = request + 1)

    fun failure(): SetMemberState = copy(pending = false, failed = true)

    fun accepts(page: SetMemberPageDto): Boolean = edition == null || edition == page.editionToken

    fun append(page: SetMemberPageDto): SetMemberState {
        require(accepts(page)) { "Cannot mix set editions" }
        return copy(
            members = (members + page.items).distinctBy { it.geoEntityId },
            next = page.nextCursor,
            edition = page.editionToken,
            pending = false,
            failed = false,
        )
    }
}
