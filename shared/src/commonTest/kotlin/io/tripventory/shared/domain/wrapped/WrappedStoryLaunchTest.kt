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
    @Test
    fun `mixed contextual arguments cannot substitute unrelated lifetime or yearly facts`() {
        val id = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"
        val invalid = listOf(
            "story=collected_entity&ref=$id&year=2025",
            "story=collected_entity&ref=$id&from=2025-01-01",
            "story=year&year=2025&ref=$id",
            "story=lifetime&year=garbage",
            "story=lifetime&ref=garbage",
            "story=selected_activities&ref=2025-01-01_2025-01-03&from=2026-01-01&to=2026-01-03",
            "story=selected_activities&ref=2025-01-01_2025-01-03&from=2025-01-01",
            "story=selected_activities&ref=2025-02-30_2025-03-03&from=2025-02-30&to=2025-03-03",
            "story=collected_entity&ref=$id&ref=other",
        )
        invalid.forEach { assertNull(WrappedStoryLaunch.parseQuery(it), it) }
        val from = "2025-01-01"
        val to = "2025-01-03"
        val launch = WrappedStoryLaunch(StoryContextKind.SELECTED_ACTIVITIES,
            ref = WrappedStoryLaunch.periodRef(from, to), from = from, to = to)
        assertEquals(launch, WrappedStoryLaunch.parseQuery(WrappedStoryLaunch.toQuery(launch)))
    }

}
