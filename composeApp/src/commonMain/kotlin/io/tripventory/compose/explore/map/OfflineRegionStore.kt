package io.tripventory.compose.explore.map

import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.store.ChunkedLocalStore
import io.tripventory.shared.offline.store.LocalWriteResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.random.Random

/** Space for all countries together. Smaller on Web, where the browser store is mirrored in memory. */
internal expect val offlineRegionLimitBytes: Long

/** Upper bound for one country; the largest files need about 20 MiB. */
private const val MAX_REGION_BYTES = 64L * 1024 * 1024

/** Upper bound for what is stored in front of each tile: its map, address and checksum. */
internal const val MAX_TILE_HEADER_BYTES: Int = 64

internal const val MAX_OFFLINE_REGIONS: Int = 24
internal const val MAX_OFFLINE_REGION_TILES: Int = 2_000

@Serializable
internal enum class OfflineRegionState {
    /** Not finished. Never drawn; can be resumed. */
    PARTIAL,
    READY,

    /** Finished once, but a tile was lost or altered since. The intact tiles are still drawn. */
    DAMAGED,

    /** Being removed. A restart finishes the removal. */
    REMOVING,
}

@Serializable
internal data class OfflineRegion(
    val id: String,
    val slot: Int,
    val sourceId: String,
    val edition: String,
    /** Map key of the saved country. */
    val territoryKey: String,
    /** Downloaded for an upcoming flight, not asked for by hand. Only these make room for others. */
    val automatic: Boolean,
    val runs: List<TileRun>,
    val credits: List<TileCredit>,
    val state: OfflineRegionState,
    val bytes: Long,
    val createdAt: Long,
    val expiresAt: Long,
    val usedAt: Long,
)

internal val OfflineRegion.finished: Boolean
    get() = state == OfflineRegionState.READY || state == OfflineRegionState.DAMAGED

/** A device clock set back before the download is not a reason to delete, but nothing is drawn meanwhile. */
internal fun OfflineRegion.drawable(nowMs: Long): Boolean =
    finished && nowMs < expiresAt && nowMs >= createdAt - CLOCK_SLACK_MS

private const val CLOCK_SLACK_MS = 24L * 60 * 60 * 1000
private const val TOUCH_INTERVAL_MS = 60L * 60 * 1000

internal enum class TileWrite { STORED, STORAGE_FULL, GONE }

/** What the account chose about automatic downloads. [declined] holds trip countries removed or cancelled by hand. */
@Serializable
internal data class OfflineTripChoices(
    val automatic: Boolean? = null, val declined: Set<String> = emptySet(),
    val receipt: String? = null,
)

/**
 * Downloaded map tiles in their own platform blob store, with a checksummed index in a [ChunkedLocalStore].
 *
 * Tiles live under fixed `slot.index` keys, so everything can be found and removed even when the index is
 * lost. Each value carries the region id, tile address and checksum: a leftover from an earlier region, or
 * altered bytes, reads as missing rather than as the wrong place. The index is written before the first tile
 * and only marks a region finished once every tile reads back.
 *
 * [owner] is the signed-in account. Saved countries show where someone travels, so another account on the same
 * device starts empty.
 */
