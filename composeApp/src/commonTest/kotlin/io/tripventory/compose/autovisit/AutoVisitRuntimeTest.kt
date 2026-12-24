package io.tripventory.compose.autovisit

import io.tripventory.compose.GoogleAccount
import io.tripventory.compose.GoogleAuthProvider
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.SettingsCacheStorage
import io.tripventory.shared.offline.places.PlaceCatalogSync
import io.tripventory.shared.offline.places.PlaceLocalStore
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame

/** The process-wide wiring: which account is watched, and that signing out always ends it. */
class AutoVisitRuntimeTest {
    private val settings = MapSettings()
    private val travel = FakeTravelMode()

    @BeforeTest
    fun install() {
        AutoVisitRuntime.signedOut()
        AutoVisitRuntime.settingsOverride = settings
        AutoVisitRuntime.travelMode = travel
    }

    @AfterTest
    fun uninstall() {
        AutoVisitRuntime.signedOut()
        AutoVisitRuntime.settingsOverride = null
        AutoVisitRuntime.travelMode = null
    }

    private fun bind(account: String): AutoVisitEngine {
        val store = PlaceLocalStore(SettingsCacheStorage(settings))
        val places = PlaceOfflineCatalogue(store, PlaceCatalogSync({ error("offline") }, store))
        return AutoVisitRuntime.bind(account, places, OfflineReadCache(settings, account), OfflineOutbox(settings, account))
    }

    private class Provider(private val logout: suspend () -> Unit) : GoogleAuthProvider {
        override suspend fun restoreSession(): GoogleAccount? = null
        override suspend fun signIn(languageTag: String): GoogleAccount = error("unused")
        override suspend fun signOut() = logout()
        override fun currentAccountOrNull(): GoogleAccount? = null
        override suspend fun accessTokenOrNull(): String? = null
    }

    @Test
    fun signOutEndsMonitoringEvenWhenTheLogoutRequestIsInterrupted() = runTest {
        val engine = bind("account-a")
        engine.startTravelMode(TravelModeDuration.WEEK)
        assertNotNull(travel.applied.last())
        val provider = AutoVisitAuthProvider(Provider {
            assertNull(travel.applied.last(), "monitoring ends before the network is used")
            throw CancellationException("screen closed")
        })
        assertFailsWith<CancellationException> { provider.signOut() }
        assertNull(travel.applied.last())
        assertNull(AutoVisitRuntime.headless())
        assertFalse(AutoVisitRuntime.isCurrent(engine))
        assertNull(engine.tryStartBurst())
    }

    @Test
    fun switchingAccountsReleasesThePreviousEngine() = runTest {
        val first = bind("account-a")
        assertSame(first, bind("account-a"))
        first.startTravelMode(TravelModeDuration.WEEK)
        val second = bind("account-b")
        assertNotSame(first, second)
        assertNull(travel.applied.last())
        assertFalse(AutoVisitRuntime.isCurrent(first))
        assertNull(first.tryStartBurst())
        assertNull(second.snapshot.value.consent)
        assertSame(second, AutoVisitRuntime.headless())
    }

    @Test
    fun eachMissingPermissionKeepsTravelModeOff() {
        fun blocked(precise: Boolean = true, background: Boolean = true, visible: Boolean = true, provider: Boolean = true) =
            TravelModePolicy.blockedBy(TravelModeAccess(precise, background, visible, provider))
        assertNull(blocked())
        assertEquals(TravelModeStatus.PRECISE_LOCATION_REQUIRED, blocked(precise = false))
        assertEquals(TravelModeStatus.BACKGROUND_LOCATION_REQUIRED, blocked(background = false))
        assertEquals(TravelModeStatus.NOTIFICATIONS_REQUIRED, blocked(visible = false))
        assertEquals(TravelModeStatus.LOCATION_DISABLED, blocked(provider = false))
        assertEquals(TravelModeStatus.PRECISE_LOCATION_REQUIRED, blocked(false, false, false, false))
    }
}
