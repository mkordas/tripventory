package io.tripventory.compose.autovisit

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** Switching off while the engine is busy, for example loading the catalogue on a slow phone. */
class AutoVisitWithdrawalTest {
    private val stopKey = "tripventory.autovisit.v1.account-a.requested.travel_mode"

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
    fun aRevokeTakesEffectAtOnceAndOutlivesItsScreen() = runTest {
        val world = busyWorld()
        val screen = launch { world.engine.revoke() }
        delay(100)
        screen.cancel()
        assertNull(world.engine.snapshot.value.consent)
        assertNull(world.travel.applied.last())
        delay(30_000)
        assertNull(world.engine.snapshot.value.consent)
        assertNotNull(world.consents().last().revokedAt)
        assertNull(world.travel.applied.last())
    }

    @Test
    fun everyInterruptedWithdrawalIsFinishedAtTheNextStart() = runTest {
        val settings = MapSettings()
        val world = AutoVisitWorld(backgroundScope, settings = settings)
        world.engine.setForegroundEnabled(true)
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        world.context.beforeExploreState = { delay(20_000) }
        launch { world.engine.planTravelMode(POINT_A.first, POINT_A.second) }
        delay(100)

        launch { world.engine.setForegroundEnabled(false) }
        delay(100)
        assertEquals(false, world.engine.snapshot.value.consent?.foreground)
        assertTrue(world.active(), "Travel Mode is a separate consent")
        val withoutExplore = AutoVisitWorld(backgroundScope, settings = MapSettings().also { it.map.putAll(settings.map) })
        assertFalse(withoutExplore.active(), "hidden until the withdrawal is committed")
        withoutExplore.settings.failedStringWrites = { true }
        assertNotNull(withoutExplore.engine.finishWithdrawals()?.backgroundEndsAtMs, "still hidden, but not switched off")
        withoutExplore.settings.failedStringWrites = { false }
        assertNull(withoutExplore.engine.finishWithdrawals())
        assertNotNull(withoutExplore.engine.tryStartBurst(), "the wakeup that started the process may go on")
        assertEquals(false, withoutExplore.engine.snapshot.value.consent?.foreground)
        assertTrue(withoutExplore.active())
        assertFalse(withoutExplore.consents().last().standingForeground)

        launch { world.engine.revoke() }
        delay(100)
        val revoked = AutoVisitWorld(backgroundScope, settings = MapSettings().also { it.map.putAll(settings.map) })
        assertNull(revoked.engine.snapshot.value.consent)
        revoked.engine.resume()
        assertNull(revoked.travel.applied.last())
        assertNotNull(revoked.consents().last().revokedAt)
        assertTrue(revoked.settings.keys.none { ".requested." in it })
    }

    @Test
    fun aSecondTapKeepsTheOnlyStoredStop() = runTest {
        val key = "tripventory.autovisit.v1.account-a"
        val world = AutoVisitWorld(backgroundScope)
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        world.settings.failedStringWrites = { it == key || it == "$key.safety" }
        repeat(2) { assertFailsWith<IllegalStateException> { world.engine.stopTravelMode() } }
        world.settings.failedStringWrites = { false }
        world.engine = world.newEngine()
        assertFalse(world.active())
        world.engine.resume()
        assertFalse(world.active())
        assertFalse(world.settings.hasKey(stopKey))
    }

    @Test
    fun anInterruptedStopEndsAtTheTimeOfTheTap() = runTest {
        val settings = MapSettings()
        val world = busyWorld(settings)
        val tap = world.now
        withTimeoutOrNull(9_000) { world.engine.stopTravelMode() }
        val next = AutoVisitWorld(backgroundScope, settings = MapSettings().also { it.map.putAll(settings.map) })
        next.now = tap + 3 * TravelModePolicy.DAY_MS
        next.engine = next.newEngine()
        next.engine.resume()
        assertEquals(Instant.fromEpochMilliseconds(tap).toString(), next.consents().last().backgroundEndsAt)
    }

    @Test
    fun aReleasedEngineNeitherWritesNorTouchesThePlatformOfTheNextOne() = runTest {
        val scope = CoroutineScope(backgroundScope.coroutineContext + Job())
        val old = AutoVisitWorld(scope)
        old.engine.startTravelMode(TravelModeDuration.WEEK)
        old.context.beforeExploreState = { delay(20_000) }
        launch { runCatching { old.engine.planTravelMode(POINT_A.first, POINT_A.second) } }
        delay(100)
        launch { old.engine.resume() } // Waits for the lock and would then apply the consent again.
        launch { old.engine.stopTravelMode() }
        delay(100)
        old.engine.release()
        old.settings.clear() // The account was erased through its next engine.
        val applied = old.travel.applied.size
        delay(60_000)
        assertEquals(applied, old.travel.applied.size)
        assertTrue(old.settings.keys.isEmpty(), old.settings.keys.toString())
    }

