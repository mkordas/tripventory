package io.tripventory.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.tripventory.compose.autovisit.AutoVisitRuntime
import io.tripventory.compose.autovisit.TravelModeDuration
import io.tripventory.shared.api.ExploreEdition
import io.tripventory.shared.api.ExploreMetadata
import io.tripventory.shared.api.PlaceSnapshotDto
import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.autovisit.VisitCircle
import io.tripventory.shared.explore.autovisit.VisitPointRole
import io.tripventory.shared.explore.autovisit.VisitProfile
import io.tripventory.shared.explore.autovisit.VisitSource
import io.tripventory.shared.explore.autovisit.VisitZone
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.SettingsCacheStorage
import io.tripventory.shared.offline.places.PlaceCatalogSync
import io.tripventory.shared.offline.places.PlaceLocalStore
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import io.tripventory.shared.offline.store.OfflineStorageProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/**
 * Prepares a debug build for the manual checks in `docs/testing/TRAVEL_MODE_DEVICE_TEST.md`, because the user-facing
 * switch arrives with TV-824. It exists only in the test APK, asserts nothing about the device, and is a no-op unless
 * `travelMode` is passed (`today`, `week`, `until_off`, `off` or `revoke`).
 *
 * With `latitude`/`longitude` it replaces the stored places with one new synthetic place there. Its ID is new each time,
 * because a place that was already detected is neither watched nor detected again. It prepares the account that is
 * signed in, or the local profile.
 */
@RunWith(AndroidJUnit4::class)
class TravelModeDeviceSetup {
    @Test
    fun prepare() {
        val arguments = InstrumentationRegistry.getArguments()
        val mode = arguments.getString("travelMode")
        // The standard instrumentation suite discovers this manual setup entry point.
        // Android's XML reporter counts assumption violations as failures; without explicit
        // instructions, do not access the app, account or stored locations at all.
        if (mode == null) {
            require(arguments.getString("latitude") == null && arguments.getString("longitude") == null) {
                "Coordinates require explicit travelMode"
            }
            return
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        runBlocking {
            withContext(Dispatchers.Main) {
                AndroidTravelMode.install(context)
                val store = PlaceLocalStore(OfflineStorageProvider.cacheStorage(SettingsCacheStorage()))
                val latitude = arguments.getString("latitude")?.toDouble()
                val longitude = arguments.getString("longitude")?.toDouble()
                if (latitude != null && longitude != null) store.save(syntheticPlace(latitude, longitude))
                val account = AutoVisitRuntime.headless()?.accountNamespace ?: "local"
                val places = PlaceOfflineCatalogue(store, PlaceCatalogSync({ error("Device preparation is offline") }, store))
                val engine = AutoVisitRuntime.bind(account, places, OfflineReadCache(namespace = account), OfflineOutbox(namespace = account))
                when (mode) {
                    "today" -> engine.startTravelMode(TravelModeDuration.TODAY)
                    "week" -> engine.startTravelMode(TravelModeDuration.WEEK)
                    "until_off" -> engine.startTravelMode(TravelModeDuration.UNTIL_OFF)
                    "off" -> engine.stopTravelMode()
                    "revoke" -> engine.revoke()
                    else -> error("Unknown travelMode")
                }
            }
        }
    }

    /** One reviewed-looking 100 m zone with the shortest allowed stay (one minute). Not a real sight. */
    private fun syntheticPlace(latitude: Double, longitude: Double): PlaceSnapshotDto {
        val placeId = UUID.randomUUID().toString()
        val profile = VisitProfile(
            geoEntityId = placeId, version = 1, mode = AutoVisitMode.AUTO, pointRole = VisitPointRole.VISIT_ZONE,
            visitZones = listOf(VisitZone("zone", circle = VisitCircle(latitude, longitude, 100.0, "synthetic device test"))),
            exclusionsReviewed = true, dwellSeconds = 60,
            sources = listOf(VisitSource("https://example.test", "CC0", "Test")),
            reviewedOn = "2026-01-01", reviewer = "synthetic",
        )
        val place = PlaceSnapshotEntryDto(
            geoEntityId = placeId, entityType = "ATTRACTION", name = "Travel Mode test place",
            latitude = latitude, longitude = longitude, categoryCode = "LANDMARK", worldSetCodes = listOf("WORLD_UNESCO"),
            explore = ExploreMetadata(
                1, countryIso3s = listOf("FRA"), unescoRef = "1", unescoKind = "CULTURAL",
                profileVersion = BUNDLE, autoVisit = "AUTO", visitProfile = profile,
            ),
        )
        return PlaceSnapshotDto("device-test", listOf(place), ExploreEdition(1, mapOf("1" to "CULTURAL"), visitProfileVersion = BUNDLE))
    }

    private companion object {
        const val BUNDLE = "device-test"
    }
}
