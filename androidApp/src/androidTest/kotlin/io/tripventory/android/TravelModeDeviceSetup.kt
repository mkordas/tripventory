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
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Prepares a debug build for the manual checks in `docs/testing/TRAVEL_MODE_DEVICE_TEST.md`, because the user-facing
 * switch arrives with TV-824. It exists only in the test APK, asserts nothing about the device, and is skipped unless
 * `travelMode` is passed (`today`, `week`, `until_off`, `off` or `revoke`).
 *
 * It replaces the stored places with one synthetic place at `latitude`/`longitude`, so use a build without sign-in.
 */
@RunWith(AndroidJUnit4::class)
class TravelModeDeviceSetup {
    @Test
    fun prepare() {
        val arguments = InstrumentationRegistry.getArguments()
        val mode = arguments.getString("travelMode")
        assumeTrue("Manual device preparation only", mode != null)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        runBlocking {
            withContext(Dispatchers.Main) {
                AndroidTravelMode.install(context)
                val store = PlaceLocalStore(OfflineStorageProvider.cacheStorage(SettingsCacheStorage()))
                val latitude = arguments.getString("latitude")?.toDouble()
                val longitude = arguments.getString("longitude")?.toDouble()
                if (latitude != null && longitude != null) store.save(syntheticPlace(latitude, longitude))
                val places = PlaceOfflineCatalogue(store, PlaceCatalogSync({ error("Device preparation is offline") }, store))
                val engine = AutoVisitRuntime.bind(ACCOUNT, places, OfflineReadCache(namespace = ACCOUNT), OfflineOutbox(namespace = ACCOUNT))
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
        val profile = VisitProfile(
            geoEntityId = PLACE_ID, version = 1, mode = AutoVisitMode.AUTO, pointRole = VisitPointRole.VISIT_ZONE,
            visitZones = listOf(VisitZone("zone", circle = VisitCircle(latitude, longitude, 100.0, "synthetic device test"))),
            exclusionsReviewed = true, dwellSeconds = 60,
            sources = listOf(VisitSource("https://example.test", "CC0", "Test")),
            reviewedOn = "2026-01-01", reviewer = "synthetic",
        )
        val place = PlaceSnapshotEntryDto(
            geoEntityId = PLACE_ID, entityType = "ATTRACTION", name = "Travel Mode test place",
            latitude = latitude, longitude = longitude, categoryCode = "LANDMARK", worldSetCodes = listOf("WORLD_UNESCO"),
            explore = ExploreMetadata(
                1, countryIso3s = listOf("FRA"), unescoRef = "1", unescoKind = "CULTURAL",
                profileVersion = BUNDLE, autoVisit = "AUTO", visitProfile = profile,
            ),
        )
        return PlaceSnapshotDto("device-test", listOf(place), ExploreEdition(1, mapOf("1" to "CULTURAL"), visitProfileVersion = BUNDLE))
    }

    private companion object {
        const val ACCOUNT = "local"
        const val BUNDLE = "device-test"
        const val PLACE_ID = "11111111-1111-4111-8111-111111111111"
    }
}
