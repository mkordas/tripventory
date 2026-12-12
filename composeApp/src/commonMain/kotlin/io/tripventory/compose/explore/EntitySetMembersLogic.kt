package io.tripventory.compose.explore

import io.tripventory.shared.api.SetProgressDto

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

/** A set is empty when progress says AVAILABLE with zero places, or EMPTY. */
internal fun SetProgressDto.isEmptySet(): Boolean = state == "EMPTY" || (state == "AVAILABLE" && total == 0)