    @Test
    fun aLateResultOfAReleasedEngineDoesNotReachThePlatform() = runTest {
        val scope = CoroutineScope(backgroundScope.coroutineContext + Job())
        val old = AutoVisitWorld(scope)
        old.engine.startTravelMode(TravelModeDuration.WEEK)
        old.context.beforeExploreState = { delay(20_000) }
        // Resuming runs after the first slow read; its result for the platform then waits for the second one.
        repeat(2) {
            launch { old.engine.planTravelMode(POINT_A.first, POINT_A.second) }
            delay(100)
            if (it == 0) launch { old.engine.resume() }
            delay(100)
        }
        delay(25_000)
        old.engine.release()
        val applied = old.travel.applied.size
        delay(60_000)
        assertEquals(applied, old.travel.applied.size)
    }

    @Test
    fun aReleasedEngineKeepsTheStoredRequestOfItsAccount() = runTest {
        val scope = CoroutineScope(backgroundScope.coroutineContext + Job())
        val old = AutoVisitWorld(scope)
        old.engine.startTravelMode(TravelModeDuration.WEEK)
        old.context.beforeExploreState = { delay(20_000) }
        launch { old.engine.planTravelMode(POINT_A.first, POINT_A.second) }
        delay(100)
        launch { old.engine.resume() }
        delay(100)
        old.engine.release()
        old.settings.putLong(stopKey, old.now) // A late "Turn off" for the account that has just signed out.
        delay(60_000)
        assertFalse(AutoVisitWorld(backgroundScope, settings = old.settings).active())
    }

    @Test
    fun nothingIsSentWhileARevokeWaits() = runTest {
        val world = AutoVisitWorld(backgroundScope)
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        world.stay(AutoVisitTrigger.GEOFENCE)
        val receipt = world.outbox.pending().last()
        assertTrue(world.engine.maySendAutomatic(receipt))
        world.context.beforeExploreState = { delay(20_000) }
        launch { world.engine.planTravelMode(POINT_A.first, POINT_A.second) }
        delay(100)
        val sending = async { world.engine.maySendAutomatic(receipt) } // Asked before the revoke, answered after it.
        delay(100)
        launch { world.engine.revoke() }
        assertFalse(sending.await())
    }

    @Test
    fun aFailedSwitchOnIsNeverSentAndALaterRevokeIsNotOlder() = runTest {
        val key = "tripventory.autovisit.v1.account-a"
        val world = AutoVisitWorld(backgroundScope)
        world.engine.setForegroundEnabled(true)
        world.now += 1_000
        var writes = 0
        world.settings.failedStringWrites = { it == key && ++writes == 2 } // The revision is stored, the consent is not.
        assertFailsWith<IllegalStateException> { world.engine.startTravelMode(TravelModeDuration.WEEK) }
        world.settings.failedStringWrites = { false }
        assertFalse(world.active())
        assertEquals(listOf<String?>(null), world.consents().map { it.backgroundStartedAt })
        world.engine.revoke()
        val revoke = world.consents().last()
        assertNotNull(revoke.revokedAt)
        assertEquals(world.now, revoke.epochRevision)
    }

    @Test
    fun aSwitchOnThatNeverFinishedIsNotSentAndTakenBack() = runTest {
        val key = "tripventory.autovisit.v1.account-a"
        // The very first switch-on, and one on top of a running Travel Mode.
        for (running in listOf(false, true)) {
            val world = AutoVisitWorld(backgroundScope)
            if (running) world.engine.startTravelMode(TravelModeDuration.WEEK)
            val before = world.outbox.pending()
            world.now += 1_000
            var writes = 0
            // Neither the consent nor its removal can be stored, as when the process ends right after queueing.
            world.settings.failedStringWrites = { if (it == key) writes++; writes > 1 }
            assertFailsWith<IllegalStateException> { world.engine.setForegroundEnabled(true) }
            world.settings.failedStringWrites = { false }
            val leftover = (world.outbox.pending() - before.toSet()).single()
            assertFalse(world.engine.maySendAutomatic(leftover))
            before.forEach { assertTrue(world.engine.maySendAutomatic(it)) }
            val next = AutoVisitWorld(backgroundScope, settings = world.settings)
            assertFalse(next.engine.maySendAutomatic(leftover), "also after a restart")
            val changes = next.engine.queuedChanges.value
            next.engine.resume()
            assertTrue(next.engine.queuedChanges.value > changes, "visits behind it can be sent now")
            assertEquals(before, next.outbox.pending())
            assertEquals(running, next.active())
            if (running) {
                next.engine.stopTravelMode()
                assertTrue(next.consents().last().epochRevision > next.consents().first().epochRevision)
            }
        }
    }

