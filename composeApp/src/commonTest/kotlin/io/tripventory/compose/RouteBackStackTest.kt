package io.tripventory.compose

import io.tripventory.shared.domain.AppRoute
import kotlin.test.Test
import kotlin.test.assertEquals

class RouteBackStackTest {
    private val stack = RouteBackStack()
    private var route: AppRoute = AppRoute.Overview

    private fun go(to: AppRoute) {
        stack.navigating(route, to)
        route = to
    }

    private fun back() = go(stack.target())

    @Test
    fun backRetracesTheOpenedScreensDownToOverview() {
        go(AppRoute.Explore())
        go(AppRoute.EntityCard("sight:matterhorn"))
        go(AppRoute.Settings())
        back()
        assertEquals(AppRoute.EntityCard("sight:matterhorn"), route)
        back()
        assertEquals(AppRoute.Explore(), route)
        back()
        assertEquals(AppRoute.Overview, route)
    }

    @Test
    fun inAppBackDoesNotReopenTheScreenItLeft() {
        go(AppRoute.Flights)
        go(AppRoute.FlightDetail("flight-1"))
        go(AppRoute.Flights)
        back()
        assertEquals(AppRoute.Overview, route)
    }

    @Test
    fun revisitingATabDropsTheScreensOpenedAfterIt() {
        go(AppRoute.Flights)
        go(AppRoute.Achievements)
        go(AppRoute.Flights)
        go(AppRoute.Overview)
        assertEquals(AppRoute.Overview, stack.target())
    }

    @Test
    fun aScreenOpenedDirectlyGoesBackToOverview() {
        route = AppRoute.FlightDetail("flight-1")
        back()
        assertEquals(AppRoute.Overview, route)
    }
}
