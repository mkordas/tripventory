package io.tripventory.compose.achievements

import io.tripventory.compose.common.ScreenStateKind
import kotlin.test.Test
import kotlin.test.assertEquals

class AchievementsStatesTest {
    @Test fun firstLoadIsLoadingNotEmpty() = assertEquals(ScreenStateKind.LOADING, AchievementsStates.resolve(null, loading = true, failed = false))
    @Test fun failedFirstLoadOffersRetry() = assertEquals(ScreenStateKind.ERROR, AchievementsStates.resolve(null, loading = true, failed = true))
    @Test fun savedDataIsContentEvenAfterFailedRefresh() {
        assertEquals(ScreenStateKind.CONTENT, AchievementsStates.resolve(3, loading = false, failed = true))
        assertEquals(ScreenStateKind.CONTENT, AchievementsStates.resolve(0, loading = false, failed = false))
    }
    @Test fun noRequestYetIsUnknownNeverEmpty() = assertEquals(ScreenStateKind.UNKNOWN, AchievementsStates.resolve(null, loading = false, failed = false))
}
