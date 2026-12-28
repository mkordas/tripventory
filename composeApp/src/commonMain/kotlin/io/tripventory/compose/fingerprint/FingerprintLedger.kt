package io.tripventory.compose.fingerprint

import io.tripventory.shared.api.TravelFingerprintDto
import io.tripventory.shared.offline.store.LocalWriteResult
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.serialization.Serializable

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
    fun load(): FingerprintLedger? = cache.load(OfflineReadCache.KEY_TRAVEL_FINGERPRINT_LEDGER, FingerprintLedger.serializer())

    /** News are returned only when they are safely recorded: showing them again after every start would be worse than never. */
    fun observe(current: TravelFingerprintDto, today: LocalDate): FingerprintNews? {
        val before = load()
        val after = FingerprintLedger.next(before, current, today)
        if (after != before && !save(after)) return null
        return after.pending
    }

    /** Called when the reveal starts, not when it ends: leaving halfway counts as seen. */
    fun shown(news: FingerprintNews): Boolean {
        val ledger = load() ?: return false
        if (ledger.pending != news) return false
        return save(ledger.copy(pending = null, latest = news))
    }

    fun waiting(): FingerprintNews? = load()?.pending

    fun latest(): FingerprintNews? = load()?.latest

    private fun save(ledger: FingerprintLedger): Boolean =
        cache.save(OfflineReadCache.KEY_TRAVEL_FINGERPRINT_LEDGER, FingerprintLedger.serializer(), ledger) == LocalWriteResult.Stored
}
