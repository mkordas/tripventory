package io.tripventory.compose.autovisit

import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.SettingsCacheStorage
import io.tripventory.shared.offline.places.PlaceCatalogSync
import io.tripventory.shared.offline.places.PlaceLocalStore
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock

/** What a region, retry, reminder or dismissed status may do, without any Android class. */
class AutoVisitWakeupsTest {
    private val settings = MapSettings()

    private class Host : TravelModeHost {
        var blocked: TravelModeStatus? = null
        var startAllowed = true
        var valid = true
        var retryPossible = true
        var onReplan: suspend () -> Unit = {}
        val starts = mutableListOf<Long>()
        val shown = mutableListOf<Pair<TravelModeStatus, Boolean>>()
        var replans = 0
        override fun accepted() = valid
        override fun blockedStatus() = blocked
        override fun startBurst(endsAtMs: Long): Boolean = startAllowed.also { if (it) starts += endsAtMs }
        override fun requestStartRetry(endsAtMs: Long) = retryPossible
        override suspend fun replan() { replans++; onReplan() }
        override fun showStatus(consent: AutoVisitConsent, status: TravelModeStatus, reminder: Boolean) { shown += status to reminder }
    }

    private val host = Host()

    @BeforeTest
    fun install() {
        AutoVisitRuntime.signedOut()
        AutoVisitRuntime.settingsOverride = settings
        AutoVisitRuntime.travelMode = FakeTravelMode()
    }

    @AfterTest
    fun uninstall() {
        AutoVisitRuntime.signedOut()
        AutoVisitRuntime.settingsOverride = null
        AutoVisitRuntime.travelMode = null
    }

    private fun bind(): AutoVisitEngine {
        val store = PlaceLocalStore(SettingsCacheStorage(settings))
        val places = PlaceOfflineCatalogue(store, PlaceCatalogSync({ error("offline") }, store))
        return AutoVisitRuntime.bind("account-a", places, OfflineReadCache(settings, "account-a"), OfflineOutbox(settings, "account-a"))
    }

    private suspend fun engine(duration: TravelModeDuration = TravelModeDuration.WEEK) = bind().also { it.startTravelMode(duration) }

    @Test
    fun onlyArrivingAtAPlaceStartsABurst() = runTest {
        val wakeups = TravelModeWakeups(engine(), host)
        wakeups.onRegion(entering = false, rearm = false)
        wakeups.onRegion(entering = true, rearm = true)
        assertTrue(host.starts.isEmpty() && host.replans == 0)
        wakeups.onRegion(entering = false, rearm = true)
        assertEquals(1, host.replans)
        host.blocked = TravelModeStatus.PRECISE_LOCATION_REQUIRED
        wakeups.onRegion(entering = true, rearm = false)
        assertTrue(host.starts.isEmpty())
        host.blocked = null
        wakeups.onRegion(entering = true, rearm = false)
        wakeups.onRegion(entering = true, rearm = false)
        assertEquals(1, host.starts.size, "overlapping regions share one burst")
        assertTrue(host.shown.isEmpty(), "an ordinary burst leaves the status alone")
    }

    @Test
    fun aRefusedStartIsShownUntilALaterStartWorks() = runTest {
        val engine = engine()
        val wakeups = TravelModeWakeups(engine, host)
        host.startAllowed = false
        host.retryPossible = false
        wakeups.onRegion(entering = true, rearm = false)
        assertEquals(TravelModeStatus.BACKGROUND_START_DENIED, engine.snapshot.value.travelMode)
        host.startAllowed = true
        wakeups.onRegion(entering = true, rearm = false)
        assertEquals(1, host.starts.size)
        assertEquals(TravelModeStatus.ACTIVE, engine.snapshot.value.travelMode)
        assertEquals(listOf(TravelModeStatus.BACKGROUND_START_DENIED to false, TravelModeStatus.ACTIVE to false), host.shown.toList())
    }

    @Test
    fun aRetryRestoresTheStatusFromBeforeTheRefusal() = runTest {
        val engine = engine()
        val wakeups = TravelModeWakeups(engine, host)
        engine.reportTravelMode(TravelModeStatus.REOPEN_APP)
        host.startAllowed = false
        wakeups.onRegion(entering = true, rearm = false)
        assertNull(engine.tryStartBurst(), "the retry has a short reservation")
        host.startAllowed = true
        wakeups.onRetry(Clock.System.now().toEpochMilliseconds() + 60_000)
        assertEquals(TravelModeStatus.REOPEN_APP, engine.snapshot.value.travelMode, "a spent re-arm region is not hidden")
        assertEquals(TravelModeStatus.REOPEN_APP to false, host.shown.last())
    }

    @Test
    fun aWakeupOfAnEarlierConsentDoesNothing() = runTest {
        val engine = engine()
        val wakeups = TravelModeWakeups(engine, host)
        host.valid = false
        wakeups.onRegion(entering = true, rearm = false)
        wakeups.onRetry(Clock.System.now().toEpochMilliseconds() + 60_000)
        wakeups.onStatusDismissed()
        wakeups.onStartRefused()
        assertTrue(host.starts.isEmpty() && host.shown.isEmpty())
        assertEquals(TravelModeStatus.ACTIVE, engine.snapshot.value.travelMode)
        assertNotNull(engine.tryStartBurst(), "neither the reservation nor the hourly budget of the new consent is used")
    }