    @Test
    fun removingAnInterruptedStartSignalsTheQueueEvenWhenStateSavingFails() = runTest {
        val key = "tripventory.autovisit.v1.account-a"
        val world = AutoVisitWorld(backgroundScope)
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        world.stay(AutoVisitTrigger.GEOFENCE)
        val before = world.outbox.pending()
        assertTrue(world.receipts().isNotEmpty())
        world.now += 1_000
        var writes = 0
        world.settings.failedStringWrites = { if (it == key) writes++; writes > 1 }
        assertFailsWith<IllegalStateException> { world.engine.setForegroundEnabled(true) }
        world.settings.failedStringWrites = { false }
        val leftover = (world.outbox.pending() - before.toSet()).single()
        val next = AutoVisitWorld(backgroundScope, settings = world.settings)
        assertFalse(next.engine.maySendAutomatic(leftover))
        val signal = next.engine.queuedChanges.value
        // The queue is writable, but clearing the unfinished local marker fails.
        next.settings.failedStringWrites = { it == key }
        assertFailsWith<IllegalStateException> { next.engine.resume() }
        assertEquals(before, next.outbox.pending())
        assertTrue(next.engine.queuedChanges.value > signal)
        assertFalse(next.engine.maySendAutomatic(leftover))
        next.settings.failedStringWrites = { false }
        next.engine.resume()
        assertEquals(before, next.outbox.pending())
        before.forEach { assertTrue(next.engine.maySendAutomatic(it)) }
    }

    @Test
    fun aDamagedJournalDoesNotHideAnInterruptedRevokeFromTheServer() = runTest {
        val key = "tripventory.autovisit.v1.account-a"
        val world = AutoVisitWorld(backgroundScope)
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        world.settings.failedStringWrites = { it != key && it != "$key.safety" } // Ends before the revoke is queued.
        assertFailsWith<IllegalStateException> { world.engine.revoke() }
        world.settings.failedStringWrites = { false }
        world.settings.putString("$key.safety", "damaged")
        world.engine = world.newEngine()
        world.engine.resume()
        assertNull(world.engine.snapshot.value.consent)
        assertNotNull(world.consents().single().revokedAt)
    }

    @Test
    fun aTurnOffDuringAFailingWakeupIsNotReportedAsRunning() = runTest {
        val settings = MapSettings()
        val first = AutoVisitWorld(backgroundScope, settings = settings)
        first.engine.setForegroundEnabled(true)
        first.engine.startTravelMode(TravelModeDuration.WEEK)
        settings.putLong("tripventory.autovisit.v1.account-a.requested.foreground", first.now)
        val world = AutoVisitWorld(backgroundScope, settings = settings)
        var tapped = false
        settings.failedStringWrites = {
            if (!tapped) { // The tap comes while the wakeup holds the engine.
                tapped = true
                launch(start = CoroutineStart.UNDISPATCHED) { runCatching { world.engine.stopTravelMode() } }
            }
            true
        }
        val remaining = world.engine.finishWithdrawals()
        assertNotNull(remaining)
        assertFalse(remaining.travelModeActive(world.now))
    }

    @Test
    fun aFullQueueKeepsTheConsentOfAWaitingVisit() {
        fun consent(epoch: String, revision: Long, revoked: Boolean = false) =
            AutoVisitMutations.consent("11111111-1111-4111-8111-111111111111", AutoVisitConsent(epoch, revision), 1L, revoked)
        assertTrue(isSupersededConsent(consent("e", 1), "e", setOf(2)))
        assertFalse(isSupersededConsent(consent("e", 2), "e", setOf(2)), "a queued visit needs it")
        assertFalse(isSupersededConsent(consent("other", 1), "e", emptySet()))
        assertFalse(isSupersededConsent(consent("e", 1, revoked = true), "e", emptySet()))
    }

    @Test
    fun aTravelModeStopDoesNotEndExploreDetection() = runTest {
        val world = AutoVisitWorld(backgroundScope)
        world.engine.setForegroundEnabled(true)
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        val capture = world.engine.snapshot.value.consent
        world.engine.stopTravelMode()
        assertTrue(world.engine.snapshot.value.consent.sameForegroundGrant(capture))
        assertEquals(1, world.stay(AutoVisitTrigger.FOREGROUND))
        world.engine.setForegroundEnabled(false)
        assertFalse(world.engine.snapshot.value.consent.sameForegroundGrant(capture))
        world.now += 1_000
        world.engine.setForegroundEnabled(true)
        assertFalse(world.engine.snapshot.value.consent.sameForegroundGrant(capture), "a new permission needs a new capture")
    }
}
