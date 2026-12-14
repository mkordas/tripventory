package io.tripventory.compose.achievements

import io.tripventory.compose.common.ScreenStateKind
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.common.resolveScreenState

/** Screen-state choice for Achievements (TV-404), kept pure so it is unit tested. */
internal object AchievementsStates {
    /**
     * [familyCount] is null until a response (or a saved copy) exists. A failed first load is [ScreenStateKind.ERROR];
     * saved data always renders as content so a failed refresh never hides trophies or invents an empty cabinet.
     */
    fun resolve(familyCount: Int?, loading: Boolean, failed: Boolean): ScreenStateKind =
        if (familyCount != null) ScreenStateKind.CONTENT
        else resolveScreenState(count = null, loading = loading && !failed, error = if (failed) UserFacingError("") else null)
}