internal class OfflineRegionStore(
    private val storage: OfflineCacheStorage,
    private val owner: String,
    private val dispatcher: CoroutineDispatcher,
    private val clockMs: () -> Long,
    val totalLimit: Long = offlineRegionLimitBytes,
    val regionLimit: Long = minOf(totalLimit / 2, MAX_REGION_BYTES),
    private val choiceFence: OfflineChoiceFence = platformOfflineChoiceFence,
) {
    init { require(regionLimit in 1..totalLimit) }

    private val lock = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(OfflineRegion.serializer())
    private val index = ChunkedLocalStore(storage, "tripventory.regions.index")
    private val choices = ChunkedLocalStore(storage, "tripventory.regions.choices")
    private var retired = false
    private var regions: List<OfflineRegion> = emptyList()
    private val plans = HashMap<String, TilePlan>()

    /** Loads the index, finishes interrupted removals and drops what [keep] or the expiry date rules out. */
    suspend fun open(keep: (OfflineRegion) -> Boolean): List<OfflineRegion> = locked {
        val label = index.storedLabelStrict()
        if (label != owner) {
            // The whole dedicated store includes unreachable generations and trip choices.
            // A failed read propagates, never masquerades as a different owner.
            storage.eraseDedicatedStore()
            regions = emptyList()
            plans.clear()
            check(save()) { "Cannot record map region owner" }
            storage.awaitPersistence()
            check(index.storedLabelStrict() == owner && index.readStrict() != null) {
                "Map region owner was not persisted"
            }
            // Only a genuinely new owner can inherit the platform default. Persist
            // this explicit default before any automatic download can be admitted.
            try {
                writeChoices(OfflineTripChoices(receipt = issueChoice()))
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // A failed initial receipt leaves automatic downloads disabled; manual maps remain available.
            }
            return@locked regions
        }
        // An incomplete same-owner generation must not be interpreted as permission to erase.
        val saved = checkNotNull(index.readStrict()) { "Map region index is incomplete" }
        regions = json.decodeFromString(serializer, saved)
        drop(keep)
        // An interrupted run may have stored tiles after the last index write.
        for (region in regions) {
            if (region.state == OfflineRegionState.PARTIAL) replace(region.copy(bytes = storedBytes(region)))
        }
        regions
    }

    suspend fun purge(keep: (OfflineRegion) -> Boolean) = locked { drop(keep) }

    suspend fun list(): List<OfflineRegion> = locked { regions }

    suspend fun choices(): OfflineTripChoices = locked {
        val rawManifest = storage.getStringStrict("tripventory.regions.choices.manifest")
            // An existing index with a missing receipt is not a new account. Do
            // not resurrect automatic downloads after loss of a previous opt-out
            // or an interrupted write. Keep manual maps usable and let an explicit
            // switch create a fresh, durably confirmed choice.
            ?: return@locked OfflineTripChoices(automatic = false)
        // A present but corrupt choice cannot silently opt this account back in to automatic downloads.
        check(rawManifest.isNotBlank()) { "Map trip choices manifest is incomplete" }
        val label = checkNotNull(choices.storedLabelStrict()) { "Map trip choices manifest is corrupt" }
        check(label == owner) { "Map trip choices belong to another account" }
        val text = checkNotNull(choices.readStrict()) { "Map trip choices are incomplete" }
        val saved = json.decodeFromString(OfflineTripChoices.serializer(), text)
        if (isChoiceCurrent(saved.receipt)) saved else saved.copy(automatic = false, receipt = null)
    }

    /** Must be called synchronously at the UI intent, before an asynchronous persistence job can start. */
    fun issueChoice(): String {
        check(isCurrent()) { "Map region account is closed" }
        val token = buildString { repeat(4) { append(Random.nextLong().toULong().toString(16).padStart(16, '0')) } }
        check(choiceFence.write(token) && choiceFence.read() == token) { "Map trip choice intent was not persisted" }
        return token
    }

    fun isChoiceCurrent(receipt: String?): Boolean =
        receipt != null && isCurrent() && runCatching { choiceFence.read() == receipt }.getOrDefault(false)

    suspend fun choose(value: OfflineTripChoices) = locked { writeChoices(value) }

    private suspend fun writeChoices(value: OfflineTripChoices) {
        check(isChoiceCurrent(value.receipt)) { "Map trip choice intent was superseded" }
        // Preferences are an authorization, unlike an ordinary offline cache.
        // Revoke the old receipt before replacement so a quota failure cannot
        // restore a superseded grant via ChunkedLocalStore's normal rollback.
        val manifest = "tripventory.regions.choices.manifest"
        choices.clear()
        val retired = storage.awaitPersistenceFor(setOf(manifest))
        if (retired == null) storage.awaitPersistence()
        check(retired != false && storage.confirmAbsent(setOf(manifest))) {
            "Previous map trip choice was not retired"
        }
        val text = json.encodeToString(OfflineTripChoices.serializer(), value)
        check(choices.write(text, owner) == LocalWriteResult.Stored) { "Map trip choices were not stored" }
        storage.awaitPersistence()
        check(choices.storedLabelStrict() == owner && choices.readStrict() == text && isChoiceCurrent(value.receipt)) { "Map trip choices were not persisted or were superseded" }
    }

    /**
     * Reserves a slot and room for [expectedBytes], then records the region before any tile exists. Null when
     * there is no room: maps saved by hand are never removed for another one.
     */
    suspend fun begin(
        source: OfflineTileSource, plan: TilePlan, territoryKey: String, automatic: Boolean, expiresAt: Long, expectedBytes: Long,
        receipt: String? = null,
    ): OfflineRegion? = locked {
        require(plan.size in 1..MAX_OFFLINE_REGION_TILES)
        if (automatic && !isChoiceCurrent(receipt)) return@locked null
        while (regions.size >= MAX_OFFLINE_REGIONS || regions.sumOf { it.bytes } + expectedBytes > totalLimit) {
            if (!evict(null, automatic)) return@locked null
            if (automatic && !isChoiceCurrent(receipt)) return@locked null
        }
        if (automatic && !isChoiceCurrent(receipt)) return@locked null
        val slot = (0 until MAX_OFFLINE_REGIONS).first { free -> regions.none { it.slot == free } }
        val now = clockMs()
        val region = OfflineRegion(
            id = Random.nextLong(1, Long.MAX_VALUE).toString(36), slot = slot,
            sourceId = source.id, edition = source.edition,
            territoryKey = territoryKey, automatic = automatic,
            runs = plan.runs, credits = source.credits, state = OfflineRegionState.PARTIAL,
            bytes = 0, createdAt = now, expiresAt = expiresAt, usedAt = now,
        )
        regions = regions + region
        if (save()) region else {
            regions = regions - region
            save()
            null
        }
    }

    /** Asked for by hand after all: it stays when the trip is over and never makes room for another map. */
    suspend fun keep(id: String) = locked {
        val region = find(id)?.takeIf { it.automatic } ?: return@locked
        replace(region.copy(automatic = false))
        save()
    }

    /** Tiles still to fetch, coarsest first. Reads and verifies every stored one, and counts the space again. */
    suspend fun missing(id: String): List<TileKey> = locked {
        val region = find(id)?.let { it.copy(bytes = storedBytes(it)) } ?: return@locked emptyList()
        replace(region)
        plan(region).keys().filterIndexed { at, key -> decode(region, at, key) == null }
    }

    /** Stores one tile. Expired maps and, for a map asked for by hand, automatic ones make room when needed. */
    suspend fun putTile(id: String, key: TileKey, bytes: ByteArray, receipt: String? = null): TileWrite = locked {
        if (receipt != null && !isChoiceCurrent(receipt)) return@locked TileWrite.GONE
        val region = find(id) ?: return@locked TileWrite.GONE
        val at = plan(region).indexOf(key)
        if (at < 0) return@locked TileWrite.GONE
        val value = encode(region, key, bytes)
        val growth = value.size - storedSize(region.slot, at)
        while (regions.sumOf { it.bytes } + growth > totalLimit) if (!evict(id, region.automatic)) return@locked TileWrite.STORAGE_FULL
        while (true) {
            if (receipt != null && !isChoiceCurrent(receipt)) return@locked TileWrite.GONE
            try {
                storage.putBytes(tileKey(region.slot, at), value)
                break
            } catch (error: Throwable) {
                // Browser storage errors can arrive as JavaScript exceptions on Wasm.
                if (error is CancellationException || error is Error) throw error
                if (error.message?.contains("quota", ignoreCase = true) != true || !evict(id, region.automatic)) return@locked TileWrite.STORAGE_FULL
            }
        }
        replace(checkNotNull(find(id)).let { it.copy(bytes = it.bytes + growth) })
        TileWrite.STORED
    }

    suspend fun readTile(id: String, key: TileKey): ByteArray? = locked {
        val region = find(id) ?: return@locked null
        val at = plan(region).indexOf(key)
        if (at < 0) null else decode(region, at, key)
    }

    /** Marks the region finished once every tile is durably stored and reads back; otherwise it stays as it was. */
    suspend fun finish(id: String, receipt: String? = null): Boolean = locked {
        if (receipt != null && !isChoiceCurrent(receipt)) return@locked false
        // Browser writes are accepted first and can still be refused; a refused tile then reads as missing.
        storage.awaitPersistence()
        // The last tile's durable receipt can suspend while a different handle
        // revokes automatic downloads. Never publish READY using the old grant.
        if (!isCurrent() || receipt != null && !isChoiceCurrent(receipt)) return@locked false
        val region = find(id) ?: return@locked false
        val complete = plan(region).keys().withIndex().all { (at, key) -> decode(region, at, key) != null }
        if (!complete || !isCurrent() || receipt != null && !isChoiceCurrent(receipt)) return@locked false
        replace(region.copy(state = OfflineRegionState.READY))
        if (save()) true else {
            replace(region)
            false
        }
    }

    suspend fun markDamaged(id: String) = locked {
        val region = find(id)?.takeIf { it.state == OfflineRegionState.READY } ?: return@locked
        replace(region.copy(state = OfflineRegionState.DAMAGED))
        save()
    }

    /** Records use for eviction order, at most once an hour. */
    suspend fun touch(id: String) = locked {
        val region = find(id) ?: return@locked
        if (clockMs() - region.usedAt < TOUCH_INTERVAL_MS) return@locked
        replace(region.copy(usedAt = clockMs()))
        save()
    }

    suspend fun delete(id: String) = locked { remove(id) }

    fun isCurrent(): Boolean = storage.isDedicatedStoreCurrent()
    fun onRetired(listener: () -> Unit): () -> Unit = storage.onDedicatedStoreRetired(listener)

    suspend fun belongsToOwner(): Boolean = locked { index.storedLabelStrict() == owner }

    suspend fun deleteAll() = lock.withLock {
        withContext(NonCancellable + dispatcher) {
            // Retire this handle before attempting the erase; retries are allowed, old writes are not.
            retired = true
            regions = emptyList()
            plans.clear()
            storage.eraseDedicatedStore()
        }
    }

    /** One storage step at a time, off the UI thread. A started step always completes, so counts stay true. */
    private suspend fun <T> locked(block: suspend () -> T): T =
        lock.withLock {
            withContext(NonCancellable + dispatcher) {
                if (retired || !isCurrent()) throw CancellationException("Map region account is closed")
                block()
            }
        }

    private fun find(id: String) = regions.firstOrNull { it.id == id && it.state != OfflineRegionState.REMOVING }

    private fun replace(region: OfflineRegion) {
        regions = regions.map { if (it.id == region.id) region else it }
    }

    private fun plan(region: OfflineRegion) = plans.getOrPut(region.id) { TilePlan(region.runs) }

    private fun save(): Boolean =
        index.write(json.encodeToString(serializer, regions), owner) == LocalWriteResult.Stored

    private suspend fun evict(active: String?, forAutomatic: Boolean): Boolean {
        val now = clockMs()
        val victim = regions.filter { it.id != active && (now >= it.expiresAt || it.automatic && !forAutomatic) }
            .minWithOrNull(compareBy({ now < it.expiresAt }, { it.usedAt })) ?: return false
        remove(victim.id)
        return true
    }

    private suspend fun remove(id: String) {
        val region = regions.firstOrNull { it.id == id } ?: return
        replace(region.copy(state = OfflineRegionState.REMOVING))
        save()
        clearSlot(region.slot)
        regions = regions.filterNot { it.id == id }
        plans.remove(id)
        save()
    }

    private suspend fun clearSlot(slot: Int) {
        val keys = (0 until MAX_OFFLINE_REGION_TILES).map { tileKey(slot, it) }.toSet()
        if (storage.confirmAbsent(keys)) return
        keys.forEach(storage::remove)
        val persisted = storage.awaitPersistenceFor(keys)
        if (persisted == null) storage.awaitPersistence()
        check(persisted != false && storage.confirmAbsent(keys)) { "Map region entries remain on device" }
    }

    private suspend fun drop(keep: (OfflineRegion) -> Boolean) {
        for (region in regions) {
            if (region.state == OfflineRegionState.REMOVING || clockMs() >= region.expiresAt || !keep(region)) remove(region.id)
        }
    }

    private fun storedBytes(region: OfflineRegion): Long =
        (0 until plan(region).size).sumOf { storedSize(region.slot, it) }

    private fun storedSize(slot: Int, at: Int): Long = stored(slot, at)?.size?.toLong() ?: 0L

    private fun stored(slot: Int, at: Int): ByteArray? =
        runCatching { storage.getBytesOrNull(tileKey(slot, at)) }.getOrNull()

    private fun encode(region: OfflineRegion, key: TileKey, bytes: ByteArray): ByteArray =
        header(region, key, checksum(bytes)).encodeToByteArray() + bytes

    private fun decode(region: OfflineRegion, at: Int, key: TileKey): ByteArray? {
        val value = stored(region.slot, at) ?: return null
        val end = value.indexOf('\n'.code.toByte())
        if (end !in 0 until MAX_TILE_HEADER_BYTES) return null
        val bytes = value.copyOfRange(end + 1, value.size)
        return bytes.takeIf { value.decodeToString(0, end + 1) == header(region, key, checksum(it)) }
    }

    private fun header(region: OfflineRegion, key: TileKey, checksum: String) =
        "1 ${region.id} ${key.z}/${key.x}/${key.y} $checksum\n"

    private fun tileKey(slot: Int, at: Int) = "tripventory.regions.$slot.$at"

    /** FNV-1a 64-bit, as in [ChunkedLocalStore]: detects truncation and corruption, not tampering. */
    private fun checksum(bytes: ByteArray): String {
        var hash = -3750763034362895579L
        for (byte in bytes) hash = (hash xor (byte.toLong() and 0xff)) * 1099511628211L
        return hash.toULong().toString(16)
    }
}