    @Test
    fun aRefusalLastsUntilABurstReallyStarts() = runTest {
        val wakeups = TravelModeWakeups(engine(), host)
        host.startAllowed = false
        host.retryPossible = false
        wakeups.onRegion(entering = true, rearm = false)

        val engine = restart()
        engine.reportTravelMode(TravelModeStatus.ACTIVE) // The app was opened and registered the regions again.
        assertEquals(TravelModeStatus.BACKGROUND_START_DENIED, engine.snapshot.value.travelMode)
        assertEquals(TravelModeStatus.BACKGROUND_START_DENIED, engine.shownStatus())
        engine.reportTravelMode(TravelModeStatus.LOCATION_DISABLED)
        assertEquals(TravelModeStatus.LOCATION_DISABLED, engine.shownStatus(), "what the owner can fix comes first")
        engine.reportTravelMode(TravelModeStatus.ACTIVE)
        assertEquals(TravelModeStatus.BACKGROUND_START_DENIED, engine.shownStatus())

        host.startAllowed = true
        TravelModeWakeups(engine, host).onRegion(entering = true, rearm = false)
        assertEquals(TravelModeStatus.ACTIVE, engine.snapshot.value.travelMode)

        engine.reportTravelMode(TravelModeStatus.BACKGROUND_START_DENIED)
        engine.stopTravelMode()
        engine.startTravelMode(TravelModeDuration.WEEK)
        engine.reportTravelMode(TravelModeStatus.ACTIVE)
        assertEquals(TravelModeStatus.ACTIVE, engine.shownStatus(), "a new consent starts afresh")
    }

    @Test
    fun aServiceThatCannotEnterTheForegroundFreesTheNextArrival() = runTest {
        val engine = engine()
        val wakeups = TravelModeWakeups(engine, host)
        wakeups.onRegion(entering = true, rearm = false) // Android accepted the start, then refused the foreground.
        wakeups.onStartRefused()
        assertEquals(TravelModeStatus.BACKGROUND_START_DENIED to false, host.shown.last())
        assertNotNull(engine.tryStartBurst())
    }

    @Test
    fun aLateOrBlockedRetryStartsNothing() = runTest {
        val engine = engine()
        val wakeups = TravelModeWakeups(engine, host)
        val now = Clock.System.now().toEpochMilliseconds()
        wakeups.onRetry(now - 1)
        host.blocked = TravelModeStatus.LOCATION_DISABLED
        wakeups.onRetry(now + 60_000)
        host.blocked = null
        engine.stopTravelMode()
        wakeups.onRetry(now + 60_000)
        assertTrue(host.starts.isEmpty())
    }

    @Test
    fun theReminderShowsNothingAfterASignOutDuringItsReplan() = runTest {
        val wakeups = TravelModeWakeups(engine(TravelModeDuration.UNTIL_OFF), host)
        wakeups.onReminder()
        assertEquals(listOf(TravelModeStatus.ACTIVE to true), host.shown.toList())
        host.onReplan = { AutoVisitRuntime.signedOut() }
        wakeups.onReminder()
        assertEquals(1, host.shown.size)
    }

    @Test
    fun aDismissedStatusReturnsOnlyWhileTravelModeIsOn() = runTest {
        val first = engine()
        first.reportTravelMode(TravelModeStatus.LOCATION_DISABLED)
        val restarted = restart()
        TravelModeWakeups(restarted, host).onStatusDismissed()
        assertEquals(listOf(TravelModeStatus.LOCATION_DISABLED to false), host.shown.toList())
        restarted.stopTravelMode()
        TravelModeWakeups(restarted, host).onStatusDismissed()
        assertEquals(1, host.shown.size)
    }

    @Test
    fun turningOffWorksForTheSameAccountAlsoFromAnEarlierConsent() {
        val account = "google:account-a"
        val earlier = TravelModeBinding(account, AutoVisitConsent("epoch-1", 1, backgroundEndsAtMs = 5)).encoded()
        fun allowed(by: String, token: String?, binding: String? = earlier) = TravelModeBinding.mayTurnOff(by, token, "token", binding)
        assertTrue(allowed(account, "token"), "the stored consent may already be a later one")
        assertTrue(allowed(account, null) && allowed(account, ""), "a status without a token")
        assertTrue(allowed(account, "token", TravelModeBinding(account, AutoVisitConsent("epoch-1", 1)).encoded()))
        assertFalse(allowed("google:account-b", "token"))
        assertFalse(allowed("google", "token"), "one account name may start another")
        assertFalse(allowed(account, "older-token"))
        assertFalse(allowed(account, "token", null))
    }

    /** A new engine that knows only what was stored. */
    private fun restart(): AutoVisitEngine {
        AutoVisitRuntime.signedOut()
        return bind()
    }
}
