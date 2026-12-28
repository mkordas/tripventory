package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.AppRoutes
import io.tripventory.shared.domain.motion.StoryContextKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WrappedStoryLaunchTest {
    @Test
    fun `story launch round trips and rejects editorial or missing refs`() {
        val launch = WrappedStoryLaunch(
            kind = StoryContextKind.COLLECTED_ENTITY,
            ref = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee",
            origin = "#/explore/aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee",
        )
        val route = AppRoute.WrappedStory(launch)
        assertEquals(route, AppRoutes.parse(AppRoutes.toHash(route)))
        assertNull(WrappedStoryLaunch.parseQuery("story=editorial_topic&ref=topic"))
        assertNull(WrappedStoryLaunch.parseQuery("story=collected_entity"))
        assertNull(WrappedStoryLaunch.parseQuery("story=year"))
        val year = WrappedStoryLaunch.parseQuery("story=year&year=2025")
        assertEquals(StoryContextKind.YEAR, year?.kind)
        assertEquals(2025, year?.year)
    }
}
