package io.tripventory.compose.autovisit

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Switching off while the engine is busy, for example loading the catalogue on a slow phone. */
class AutoVisitWithdrawalTest {
    private val stopKey = "tripventory.autovisit.v1.account-a.stop-requested"

    private suspend fun TestScope.busyWorld(settings: MapSettings = MapSettings()): AutoVisitWorld {
        val world = AutoVisitWorld(backgroundScope, settings = settings)
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        world.context.beforeExploreState = { delay(20_000) }
        launch { world.engine.planTravelMode(POINT_A.first, POINT_A.second) }
        delay(100)
        return world
    }

    private fun AutoVisitWorld.active() = engine.snapshot.value.consent?.travelModeActive(now) == true

    @Test
    fun turnOffTakesEffectAtOnceAndOutlivesTheWakeupsTimeLimit() = runTest {
        val world = busyWorld()
        val before = world.travel.applied.size
        assertNull(withTimeoutOrNull(9_000) { world.engine.stopTravelMode() })
        assertFalse(world.active())
        assertEquals(listOf<AutoVisitConsent?>(null), world.travel.applied.drop(before))
        delay(30_000)
        assertTrue(world.travel.applied.drop(before).all { it == null }, "never armed again")
        assertNull(world.engine.planTravelMode(POINT_A.first, POINT_A.second))
        assertEquals(TravelModeStatus.OFF, world.engine.snapshot.value.travelMode)
        assertEquals(2, world.consents().size, "the server learns about the stop")
        assertFalse(world.settings.hasKey(stopKey))
    }

    @Test
    fun aStopInterruptedByTheEndOfTheProcessIsFinishedAtTheNextStart() = runTest {
        val settings = MapSettings()
        val world = busyWorld(settings)
        withTimeoutOrNull(9_000) { world.engine.stopTravelMode() }
        // What another process would find now: the old consent and the request.
        val stored = MapSettings().also { it.map.putAll(settings.map) }
        val next = AutoVisitWorld(backgroundScope, settings = stored)
        assertFalse(next.active())
        assertNull(next.engine.tryStartBurst())
        next.engine.resume()
        assertNull(next.travel.applied.last())
        assertEquals(2, next.consents().size)
        assertFalse(stored.hasKey(stopKey))
        next.engine.startTravelMode(TravelModeDuration.WEEK)
        next.engine = next.newEngine()
        assertTrue(next.active(), "a used request does not stop a later consent")
    }

    @Test
    fun switchingOnAfterAWaitingStopWins() = runTest {
        val world = busyWorld()
        launch { world.engine.stopTravelMode() }
        delay(100)
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        assertTrue(world.active())
        assertNotNull(world.travel.applied.last())
        assertFalse(world.settings.hasKey(stopKey))
    }

    @Test
    fun aRevokeFromAClosedScreenIsStillCarriedOut() = runTest {
        val world = busyWorld()
        val screen = launch { world.engine.revoke() }
        delay(100)
        screen.cancel()
        delay(30_000)
        assertNull(world.engine.snapshot.value.consent)
        assertNotNull(world.consents().last().revokedAt)
        assertNull(world.travel.applied.last())
    }
}
