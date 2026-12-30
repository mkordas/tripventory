package io.tripventory.shared.autopilot

import io.tripventory.shared.offline.OfflineCacheStorage
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Offline First regional pack manager (AP15).
 *
 * Strictly complies with OD-38 / TV-888:
 * - Bundles ONLY first-party Tripventory data (catalogue metadata, scores, ferry ports,
 *   airports, negative bridge/tunnel corridors, and Tripventory vector territory outlines).
 * - ZERO CARTO raster tile caching/downloading/proxying!
 * - Real SHA-256 checksum verification over actual serialized pack payloads.
 * - Persists installed/previous pack index in [OfflineCacheStorage] across cold starts.
 */

@Serializable
enum class PackInstallState {
    NOT_INSTALLED,
    DOWNLOADING,
    VERIFYING,
    INSTALLED,
    CORRUPT_ROLLED_BACK,
    INSUFFICIENT_STORAGE
}

@Serializable
data class OfflineRegionPackManifest(
    val packId: String,
    val regionLabel: String,
    val version: String,
    val updatedOn: String,
    val sizeBytes: Long,
    val sha256Checksum: String,
    val placeCount: Int,
    val profileCount: Int,
    val airportCount: Int,
    val ferryPortCount: Int,
    val includesCartoTiles: Boolean = false,
    val basemapNotice: String = "Includes Tripventory offline vector atlas outlines only. CARTO raster tiles require a live connection per provider terms."
) {
    init {
        require(!includesCartoTiles) { "OD-38 forbids bundling or pre-downloading CARTO tiles in offline packs" }
    }
}

@Serializable
data class OfflinePackPlaceRef(
    val geoEntityId: String,
    val name: String,
    val countryIso3: String,
    val latitude: Double,
    val longitude: Double,
    val categoryCode: String,
    val scoreTen: Double? = null,
    val hasProfile: Boolean = false,
    val autoVisitMode: String = "OFF",
    val visitRadiusMeters: Double = 250.0
)

@Serializable
data class OfflineRegionPackPayload(
    val packId: String,
    val version: String,
    val regionLabel: String,
    val ferryPorts: List<FerryPortNode>,
    val waterCorridors: List<WaterCorridor>,
    val roadBridgeCorridors: List<RoadBridgeTunnelCorridor>,
    val countryCodes: List<String>,
    val places: List<OfflinePackPlaceRef> = emptyList(),
    val airports: List<AirportGeoRef> = emptyList(),
    val includesCartoTiles: Boolean = false
)

@Serializable
data class InstalledPackRecord(
    val manifest: OfflineRegionPackManifest,
    val installedAtEpochMillis: Long,
    val previousVersion: String? = null,
    val state: PackInstallState = PackInstallState.INSTALLED
)

@Serializable
private data class PersistedPackIndex(
    val installed: Map<String, InstalledPackRecord> = emptyMap(),
    val previous: Map<String, InstalledPackRecord> = emptyMap()
)

@Serializable
data class OfflineSyncReconciliation(
    val totalDurablePoints: Long,
    val pendingTrackPoints: Long,
    val validReceiptsCount: Int,
    val expiredReceiptsCount: Int,
    val receiptExpiryNotice: String?
)

