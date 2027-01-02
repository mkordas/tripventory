package io.tripventory.compose.autovisit

import com.russhwolf.settings.Settings
import io.tripventory.shared.api.ExploreEdition
import io.tripventory.shared.api.ExploreMetadata
import io.tripventory.shared.api.PlaceSnapshotDto
import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.ExploreCatalogue
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.autovisit.VisitCircle
import io.tripventory.shared.explore.autovisit.VisitPointRole
import io.tripventory.shared.explore.autovisit.VisitProfile
import io.tripventory.shared.explore.autovisit.VisitSource
import io.tripventory.shared.explore.autovisit.VisitZone
import io.tripventory.shared.offline.OfflineExploreOverlay
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.places.AutoVisitCatalogue
import kotlinx.coroutines.CoroutineScope
import kotlinx.datetime.TimeZone

internal const val PLACE_A = "11111111-1111-4111-8111-111111111111"
internal const val PLACE_B = "22222222-2222-4222-8222-222222222222"

/** Synthetic places on open water; never a real sight. */
internal val POINT_A = 48.123456 to -30.654321
internal val POINT_B = 49.123456 to -30.654321

internal class MapSettings : Settings {
    val map = linkedMapOf<String, Any>()
    var failedStringWriteKey: String? = null
    var failedStringWrites: (String) -> Boolean = { false }
    override val keys: Set<String> get() = map.keys.toSet()
    override val size: Int get() = map.size
    override fun clear() { map.clear() }
    override fun remove(key: String) { map.remove(key) }
    override fun hasKey(key: String): Boolean = key in map
    override fun putInt(key: String, value: Int) { map[key] = value }
    override fun getInt(key: String, defaultValue: Int): Int = map[key] as? Int ?: defaultValue
    override fun getIntOrNull(key: String): Int? = map[key] as? Int
    override fun putLong(key: String, value: Long) { map[key] = value }
    override fun getLong(key: String, defaultValue: Long): Long = map[key] as? Long ?: defaultValue
    override fun getLongOrNull(key: String): Long? = map[key] as? Long
    override fun putString(key: String, value: String) {
        check(key != failedStringWriteKey && !failedStringWrites(key)) { "synthetic storage write failure" }
        map[key] = value
    }
    override fun getString(key: String, defaultValue: String): String = map[key] as? String ?: defaultValue
    override fun getStringOrNull(key: String): String? = map[key] as? String
    override fun putFloat(key: String, value: Float) { map[key] = value }
    override fun getFloat(key: String, defaultValue: Float): Float = map[key] as? Float ?: defaultValue
    override fun getFloatOrNull(key: String): Float? = map[key] as? Float
    override fun putDouble(key: String, value: Double) { map[key] = value }
    override fun getDouble(key: String, defaultValue: Double): Double = map[key] as? Double ?: defaultValue
    override fun getDoubleOrNull(key: String): Double? = map[key] as? Double
    override fun putBoolean(key: String, value: Boolean) { map[key] = value }
    override fun getBoolean(key: String, defaultValue: Boolean): Boolean = map[key] as? Boolean ?: defaultValue
    override fun getBooleanOrNull(key: String): Boolean? = map[key] as? Boolean
}

private fun profile(id: String, point: Pair<Double, Double>) = VisitProfile(
    geoEntityId = id, version = 1, mode = AutoVisitMode.AUTO, pointRole = VisitPointRole.VISIT_ZONE,
    visitZones = listOf(VisitZone("zone", circle = VisitCircle(point.first, point.second, 100.0, "synthetic zone"))),
    exclusionsReviewed = true, sources = listOf(VisitSource("https://example.test", "CC0", "Test")),
    reviewedOn = "2026-01-01", reviewer = "synthetic",
)

internal fun autoVisitSnapshot(bundle: String = "bundle-1", withProfiles: Boolean = true): PlaceSnapshotDto {
    val rows = listOf(PLACE_A to POINT_A, PLACE_B to POINT_B).mapIndexed { index, (id, point) ->
        PlaceSnapshotEntryDto(
            geoEntityId = id, entityType = "ATTRACTION", name = "Fixture $index",
            latitude = point.first, longitude = point.second, categoryCode = "LANDMARK", worldSetCodes = listOf("WORLD_UNESCO"),
            explore = ExploreMetadata(
                1, countryIso3s = listOf("FRA"), unescoRef = "${index + 1}", unescoKind = "CULTURAL",
                profileVersion = bundle, autoVisit = if (withProfiles) "AUTO" else "OFF",
                visitProfile = if (withProfiles) profile(id, point) else null,
            ),
        )
    }
    return PlaceSnapshotDto("edition-1", rows, ExploreEdition(2, mapOf("1" to "CULTURAL", "2" to "CULTURAL"), visitProfileVersion = bundle))
}

internal class FakeContext(private val outbox: OfflineOutbox) : AutoVisitContextSource {
    var edition: AutoVisitCatalogue? = AutoVisitCatalogue(
        "bundle-1", ExploreCatalogue.from(autoVisitSnapshot(), "en", profileVersion = "bundle-1")!!,
    )

    var historyDenied = false
    var historyGeneration = 0L
    override fun historyPermit(): () -> Boolean {
        val generation = historyGeneration
        val allowed = !historyDenied
        return { allowed && !historyDenied && historyGeneration == generation }
    }

    override suspend fun catalogue() = edition.takeIf { !historyDenied }
    var beforeExploreState: suspend () -> Unit = {}
    override suspend fun exploreState(): ExploreState {
        val current = historyPermit()
        beforeExploreState()
        if (!current()) throw AutoVisitHistoryUnavailable()
        return OfflineExploreOverlay.project(null, outbox.pending()).state
    }
}

internal class FakeTravelMode : TravelModePlatform {
    val applied = mutableListOf<AutoVisitConsent?>()
    var permissionRequests = 0
    override fun requestPermissions() { permissionRequests++ }
    override fun apply(consent: AutoVisitConsent?) { applied += consent }
}

internal class AutoVisitWorld(
    private val scope: CoroutineScope,
    val account: String = "account-a",
    val settings: MapSettings = MapSettings(),
    val travel: FakeTravelMode = FakeTravelMode(),
) {
    var now = 1_790_000_000_000L
    val outbox = OfflineOutbox(settings, account)
    val context = FakeContext(outbox)
    var engine = newEngine()

    /** A process restart: only what was persisted survives. */
    fun newEngine() = AutoVisitEngine(
        accountNamespace = account, settings = settings, outbox = OfflineOutbox(settings, account), context = context, scope = scope,
        travelMode = { travel }, clockMs = { now }, zone = { TimeZone.of("Europe/Warsaw") },
    )

    fun sample(point: Pair<Double, Double> = POINT_A, accuracyM: Double = 5.0, isMock: Boolean = false, ageMs: Long = 0) =
        AutoVisitSample(point.first, point.second, accuracyM, 0.0, now - ageMs, now, isMock)

    /** Stays at [point] for [seconds] with one fix every ten seconds. */
    suspend fun stay(
        trigger: AutoVisitTrigger, seconds: Int = 330, point: Pair<Double, Double> = POINT_A, accuracyM: Double = 5.0, isMock: Boolean = false,
    ): Int {
        var sealed = 0
        repeat(seconds / 10) {
            sealed += engine.process(sample(point, accuracyM, isMock), trigger).sealed
            now += 10_000
        }
        return sealed
    }

    suspend fun receipts() = outbox.pending().mapNotNull(AutoVisitMutations::receiptOf)
    suspend fun consents() = outbox.pending().mapNotNull(AutoVisitMutations::consentOf)
}
