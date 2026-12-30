package io.tripventory.shared.autopilot

import kotlinx.serialization.Serializable

/**
 * Offline First regional pack manager (AP15).
 *
 * Strictly complies with OD-38 / TV-888:
 * - Bundles ONLY first-party Tripventory data (catalogue, scores, profiles, airports, ferry ports,
 *   and Tripventory vector territory outlines).
 * - ZERO CARTO raster tile caching/downloading/proxying!
 * - Honest disclosure when map basemap raster tiles are unavailable offline.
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
data class InstalledPackRecord(
    val manifest: OfflineRegionPackManifest,
    val installedAtEpochMillis: Long,
    val previousVersion: String? = null,
    val state: PackInstallState = PackInstallState.INSTALLED
)

@Serializable
data class OfflineSyncReconciliation(
    val totalDurablePoints: Long,
    val pendingTrackPoints: Long,
    val validReceiptsCount: Int,
    val expiredReceiptsCount: Int,
    val receiptExpiryNotice: String?
)

class OfflineRegionPackManager {
    private val installed = LinkedHashMap<String, InstalledPackRecord>()
    private val previous = LinkedHashMap<String, InstalledPackRecord>()

    fun availablePacks(): List<OfflineRegionPackManifest> = listOf(
        OfflineRegionPackManifest(
            packId = "eu-alps-garda",
            regionLabel = "Northern Italy & Lake Garda",
            version = "2026.12.30-1",
            updatedOn = "2026-12-30",
            sizeBytes = 1_480_000L,
            sha256Checksum = "1d1e41d0e455e1c9000000000000000000000000000000000000000000000001",
            placeCount = 148,
            profileCount = 148,
            airportCount = 12,
            ferryPortCount = 8
        ),
        OfflineRegionPackManifest(
            packId = "eu-spain-costa-blanca",
            regionLabel = "Spain & Costa Blanca",
            version = "2026.12.30-1",
            updatedOn = "2026-12-30",
            sizeBytes = 1_620_000L,
            sha256Checksum = "1d1e41d0e455e1c9000000000000000000000000000000000000000000000002",
            placeCount = 162,
            profileCount = 162,
            airportCount = 18,
            ferryPortCount = 10
        ),
        OfflineRegionPackManifest(
            packId = "af-east-uganda-rwanda",
            regionLabel = "Uganda & Rwanda",
            version = "2026.12.30-1",
            updatedOn = "2026-12-30",
            sizeBytes = 740_000L,
            sha256Checksum = "1d1e41d0e455e1c9000000000000000000000000000000000000000000000003",
            placeCount = 46,
            profileCount = 46,
            airportCount = 6,
            ferryPortCount = 2
        )
    )

    fun installedPacks(): List<InstalledPackRecord> = installed.values.toList()

    /** Atomic install with disk-space and checksum verification; rolls back on corruption. */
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
        return record
    }

    fun rollback(packId: String): InstalledPackRecord? {
        val prev = previous.remove(packId) ?: return null
        installed[packId] = prev
        return prev
    }

    fun remove(packId: String): Boolean {
        previous.remove(packId)
        return installed.remove(packId) != null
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
}