class OfflineRegionPackManager(
    private val storage: OfflineCacheStorage? = null,
    private val accountNamespace: String = "global"
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val indexKey = "tripventory.autopilot.packs.v1.$accountNamespace"
    private val payloadPrefix = "tripventory.autopilot.pack_payload.v1.$accountNamespace."

    private val installed = LinkedHashMap<String, InstalledPackRecord>()
    private val previous = LinkedHashMap<String, InstalledPackRecord>()

    private val bundledPayloads: Map<String, OfflineRegionPackPayload> by lazy {
        listOf(
            OfflineRegionPackPayload(
                packId = "eu-alps-garda",
                version = "2026.12.30-2",
                regionLabel = "Northern Italy & Lake Garda",
                ferryPorts = LocalGeoContextResolver.DEFAULT_FERRY_PORTS.filter { it.portId.startsWith("IT-GARDA") },
                waterCorridors = LocalGeoContextResolver.DEFAULT_WATER_CORRIDORS.filter { it.corridorId.startsWith("GARDA-") },
                roadBridgeCorridors = LocalGeoContextResolver.DEFAULT_ROAD_BRIDGE_CORRIDORS.filter { it.corridorId == "GARDESANA-EAST" },
                countryCodes = listOf("ITA", "AUT", "CHE", "SVN"),
                places = listOf(
                    OfflinePackPlaceRef("49e548dc-0390-58bc-b57c-a56913dadc3f", "Malcesine Scaliger Castle", "ITA", 45.7663, 10.80879, "LANDMARK", 8.8, hasProfile = true, autoVisitMode = "AUTO", visitRadiusMeters = 75.0),
                    OfflinePackPlaceRef("86da5366-7104-57ee-9500-c3e32fa15e9b", "Torri del Benaco Castle", "ITA", 45.6095, 10.6865, "CASTLE", 8.4, hasProfile = true, autoVisitMode = "SUGGEST", visitRadiusMeters = 90.0),
                    OfflinePackPlaceRef("430e3ba4-4b72-5836-9c07-18fe860c870c", "Limone sul Garda", "ITA", 45.8142, 10.7938, "TOWN", 8.5, hasProfile = true, autoVisitMode = "SUGGEST", visitRadiusMeters = 250.0)
                ),
                airports = listOf(
                    AirportGeoRef("BGY", 45.6739, 9.7042),
                    AirportGeoRef("VRN", 45.3957, 10.8885),
                    AirportGeoRef("MXP", 45.6306, 8.7281)
                )
            ),
            OfflineRegionPackPayload(
                packId = "eu-spain-costa-blanca",
                version = "2026.12.30-2",
                regionLabel = "Spain & Costa Blanca",
                ferryPorts = emptyList(),
                waterCorridors = emptyList(),
                roadBridgeCorridors = emptyList(),
                countryCodes = listOf("ESP", "PRT", "AND"),
                places = listOf(
                    OfflinePackPlaceRef("cfa30dec-c2d8-5197-ad8c-4336e2a826df", "Santa Barbara Castle", "ESP", 38.3490, -0.4778, "CASTLE", 8.5, hasProfile = true, autoVisitMode = "SUGGEST", visitRadiusMeters = 120.0)
                ),
                airports = listOf(
                    AirportGeoRef("ALC", 38.2822, -0.5582),
                    AirportGeoRef("VLC", 39.4893, -0.4816)
                )
            ),
            OfflineRegionPackPayload(
                packId = "eu-north-sea-crossings",
                version = "2026.12.30-2",
                regionLabel = "Channel, Baltic & Nordic Crossings",
                ferryPorts = LocalGeoContextResolver.DEFAULT_FERRY_PORTS.filter { !it.portId.startsWith("IT-") },
                waterCorridors = LocalGeoContextResolver.DEFAULT_WATER_CORRIDORS.filter { !it.corridorId.startsWith("GARDA-") && it.corridorId != "MESSINA-STRAIT" },
                roadBridgeCorridors = LocalGeoContextResolver.DEFAULT_ROAD_BRIDGE_CORRIDORS.filter { it.isBridgeOrTunnel },
                countryCodes = listOf("GBR", "FRA", "POL", "SWE", "DNK"),
                airports = listOf(
                    AirportGeoRef("GDN", 54.3776, 18.4662),
                    AirportGeoRef("CPH", 55.6180, 12.6560),
                    AirportGeoRef("LHR", 51.4700, -0.4543)
                )
            ),
            OfflineRegionPackPayload(
                packId = "af-east-uganda-rwanda",
                version = "2026.12.30-2",
                regionLabel = "Uganda & Rwanda",
                ferryPorts = emptyList(),
                waterCorridors = emptyList(),
                roadBridgeCorridors = emptyList(),
                countryCodes = listOf("UGA", "RWA"),
                places = listOf(
                    OfflinePackPlaceRef("3ae28179-6a6c-5c74-9a41-03e36375f460", "Akagera National Park", "RWA", -1.7500, 30.6333, "PARK", null, hasProfile = true, autoVisitMode = "SUGGEST", visitRadiusMeters = 800.0),
                    OfflinePackPlaceRef("759427c6-b1a6-5129-8d75-64aeefdde3ac", "Bwindi Impenetrable National Park", "UGA", -1.0667, 29.7000, "PARK", null, hasProfile = true, autoVisitMode = "SUGGEST", visitRadiusMeters = 800.0),
                    OfflinePackPlaceRef("10ea4253-d076-5389-a600-4516e0ca817b", "Kanyanchu Primate Walk, Kibale", "UGA", 0.4370, 30.39331, "NATURAL_SITE", null, hasProfile = true, autoVisitMode = "SUGGEST", visitRadiusMeters = 400.0),
                    OfflinePackPlaceRef("6af62510-2d4f-55a6-aef4-b0011328f244", "Kazinga Channel", "UGA", -0.18679, 29.90071, "NATURAL_SITE", null, hasProfile = true, autoVisitMode = "SUGGEST", visitRadiusMeters = 500.0),
                    OfflinePackPlaceRef("17698c61-da52-515c-8474-f13a61d20bc8", "Kidepo Valley National Park", "UGA", 3.9000, 33.8500, "PARK", null, hasProfile = true, autoVisitMode = "SUGGEST", visitRadiusMeters = 800.0),
                    OfflinePackPlaceRef("4c29b297-f1d5-542c-a2f6-85eac612e8f7", "Kigali Genocide Memorial", "RWA", -1.93094, 30.06039, "LANDMARK", null, hasProfile = true, autoVisitMode = "SUGGEST", visitRadiusMeters = 180.0),
                    OfflinePackPlaceRef("5186268d-1237-502d-b240-96a932ef62b4", "King's Palace Museum Nyanza", "RWA", -2.36022, 29.73936, "LANDMARK", null, hasProfile = true, autoVisitMode = "SUGGEST", visitRadiusMeters = 180.0),
                    OfflinePackPlaceRef("62befe8b-27a7-53ed-9fd3-c25d31bad943", "Lake Bunyonyi", "UGA", -1.28333333, 29.91666667, "NATURAL_SITE", null, hasProfile = true, autoVisitMode = "SUGGEST", visitRadiusMeters = 600.0),
                    OfflinePackPlaceRef("53b2ec1a-12de-51e8-a4d7-e5e84814075e", "Mabamba Swamp", "UGA", 0.08333333, 32.33333333, "NATURAL_SITE", null, hasProfile = true, autoVisitMode = "SUGGEST", visitRadiusMeters = 600.0),
                    OfflinePackPlaceRef("7e78d0ab-6e66-5dc9-8b7c-86c8fb58c4f7", "Mgahinga Gorilla National Park", "UGA", -1.36944444, 29.64027778, "PARK", null, hasProfile = true, autoVisitMode = "SUGGEST", visitRadiusMeters = 800.0),
                    OfflinePackPlaceRef("d2ce3f27-7171-5a3d-a172-01536d646f10", "Murchison Falls", "UGA", 2.27833333, 31.68555556, "WATERFALL", null, hasProfile = true, autoVisitMode = "SUGGEST", visitRadiusMeters = 450.0),
                    OfflinePackPlaceRef("a431e928-0aed-5844-ac7f-065dd45e7e9e", "Sipi Falls", "UGA", 1.3377778, 34.3794444, "WATERFALL", null, hasProfile = true, autoVisitMode = "SUGGEST", visitRadiusMeters = 400.0),
                    OfflinePackPlaceRef("bb22d5a8-129d-571f-abb1-5a2f947f5a55", "Tombs of Buganda Kings at Kasubi", "UGA", 0.32971, 32.55421, "LANDMARK", null, hasProfile = true, autoVisitMode = "SUGGEST", visitRadiusMeters = 180.0),
                    OfflinePackPlaceRef("303f70a3-018e-5b2d-98d8-d508c3f2fe06", "Nyungwe National Park", "RWA", -2.51935, 29.10731, "PARK", null, hasProfile = true, autoVisitMode = "SUGGEST", visitRadiusMeters = 800.0),
                    OfflinePackPlaceRef("36ea85b9-0b90-5e6d-8cb3-5ca90bd2c4b2", "Rwenzori Mountains National Park", "UGA", 0.22361, 29.92417, "PARK", null, hasProfile = true, autoVisitMode = "SUGGEST", visitRadiusMeters = 800.0),
                    OfflinePackPlaceRef("0953defc-1d88-5e36-ac3a-3d285f2fa462", "Volcanoes National Park", "RWA", -1.4675, 29.4925, "PARK", null, hasProfile = true, autoVisitMode = "SUGGEST", visitRadiusMeters = 800.0)
                ),
                airports = listOf(
                    AirportGeoRef("EBB", 0.0424, 32.4435),
                    AirportGeoRef("KGL", -1.9686, 30.1395)
                )
            )
        ).associateBy { it.packId }
    }

    init {
        loadFromStorage()
    }

    fun availablePacks(): List<OfflineRegionPackManifest> = bundledPayloads.values.map { payload ->
        val serialized = json.encodeToString(payload)
        val bytes = serialized.encodeToByteArray()
        val digest = AutopilotSha256.hex(bytes)
        OfflineRegionPackManifest(
            packId = payload.packId,
            regionLabel = payload.regionLabel,
            version = payload.version,
            updatedOn = "2026-12-30",
            sizeBytes = bytes.size.toLong(),
            sha256Checksum = digest,
            placeCount = payload.places.size,
            profileCount = payload.places.count { it.hasProfile },
            airportCount = payload.airports.size,
            ferryPortCount = payload.ferryPorts.size,
            includesCartoTiles = false
        )
    }

    fun installedPlaces(query: String = ""): List<OfflinePackPlaceRef> {
        val needle = query.trim().lowercase()
        return installed.keys
            .flatMap { readInstalledPayload(it)?.places.orEmpty() }
            .filter { needle.isEmpty() || it.name.lowercase().contains(needle) || it.countryIso3.lowercase() == needle }
    }

    fun payloadBytes(packId: String): ByteArray? =
        bundledPayloads[packId]?.let { json.encodeToString(it).encodeToByteArray() }

    fun installedPacks(): List<InstalledPackRecord> = installed.values.toList()

    fun isInstalled(packId: String): Boolean = installed[packId]?.state == PackInstallState.INSTALLED

    fun readInstalledPayload(packId: String): OfflineRegionPackPayload? {
        val raw = storage?.getStringOrNull("$payloadPrefix$packId") ?: return null
        return runCatching { json.decodeFromString<OfflineRegionPackPayload>(raw) }.getOrNull()
    }

    /** Convenience installer for the bundled first-party regional payload with real SHA-256 verification. */
    fun installBundledPack(packId: String, freeStorageBytes: Long, nowMs: Long): InstalledPackRecord {
        val manifest = availablePacks().firstOrNull { it.packId == packId }
            ?: error("Unknown offline region pack: $packId")
        val bytes = payloadBytes(packId) ?: error("Missing payload for offline pack: $packId")
        return installAtomicallyWithPayload(manifest, bytes, freeStorageBytes, nowMs)
    }

    /** Atomic install verifying actual payload bytes via SHA-256; rolls back cleanly on corruption or low disk. */
    fun installAtomicallyWithPayload(
        manifest: OfflineRegionPackManifest,
        payloadBytes: ByteArray,
        freeStorageBytes: Long,
        nowMs: Long
    ): InstalledPackRecord {
        val computedHash = AutopilotSha256.hex(payloadBytes)
        if (freeStorageBytes < manifest.sizeBytes * 2L) {
            return InstalledPackRecord(manifest, nowMs, installed[manifest.packId]?.manifest?.version, PackInstallState.INSUFFICIENT_STORAGE)
        }
        if (computedHash != manifest.sha256Checksum) {
            val prev = installed[manifest.packId]
            return prev?.copy(state = PackInstallState.CORRUPT_ROLLED_BACK)
                ?: InstalledPackRecord(manifest, nowMs, null, PackInstallState.CORRUPT_ROLLED_BACK)
        }
        // Write payload FIRST so a storage quota error never leaves a phantom INSTALLED index record.
        storage?.putString("$payloadPrefix${manifest.packId}", payloadBytes.decodeToString())
        return installAtomically(manifest, computedHash, freeStorageBytes, nowMs)
    }

    /** Atomic install with disk-space and SHA-256 checksum verification; rolls back on corruption. */
    fun installAtomically(
        manifest: OfflineRegionPackManifest,
        actualChecksum: String,
        freeStorageBytes: Long,
        nowMs: Long
    ): InstalledPackRecord {
        if (freeStorageBytes < manifest.sizeBytes * 2L) {
            return InstalledPackRecord(manifest, nowMs, installed[manifest.packId]?.manifest?.version, PackInstallState.INSUFFICIENT_STORAGE)
        }
        if (actualChecksum != manifest.sha256Checksum) {
            val prev = installed[manifest.packId]
            return if (prev != null) {
                prev.copy(state = PackInstallState.CORRUPT_ROLLED_BACK)
            } else {
                InstalledPackRecord(manifest, nowMs, null, PackInstallState.CORRUPT_ROLLED_BACK)
            }
        }
        installed[manifest.packId]?.let { previous[manifest.packId] = it }
        val record = InstalledPackRecord(
            manifest = manifest,
            installedAtEpochMillis = nowMs,
            previousVersion = previous[manifest.packId]?.manifest?.version,
            state = PackInstallState.INSTALLED
        )
        installed[manifest.packId] = record
        persistIndex()
        return record
    }

    fun rollback(packId: String): InstalledPackRecord? {
        val prev = previous.remove(packId) ?: return null
        installed[packId] = prev
        persistIndex()
        return prev
    }

    fun remove(packId: String): Boolean {
        previous.remove(packId)
        val removed = installed.remove(packId) != null
        storage?.remove("$payloadPrefix$packId")
        persistIndex()
        return removed
    }

    /** Build a [LocalGeoContextResolver] enriched with all installed offline pack corridors. */
    fun mergeIntoResolver(
        airports: List<AirportGeoRef>,
        places: List<PlaceGeoRef>,
        activeFlights: List<ActiveFlightGeoWindow> = emptyList()
    ): LocalGeoContextResolver {
        val ports = linkedMapOf<String, FerryPortNode>()
        LocalGeoContextResolver.DEFAULT_FERRY_PORTS.forEach { ports[it.portId] = it }
        val waters = linkedMapOf<String, WaterCorridor>()
        LocalGeoContextResolver.DEFAULT_WATER_CORRIDORS.forEach { waters[it.corridorId] = it }
        val roads = linkedMapOf<String, RoadBridgeTunnelCorridor>()
        LocalGeoContextResolver.DEFAULT_ROAD_BRIDGE_CORRIDORS.forEach { roads[it.corridorId] = it }
        for (packId in installed.keys) {
            val payload = readInstalledPayload(packId) ?: continue
            payload.ferryPorts.forEach { ports[it.portId] = it }
            payload.waterCorridors.forEach { waters[it.corridorId] = it }
            payload.roadBridgeCorridors.forEach { roads[it.corridorId] = it }
        }
        return LocalGeoContextResolver(
            ferryPorts = ports.values.toList(),
            waterCorridors = waters.values.toList(),
            roadCorridors = roads.values.toList(),
            airports = airports,
            places = places,
            activeFlights = activeFlights
        )
    }

    /**
     * Separate 14-day auto-visit receipt API expiry from track durability (G06).
     * Track points NEVER expire locally when offline for multiple days.
     */
    fun reconcileAfterOffline(
        durableTrackPoints: Long,
        pendingTrackPoints: Long,
        receiptAgesMillis: List<Long>,
        maxReceiptAgeMillis: Long = 14L * 86_400_000L
    ): OfflineSyncReconciliation {
        val expired = receiptAgesMillis.count { it > maxReceiptAgeMillis }
        val valid = receiptAgesMillis.size - expired
        val notice = if (expired > 0) {
            "$expired automatic visit receipt(s) passed the 14-day API limit; your GPS track itself is fully preserved."
        } else {
            null
        }
        return OfflineSyncReconciliation(
            totalDurablePoints = durableTrackPoints,
            pendingTrackPoints = pendingTrackPoints,
            validReceiptsCount = valid,
            expiredReceiptsCount = expired,
            receiptExpiryNotice = notice
        )
    }

    private fun loadFromStorage() {
        val raw = storage?.getStringOrNull(indexKey) ?: return
        val decoded = runCatching { json.decodeFromString<PersistedPackIndex>(raw) }.getOrNull() ?: return
        installed.clear()
        installed.putAll(decoded.installed)
        previous.clear()
        previous.putAll(decoded.previous)
    }

    private fun persistIndex() {
        val store = storage ?: return
        val encoded = json.encodeToString(PersistedPackIndex(installed.toMap(), previous.toMap()))
        store.putString(indexKey, encoded)
    }
}
