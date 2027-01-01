package io.tripventory.compose.fingerprint

import io.tripventory.shared.api.TravelFingerprintDto
import io.tripventory.shared.offline.store.LocalWriteResult
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.serialization.Serializable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Countries that joined and were not shown yet.
 *
 * @property discovery a recent journey, newest in the order. Anything else is older history that was added now.
 */
@Serializable
internal data class FingerprintNews(val countryIds: List<String>, val discovery: Boolean)

/**
 * What this device has already shown to one account. [known] only grows: a country that disappears and returns, by
 * undoing a deletion or by changing the counting choices back, is not discovered twice.
 */
@Serializable
internal data class FingerprintLedger(
    val countingVersion: String,
    val known: Set<String>,
    val pending: FingerprintNews? = null,
    val latest: FingerprintNews? = null,
) {
    companion object {
        private const val RECENT_DAYS = 60

        /**
         * The next ledger after the server confirmed [current]. The first sight of a history is a baseline, and so is any
         * change that comes with other counting choices: neither is a journey.
         */
        fun next(previous: FingerprintLedger?, current: TravelFingerprintDto, today: LocalDate): FingerprintLedger {
            val ids = current.countries.map { it.geoEntityId }
            if (previous == null) return FingerprintLedger(current.countingVersion, ids.toSet())
            val present = ids.toSet()
            val waiting = previous.pending?.let { news -> news.copy(countryIds = news.countryIds.filter { it in present }) }
                ?.takeIf { it.countryIds.isNotEmpty() }
            val fresh = ids.filter { it !in previous.known }
            val known = previous.known + fresh
            if (current.countingVersion != previous.countingVersion || fresh.isEmpty()) {
                return previous.copy(countingVersion = current.countingVersion, known = known, pending = waiting)
            }
            val all = ids.filter { it in fresh || it in waiting?.countryIds.orEmpty() }
            val newest = current.countries.takeLast(all.size)
            val discovery = waiting?.discovery != false && newest.map { it.geoEntityId } == all && newest.all { country ->
                val day = country.firstFrom?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                day != null && day.daysUntil(today) in -1..RECENT_DAYS
            }
            return previous.copy(known = known, pending = FingerprintNews(all, discovery))
        }
    }
}

/** Account-scoped, because [cache] is. Everything here is written before anything is shown. */
internal class FingerprintLedgerStore(private val cache: OfflineReadCache) {
    private val lock = Mutex()
    private val key = OfflineReadCache.KEY_TRAVEL_FINGERPRINT_LEDGER
    private val codec = FingerprintLedger.serializer()
    fun load(): FingerprintLedger? = cache.load(key, codec)

    /** News are returned only after durable readback; an optimistic browser write is not a receipt. */
    suspend fun observe(current: TravelFingerprintDto, today: LocalDate, stillCurrent: () -> Boolean = { true }): FingerprintNews? =
        lock.withLock {
            if (!stillCurrent()) return@withLock null
            val loaded = load()
            // An unconfirmed older ledger cannot define already-seen countries.
            val before = loaded?.takeIf { confirmed(it, stillCurrent) }
            if (!stillCurrent()) return@withLock null
            val after = FingerprintLedger.next(before, current, today)
            if (after != before && cache.save(key, codec, after) != LocalWriteResult.Stored) return@withLock null
            if (!confirmed(after, stillCurrent)) return@withLock null
            after.pending.takeIf { stillCurrent() }
        }

    /** Called when the reveal starts, not when it ends: leaving halfway counts as seen. */
    suspend fun shown(news: FingerprintNews, stillCurrent: () -> Boolean = { true }): Boolean = lock.withLock {
        if (!stillCurrent()) return@withLock false
        val ledger = load() ?: return@withLock false
        if (ledger.pending != news) return@withLock false
        val updated = ledger.copy(pending = null, latest = news)
        cache.save(key, codec, updated) == LocalWriteResult.Stored && confirmed(updated, stillCurrent)
    }

    fun waiting(): FingerprintNews? = load()?.pending

    fun latest(): FingerprintNews? = load()?.latest

    private suspend fun confirmed(ledger: FingerprintLedger, stillCurrent: () -> Boolean): Boolean = try {
        withTimeoutOrNull(2_000L) { cache.confirmsPersisted(key, codec, ledger) } == true && stillCurrent()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        false
    }
}
