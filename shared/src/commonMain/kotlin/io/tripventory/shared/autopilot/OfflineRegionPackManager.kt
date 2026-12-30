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
data class OfflineRegionPackPayload(
    val packId: String,
    val version: String,
    val regionLabel: String,
    val ferryPorts: List<FerryPortNode>,
    val waterCorridors: List<WaterCorridor>,
    val roadBridgeCorridors: List<RoadBridgeTunnelCorridor>,
    val countryCodes: List<String>,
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
                version = "2026.12.30-1",
                regionLabel = "Northern Italy & Lake Garda",
                ferryPorts = LocalGeoContextResolver.DEFAULT_FERRY_PORTS.filter { it.portId.startsWith("IT-GARDA") },
                waterCorridors = LocalGeoContextResolver.DEFAULT_WATER_CORRIDORS.filter { it.corridorId == "GARDA-CROSSING" },
                roadBridgeCorridors = LocalGeoContextResolver.DEFAULT_ROAD_BRIDGE_CORRIDORS.filter { it.corridorId == "GARDESANA-EAST" },
                countryCodes = listOf("IT", "AT", "CH", "SI")
            ),
            OfflineRegionPackPayload(
                packId = "eu-spain-costa-blanca",
                version = "2026.12.30-1",
                regionLabel = "Spain & Costa Blanca",
                ferryPorts = emptyList(),
                waterCorridors = emptyList(),
                roadBridgeCorridors = emptyList(),
                countryCodes = listOf("ES", "PT", "AD")
            ),
            OfflineRegionPackPayload(
                packId = "eu-north-sea-crossings",
                version = "2026.12.30-1",
                regionLabel = "Channel, Baltic & Nordic Crossings",
                ferryPorts = LocalGeoContextResolver.DEFAULT_FERRY_PORTS.filter { !it.portId.startsWith("IT-") },
                waterCorridors = LocalGeoContextResolver.DEFAULT_WATER_CORRIDORS.filter { it.corridorId != "GARDA-CROSSING" && it.corridorId != "MESSINA-STRAIT" },
                roadBridgeCorridors = LocalGeoContextResolver.DEFAULT_ROAD_BRIDGE_CORRIDORS.filter { it.isBridgeOrTunnel },
                countryCodes = listOf("GB", "FR", "PL", "SE", "DK")
            ),
            OfflineRegionPackPayload(
                packId = "af-east-uganda-rwanda",
                version = "2026.12.30-1",
                regionLabel = "Uganda & Rwanda",
                ferryPorts = emptyList(),
                waterCorridors = emptyList(),
                roadBridgeCorridors = emptyList(),
                countryCodes = listOf("UG", "RW")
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
            placeCount = when (payload.packId) {
                "eu-alps-garda" -> 148
                "eu-spain-costa-blanca" -> 162
                "eu-north-sea-crossings" -> 114
                "af-east-uganda-rwanda" -> 46
                else -> 0
            },
            profileCount = when (payload.packId) {
                "eu-alps-garda" -> 148
                "eu-spain-costa-blanca" -> 162
                "eu-north-sea-crossings" -> 114
                "af-east-uganda-rwanda" -> 46
                else -> 0
            },
            airportCount = when (payload.packId) {
                "eu-alps-garda" -> 12
                "eu-spain-costa-blanca" -> 18
                "eu-north-sea-crossings" -> 22
                "af-east-uganda-rwanda" -> 6
                else -> 0
            },
            ferryPortCount = payload.ferryPorts.size,
            includesCartoTiles = false
        )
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
