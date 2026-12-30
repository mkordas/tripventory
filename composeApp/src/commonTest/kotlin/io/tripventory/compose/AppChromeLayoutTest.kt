package io.tripventory.compose

import androidx.compose.ui.unit.Density
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.tripventory.shared.domain.AppRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppChromeLayoutTest {
    @Test
    fun wideRouteHeightUsesMeasuredViewportAndOnlyVisibleHeader() {
        fun height(wide: Boolean, viewport: Int, header: Int, shown: Boolean) =
            resolveWideRouteContentHeight(wide, viewport, header, shown, Density(2f), 12.dp, 20.dp, 8.dp)
        assertNull(height(false, 1200, 100, true))
        assertNull(height(true, 0, 100, true))
        assertNull(height(true, 1200, 0, true))
        assertEquals(510.dp, height(true, 1200, 100, true))
        assertEquals(568.dp, height(true, 1200, 100, false))
        assertEquals(0.dp, height(true, 100, 100, true))
    }

    @Test
    fun albumUsesHeaderCaptureAndKeepsSyncConflictsVisible() {
        for (width in listOf(360f, 390f, 1440f)) for (conflicts in listOf(false, true)) {
            val chrome = resolveAppChromeLayout(AppRoute.StampAlbum(), width >= 1040f, conflicts, false, width, 1040f)
            assertEquals(conflicts, chrome.showCaptureDock)
            assertFalse(chrome.showCaptureInDock)
            assertFalse(chrome.showFloatingCapture)
        }
    }

    @Test
    fun mainListPaddingPreservesRouteLayoutAndSafeInsets() {
        val safeInsets = PaddingValues(top = 24.dp, bottom = 32.dp)
        fun check(
            route: AppRoute,
            wide: Boolean,
            expectedHorizontal: Dp,
            expectedTop: Dp,
            expectedBottom: Dp,
            expectedSpacing: Dp,
            firstRun: Boolean = false,
            conflicts: Boolean = false,
        ) {
            val chrome = resolveAppChromeLayout(route, wide, conflicts, false, if (wide) 1440f else 390f, 1040f)
            val actual = resolveAppListLayout(route, wide, chrome, firstRun, safeInsets)
            assertEquals(route == AppRoute.RoadTrips && !wide, actual.compactTrips)
            assertEquals(expectedHorizontal, actual.padding.calculateLeftPadding(LayoutDirection.Ltr))
            assertEquals(expectedHorizontal, actual.padding.calculateRightPadding(LayoutDirection.Ltr))
            assertEquals(expectedTop, actual.padding.calculateTopPadding())
            assertEquals(expectedBottom, actual.padding.calculateBottomPadding())
            assertEquals(expectedSpacing, actual.itemSpacing)
        }

        check(AppRoute.Overview, false, 20.dp, 20.dp, 20.dp, 16.dp)
        check(AppRoute.Overview, false, 0.dp, 8.dp, 20.dp, 8.dp, firstRun = true)
        check(AppRoute.RoadTrips, false, 14.dp, 8.dp, 20.dp, 8.dp)
        check(AppRoute.RoadTrips, true, 20.dp, 20.dp, 20.dp, 16.dp)
        check(AppRoute.Flights, false, 20.dp, 8.dp, 20.dp, 8.dp)
        check(AppRoute.Explore(), false, 8.dp, 8.dp, 8.dp, 8.dp)
        check(AppRoute.Explore("map"), true, 8.dp, 8.dp, 8.dp, 8.dp)
        check(AppRoute.Explore("collections"), false, 20.dp, 20.dp, 20.dp, 16.dp)
        check(AppRoute.FlightDetail("flight-1"), false, 16.dp, 32.dp, 52.dp, 8.dp)
        check(AppRoute.FlightDetail("flight-1"), false, 16.dp, 32.dp, 20.dp, 8.dp, conflicts = true)
        check(AppRoute.FlightDetail("flight-1"), true, 20.dp, 20.dp, 20.dp, 16.dp)
        check(AppRoute.Logbook, false, 20.dp, 8.dp, 20.dp, 16.dp)
    }

    @Test
    fun exploreMapGivesTheTitleRowToTheMapOnEveryWidth() {
        for (wide in listOf(false, true)) {
            fun header(route: AppRoute) = resolveAppChromeLayout(route, wide, false, false, 1800f, Float.POSITIVE_INFINITY).showGlobalHeader
            assertFalse(header(AppRoute.Explore()))
            assertFalse(header(AppRoute.Explore("MAP")))
            assertTrue(header(AppRoute.Explore("visits")))
            assertTrue(header(AppRoute.Overview))
        }
    }

    @Test
    fun overviewAtlasAndDedicatedMemoriesStaySeparateFromTheExploreMap() {
        for (route in listOf(AppRoute.Overview, AppRoute.Explore("countries"),
            AppRoute.Explore("collections"), AppRoute.Explore("ledger"))) {
            assertTrue(route.showsOverviewAtlas(), "Expected the Overview atlas for $route")
            assertFalse(route.isCountryMemoriesRoute())
        }
        for (route in listOf(AppRoute.Explore(), AppRoute.Explore("map"), AppRoute.Explore("visits"),
            AppRoute.StampAlbum(), AppRoute.Settings(), AppRoute.Trash, AppRoute.Flights)) {
            assertFalse(route.showsOverviewAtlas(), "No hidden Overview reads for $route")
            assertFalse(route.isCountryMemoriesRoute())
        }
        for (section in listOf("country-memories", "COUNTRY-MEMORIES")) {
            val memories = AppRoute.Explore(section)
            assertTrue(memories.destination() == AppDestination.OVERVIEW)
            assertTrue(memories.isCountryMemoriesRoute())
            assertFalse(memories.showsOverviewAtlas(), "Memories uses its own content and scroll state")
        }
    }

    @Test
    fun narrowFlightAndPlaceDetailSuppressRedundantGlobalChrome() {
        val routes = listOf(
            AppRoute.FlightImport,
            AppRoute.FlightDetail("flight-1"),
            AppRoute.EntityCard("22f15065-3bc4-97bd-2b76-040f298ada45"),
            AppRoute.EntityCard("22f15065-3bc4-97bd-2b76-040f298ada45", overviewRoot = "22f15065-3bc4-97bd-2b76-040f298ada45"),
            AppRoute.EntityCard("sight:matterhorn"),
        )
        for (route in routes) {
            val layout = resolveAppChromeLayout(
                route = route,
                expandedLayout = false,
                hasSyncConflicts = false,
                inWrappedStudio = false,
                bodyWidthDp = 390f,
                mainContentMaxWidthDp = 1040f,
            )
            assertTrue(layout.focusedNarrowDetail, "Expected focused narrow detail for $route")
            assertFalse(layout.showGlobalHeader, "Expected no redundant global header for $route")
            assertFalse(layout.showBottomNavigation, "Expected no bottom navigation for $route")
            assertFalse(layout.showFloatingCapture, "Expected no floating FAB for $route")
            assertFalse(layout.showCaptureDock, "Expected no empty capture dock for $route")
            assertFalse(layout.showCaptureInDock, "Expected no capture button in dock for $route")
            assertFalse(layout.showFlightDetailHeaderCapture, "Expected no global quick capture in narrow detail header for $route")
            assertFalse(layout.showFlightDetailHeaderOptions, "Expected no global settings gear in narrow detail header for $route")
            assertTrue(layout.compactTopPadding, "Expected compact top padding for $route")
        }
    }

    @Test
    fun narrowDetailPreservesSyncConflictDockWithoutQuickCaptureFab() {
        for (route in listOf(AppRoute.FlightImport, AppRoute.FlightDetail("flight-1"), AppRoute.EntityCard("22f15065-3bc4-97bd-2b76-040f298ada45"))) {
            val layout = resolveAppChromeLayout(
                route = route,
                expandedLayout = false,
                hasSyncConflicts = true,
                inWrappedStudio = false,
                bodyWidthDp = 360f,
                mainContentMaxWidthDp = 1040f,
            )
            assertTrue(layout.focusedNarrowDetail)
            assertFalse(layout.showBottomNavigation)
            assertTrue(layout.showCaptureDock, "Sync conflicts must remain visible on narrow detail $route")
            assertFalse(layout.showCaptureInDock, "Sync conflict dock must not reintroduce the Quick Capture FAB on $route")
            assertFalse(layout.showFloatingCapture)
        }
    }

    @Test
    fun overviewUsesTheHeaderAtEveryWidthAndReservesTheDockForConflicts() {
        val routes = listOf(AppRoute.Overview, AppRoute.Explore("countries"),
            AppRoute.Explore("collections"), AppRoute.Explore("ledger"))
        for (route in routes) {
            for (width in listOf(360f, 390f, 900f, 1440f)) {
                for (conflicts in listOf(false, true)) {
                    val layout = resolveAppChromeLayout(
                        route = route, expandedLayout = width >= 900f,
                        hasSyncConflicts = conflicts, inWrappedStudio = false,
                        bodyWidthDp = width, mainContentMaxWidthDp = 1040f,
                    )
                    assertTrue(layout.showGlobalHeader)
                    assertFalse(layout.showFloatingCapture)
                    assertFalse(layout.showCaptureInDock)
                    assertTrue(layout.showCaptureDock == conflicts)
                }
            }
        }
        // The separate Country Memories route is not an Overview atlas alias.
        val memories = resolveAppChromeLayout(
            route = AppRoute.Explore("country-memories"), expandedLayout = false,
            hasSyncConflicts = false, inWrappedStudio = false,
            bodyWidthDp = 390f, mainContentMaxWidthDp = 1040f,
        )
        assertTrue(memories.showCaptureDock && memories.showCaptureInDock)
    }

    @Test
    fun achievementCaptureUsesTheHeaderAndPreservesOnlyRealConflictDocks() {
        for (wide in listOf(false, true)) {
            for (conflicts in listOf(false, true)) {
                val chrome = resolveAppChromeLayout(
                    route = AppRoute.Achievements,
                    expandedLayout = wide,
                    hasSyncConflicts = conflicts,
                    inWrappedStudio = false,
                    bodyWidthDp = if (wide) 1440f else 390f,
                    mainContentMaxWidthDp = 1040f,
                )
                assertTrue(chrome.showGlobalHeader)
                assertTrue(chrome.showBottomNavigation == !wide)
                assertTrue(chrome.showCaptureDock == conflicts)
                assertFalse(chrome.showCaptureInDock)
                assertFalse(chrome.showFloatingCapture)
            }
        }
    }

    @Test
    fun tripsCaptureUsesHeaderAndReservesDockOnlyForRealConflicts() {
        val routes = listOf(AppRoute.RoadTrips, AppRoute.Explore("visits"),
            AppRoute.Explore("VISITS"), AppRoute.RoadTripDetail("trip-1"))
        for (route in routes) {
            assertTrue(route.showsTripsHeaderCapture())
            for (width in listOf(320f, 360f, 390f, 900f, 1440f)) for (conflicts in listOf(false, true)) {
                val chrome = resolveAppChromeLayout(route, width >= 900f, conflicts, false, width, 1040f)
                assertTrue(chrome.showGlobalHeader)
                assertEquals(conflicts, chrome.showCaptureDock)
                assertFalse(chrome.showCaptureInDock)
                assertFalse(chrome.showFloatingCapture)
            }
        }
        for (route in listOf(AppRoute.Logbook, AppRoute.JourneyDetail("journey-1"),
            AppRoute.Explore("country-memories"), AppRoute.Explore())) {
            assertFalse(route.showsTripsHeaderCapture())
        }
    }

    @Test
    fun narrowRootDestinationsKeepNavigationAndContextAppropriateCapture() {
        val overview = resolveAppChromeLayout(
            route = AppRoute.Overview,
            expandedLayout = false,
            hasSyncConflicts = false,
            inWrappedStudio = false,
            bodyWidthDp = 390f,
            mainContentMaxWidthDp = 1040f,
        )
        assertFalse(overview.focusedNarrowDetail)
        assertTrue(overview.showGlobalHeader)
        assertTrue(overview.showBottomNavigation)
        assertFalse(overview.showCaptureDock)
        assertFalse(overview.showCaptureInDock)
        assertFalse(overview.showFloatingCapture)

        val roadTrips = resolveAppChromeLayout(
            route = AppRoute.RoadTrips,
            expandedLayout = false,
            hasSyncConflicts = false,
            inWrappedStudio = false,
            bodyWidthDp = 390f,
            mainContentMaxWidthDp = 1040f,
        )
        assertFalse(roadTrips.focusedNarrowDetail)
        assertTrue(roadTrips.showBottomNavigation)
        assertTrue(roadTrips.showGlobalHeader)
        assertFalse(roadTrips.showCaptureDock)
        assertFalse(roadTrips.showCaptureInDock)
        assertFalse(roadTrips.showFloatingCapture)

        val flights = resolveAppChromeLayout(
            route = AppRoute.Flights,
            expandedLayout = false,
            hasSyncConflicts = false,
            inWrappedStudio = false,
            bodyWidthDp = 390f,
            mainContentMaxWidthDp = 1040f,
        )
        assertFalse(flights.focusedNarrowDetail)
        assertTrue(flights.showGlobalHeader)
        assertTrue(flights.showBottomNavigation)
        assertFalse(flights.showCaptureDock)

        val exploreMap = resolveAppChromeLayout(
            route = AppRoute.Explore(),
            expandedLayout = false,
            hasSyncConflicts = false,
            inWrappedStudio = false,
            bodyWidthDp = 390f,
            mainContentMaxWidthDp = 1040f,
        )
        assertFalse(exploreMap.focusedNarrowDetail)
        assertFalse(exploreMap.showGlobalHeader)
        assertTrue(exploreMap.showBottomNavigation)
        assertFalse(exploreMap.showCaptureDock)

        val exploreCollections = resolveAppChromeLayout(
            route = AppRoute.Explore("collections"),
            expandedLayout = false,
            hasSyncConflicts = false,
            inWrappedStudio = false,
            bodyWidthDp = 390f,
            mainContentMaxWidthDp = 1040f,
        )
        assertFalse(exploreCollections.focusedNarrowDetail)
        assertTrue(exploreCollections.showGlobalHeader)
        assertTrue(exploreCollections.showBottomNavigation)
    }

    @Test
    fun fullScreenFlightJourneyPreservesOnlyConflictDockOnPhoneAndDesktop() {
        for (expandedLayout in listOf(false, true)) {
            for (hasSyncConflicts in listOf(false, true)) {
                val route = AppRoute.FlightJourney("flight-1")
                val layout = resolveAppChromeLayout(
                    route = route,
                    expandedLayout = expandedLayout,
                    hasSyncConflicts = hasSyncConflicts,
                    inWrappedStudio = false,
                    bodyWidthDp = if (expandedLayout) 1500f else 390f,
                    mainContentMaxWidthDp = 1040f,
                )
                assertFalse(layout.focusedNarrowDetail, "Journey has its own full-screen layout")
                assertFalse(layout.showGlobalHeader)
                assertFalse(layout.showBottomNavigation)
                assertFalse(layout.showFloatingCapture)
                assertFalse(layout.showCaptureInDock)
                assertFalse(layout.showFlightDetailHeaderCapture)
                assertFalse(layout.showFlightDetailHeaderOptions)
                if (hasSyncConflicts) {
                    assertTrue(layout.showCaptureDock, "Sync conflicts must remain actionable in Journey")
                } else {
                    assertFalse(layout.showCaptureDock, "No empty capture dock on Journey")
                }
            }
        }
    }

    @Test
    fun wideDesktopDetailRoutesPreserveExistingDesktopChrome() {
        val flightDetail = resolveAppChromeLayout(
            route = AppRoute.FlightDetail("flight-1"),
            expandedLayout = true,
            hasSyncConflicts = false,
            inWrappedStudio = false,
            bodyWidthDp = 1344f,
            mainContentMaxWidthDp = 1280f,
        )
        assertFalse(flightDetail.focusedNarrowDetail)
        assertFalse(flightDetail.showGlobalHeader)
        assertFalse(flightDetail.showBottomNavigation)
        assertTrue(flightDetail.showFlightDetailHeaderCapture)
        assertFalse(flightDetail.showFlightDetailHeaderOptions)
        assertFalse(flightDetail.compactTopPadding)

        val entityDetail = resolveAppChromeLayout(
            route = AppRoute.EntityCard("22f15065-3bc4-97bd-2b76-040f298ada45"),
            expandedLayout = true,
            hasSyncConflicts = false,
            inWrappedStudio = false,
            bodyWidthDp = 1344f,
            mainContentMaxWidthDp = 1040f,
        )
        assertFalse(entityDetail.focusedNarrowDetail)
        assertTrue(entityDetail.showGlobalHeader)
        assertFalse(entityDetail.showBottomNavigation)
        assertFalse(entityDetail.showCaptureDock)
        assertFalse(entityDetail.compactTopPadding)
    }
    @Test
    fun storyFocusedRoutesPreserveOnlyConflictDock() {
        for (route in listOf(AppRoute.TravelStory(), AppRoute.JourneyDetail("journey-1"))) {
            for (expanded in listOf(false, true)) {
                for (conflicts in listOf(false, true)) {
                    val layout = resolveAppChromeLayout(route, expanded, conflicts, false,
                        if (expanded) 1500f else 390f, 1040f)
                    assertFalse(layout.showGlobalHeader)
                    assertFalse(layout.showBottomNavigation)
                    assertFalse(layout.showFloatingCapture)
                    assertFalse(layout.showCaptureInDock)
                    if (conflicts) assertTrue(layout.showCaptureDock) else assertFalse(layout.showCaptureDock)
                }
            }
        }
    }
}
