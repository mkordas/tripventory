package io.tripventory.compose.mappamundi

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.map.WorldMapData
import io.tripventory.shared.api.OverviewStatsCountryDto
import io.tripventory.shared.api.OverviewStatsDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.mappamundi.MappaMeasure
import io.tripventory.shared.mappamundi.MappaMundiTotals
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class MappaMundiTest {
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun lifetimeAtlasWaitsOnlyForItsBoundedHandoffAndAllowsFallback() = runTest {
        assertFalse(lifetimeMappaEntryEnabled(null, null, readSettled = false))
        assertTrue(lifetimeMappaEntryEnabled(2020, null, readSettled = false))
        assertTrue(lifetimeMappaEntryEnabled(null, 2020, readSettled = false))
        val hung = async { readLifetimeMappaStats { delay(Long.MAX_VALUE); error("unreachable") } }
        runCurrent()
        advanceTimeBy(LIFETIME_ATLAS_READ_TIMEOUT_MILLIS - 1)
        assertFalse(hung.isCompleted)
        advanceTimeBy(1)
        runCurrent()
        assertNull(hung.await())
        assertNull(readLifetimeMappaStats { error("offline") })
        assertTrue(lifetimeMappaEntryEnabled(null, null, readSettled = true), "Timeout/error can open the atlas fallback")
        val started = CompletableDeferred<Unit>()
        val cancelled = async {
            readLifetimeMappaStats {
                started.complete(Unit)
                delay(Long.MAX_VALUE)
                error("unreachable")
            }
        }
        started.await()
        cancelled.cancel()
        assertFailsWith<CancellationException> { cancelled.await() }
    }

    @Test
    fun openedFootprintIsScopedToItsOwnerRevisionAndRoute() {
        val source = MappaSource()
        val original = OverviewStatsDto(flights = 1)
        var route: AppRoute? = null
        source.open(original, 0) { route = it }
        assertEquals(AppRoute.MappaMundi, route)
        assertSame(original, source.snapshot(0))
        assertSame(original, source.snapshot(0), "Recomposition must not consume the footprint")
        assertNull(source.snapshot(0, retry = 1), "Explicit retry must read instead of reusing")
        assertNull(source.snapshot(1), "A genuine revision requires a new read")
        val refreshed = OverviewStatsDto(flights = 2)
        source.remember(refreshed, 1)
        assertSame(refreshed, source.snapshot(1))
        source.clear()
        assertNull(source.snapshot(1), "Leaving the route retires its snapshot")
        assertNull(MappaSource().snapshot(1), "A new account/source cannot reuse another footprint")

        data class EqualLookingOwner(val id: String)
        val api = EqualLookingOwner("api")
        val cache = EqualLookingOwner("cache")
        val controller = EqualLookingOwner("controller")
        val owner = MappaOwnerKey("account", "en", api, cache, controller)
        assertEquals(owner, MappaOwnerKey("account", "en", api, cache, controller))
        assertNotEquals(owner, MappaOwnerKey("other", "en", api, cache, controller))
        assertNotEquals(owner, MappaOwnerKey("account", "pl", api, cache, controller))
        assertNotEquals(owner, MappaOwnerKey("account", "en", api.copy(), cache, controller))
        assertNotEquals(owner, MappaOwnerKey("account", "en", api, cache.copy(), controller))
        val recreated = MappaOwnerKey("account", "en", api, cache, controller.copy())
        assertNotEquals(owner, recreated)
        source.remember(original, listOf(owner, 0L))
        assertSame(original, source.snapshot(listOf(owner, 0L)))
        assertNull(source.snapshot(listOf(recreated, 0L)), "A replacement controller may restart its revision at zero")
    }

    @Test
    fun equalEarthHasCorrectPolesEquatorAndMidLatitude() {
        assertEquals(0.0, equalEarth(-180.0, 0.0).first, 1e-12)
        assertEquals(2.0, equalEarth(180.0, 0.0).first, 1e-12)
        assertEquals(0.0, equalEarth(0.0, 90.0).second, 1e-12)
        assertEquals(1.0, equalEarth(0.0, -90.0).second, 1e-12)
        val (x, y) = equalEarth(30.0, 60.0)
        assertEquals(1.1255595888524503, x, 1e-12)
        assertEquals(0.08693957759918836, y, 1e-12)
    }

    @Test
    fun largestPolygonGoldensAndRealWorldBounds() = runTest {
        val world = projectWorld(WorldMapData.ensureLoaded())
        assertEquals(270, world.anchors.size)
        fun checkPoint(key: String, x: Double, y: Double) {
            val p = world.anchors.getValue(key)
            assertEquals(x, p.x, 1e-6)
            assertEquals(y, p.y, 1e-6)
        }
        checkPoint("DEU", 1.047066295, 0.136737118)
        checkPoint("ITA", 1.059007968, 0.183584382)
        checkPoint("AUS", 1.709581792, 0.690465790)
        val countries = world.anchors.keys.filter { it.length == 3 }.sorted().mapIndexed { index, code ->
            val n = if (index == 0) 10000 else 1
            OverviewStatsCountryDto(name = code, mapKey = code, mappa = MappaMundiTotals(n, n, 0, 0, 0, null, null))
        }
        assertEquals(249, countries.size)
        for (size in listOf(0, 1, 2, 60, 249)) {
            val input = countries.take(size)
            val marks = world.marks(input, MappaMeasure.VISITS)
            assertEquals(size, marks.size)
            assertEquals(marks, world.marks(input.reversed(), MappaMeasure.VISITS))
            marks.forEach {
                assertTrue(it.center.x - it.radius >= -1e-6f && it.center.x + it.radius <= 2.000001f)
                assertTrue(it.center.y - it.radius >= -1e-6f && it.center.y + it.radius <= 1.000001f)
            }
        }
        assertEquals(0f, world.marks(countries.take(1), MappaMeasure.DAYS).single().radius)
    }

    @Test
    fun zoomAnchorsThePointerAndPanStaysBounded() {
        val camera = MappaCamera()
        camera.resize(IntSize(400, 200))
        val anchor = Offset(0.5f, 0.5f)
        val screen = camera.project(anchor)
        camera.move(2f, screen)
        assertEquals(screen, camera.project(anchor))
        camera.move(1f, delta = Offset(1000f, -1000f))
        assertEquals(Offset(200f, -100f), camera.pan)
        camera.reset()
        assertEquals(Offset.Zero, camera.pan)
        assertEquals(screen, camera.project(anchor))
    }

    @Test
    fun allLanguagesHaveMeasuresAndPolishHasCorrectCountForms() = runTest {
        for (language in UiLanguages.supported) {
            UiStrings.ensureLoaded(language)
            val strings = UiStrings(language)
            for (measure in MappaMeasure.entries) {
                for (n in listOf(1, 2, 9)) assertTrue(strings.measureText(measure, n).startsWith("$n "))
            }
            if (language.code == "en") assertEquals("9 visits", strings.measureText(MappaMeasure.VISITS, 9))
            if (language.code == "pl") {
                assertEquals("12 wizyt", strings.measureText(MappaMeasure.VISITS, 12))
                assertEquals("22 wizyty", strings.measureText(MappaMeasure.VISITS, 22))
            }
        }
    }
}
