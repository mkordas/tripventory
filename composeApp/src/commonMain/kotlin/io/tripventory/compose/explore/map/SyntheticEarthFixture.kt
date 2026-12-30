package io.tripventory.compose.explore.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import io.tripventory.shared.earth.EarthImageryDecision
import io.tripventory.shared.earth.EarthImageryDescriptor
import io.tripventory.shared.earth.EarthImageryKind
import io.tripventory.shared.earth.EarthImageryPermissionStatus
import io.tripventory.shared.earth.EarthImageryPermissions
import io.tripventory.shared.earth.EarthImageryRequest
import io.tripventory.shared.earth.EarthImageryUse
import io.tripventory.shared.earth.EarthPolicy
import io.tripventory.shared.explore.GeoBounds
import kotlinx.coroutines.delay
import kotlin.time.Instant

internal const val SYNTHETIC_EARTH_SOURCE = "tripventory-synthetic-earth-evidence"
internal val LocalSyntheticEarthFixture = staticCompositionLocalOf<SyntheticEarthFixture?> { null }

/** Local, explicitly synthetic browser evidence. It never issues an Online registry selection or a provider URL. */
internal class SyntheticEarthFixture(
    jpeg: ByteArray,
    private val now: () -> Instant,
    val expiresAt: Instant,
    private val failTiles: Boolean = false,
    private val partialTiles: Boolean = false,
    val registrationOffsetMeters: Double = 0.0,
) {
    private val bytes = jpeg.copyOf()
    init { require(bytes.isNotEmpty() && bytes.size <= 128 * 1024) }

    val descriptor = EarthImageryDescriptor(
        sourceId = SYNTHETIC_EARTH_SOURCE, edition = "test-only",
        authoritativeUrl = "urn:tripventory:synthetic-earth-evidence",
        accessedAt = now(), layer = "generated-local-tile", crs = "EPSG:3857", matrixOrder = "synthetic",
        coverage = GeoBounds(-90.0, -180.0, 90.0, 180.0), nativeMetersPerPixel = 1.0,
        acquisitionInterval = null, credit = "Tripventory generated test image — not satellite data",
        networkDestination = "Local synthetic fixture (no network)", attributionRequired = true,
        rateLimit = null, imageryKind = EarthImageryKind.AERIAL,
        permissions = EarthImageryPermissions(
            display = EarthImageryPermissionStatus.ALLOWED, memory = EarthImageryPermissionStatus.ALLOWED,
        ),
        editionExpiresAt = expiresAt,
    )

    fun eligible(): Boolean = now() >= descriptor.accessedAt && now() < expiresAt

    fun decision(key: TileKey): EarthImageryDecision.Allowed? {
        if (!eligible() || partialTiles && (key.x + key.y) % 3 == 0) return null
        val request = EarthImageryRequest(
            descriptor.sourceId, descriptor.edition, descriptor.layer, descriptor.matrixOrder,
            key.z, key.x.toLong(), key.y.toLong(), "1x", "default",
        )
        return EarthPolicy.resolve(descriptor, request, EarthImageryUse.DISPLAY, tileBounds(key), now())
            as? EarthImageryDecision.Allowed
    }

    /** No HTTP client or destination is reachable from this job, including the deliberate failure fixture. */
    fun job(decision: EarthImageryDecision.Allowed, canRequest: () -> Boolean): EarthJob =
        EarthJob(decision, { eligible() && canRequest() }) {
            if (failTiles) EarthResponse(status = 503) else EarthResponse(status = 200, jpeg = bytes)
        }
}

@Composable
internal fun rememberSyntheticEarthEligible(fixture: SyntheticEarthFixture?): Boolean {
    var eligible by remember(fixture) { mutableStateOf(fixture?.eligible() == true) }
    LaunchedEffect(fixture) {
        while (fixture?.eligible() == true) {
            eligible = true
            delay(250L)
        }
        eligible = false
    }
    return eligible
}
