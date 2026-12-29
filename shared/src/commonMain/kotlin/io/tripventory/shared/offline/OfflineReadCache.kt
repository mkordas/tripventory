package io.tripventory.shared.offline

import com.russhwolf.settings.Settings
import io.tripventory.shared.api.RegionalCollectionDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.AchievementElevationExtremaDto
import io.tripventory.shared.api.AchievementsDto
import io.tripventory.shared.api.RarestFindsCacheDto
import io.tripventory.shared.common.bestEffort
import io.tripventory.shared.domain.motion.Sha256
import io.tripventory.shared.offline.store.ChunkedLocalStore
import io.tripventory.shared.offline.store.LocalWriteResult
import io.tripventory.shared.offline.store.countryProgressStorage
import io.tripventory.shared.offline.store.MigratingStorage
import io.tripventory.shared.offline.store.PlatformUnavailableStorage
import io.tripventory.shared.offline.store.OfflineStorageProvider
import io.tripventory.shared.offline.store.GenerationReceiptOutcome
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Monotonic in-memory revocations distinguish a new authorization from stale rendered data. */
data class PrivateReadRevocations(val accountEpoch: Long = 0, val scopes: Map<String, Long> = emptyMap()) {
    fun currentFor(other: PrivateReadRevocations, scope: String): Boolean =
        accountEpoch == other.accountEpoch && scopes[scope] == other.scopes[scope]
}

enum class DateOnlyReceiptStatus { None, Pending, Unconfirmed, Failed }

data class DateOnlyReceiptState(val attempt: Long = 0, val status: DateOnlyReceiptStatus = DateOnlyReceiptStatus.None)

interface OfflineCacheStorage {
    fun getStringOrNull(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
    /** Wait until previously accepted writes are persisted (IndexedDB queues them asynchronously). */
    suspend fun awaitPersistence() = Unit
    /** Optional exact-key receipt; null means the caller must use the existing full persistence barrier. */
    suspend fun awaitPersistenceFor(keys: Set<String>): Boolean? = null
}

/** Browser demo history exists only for this authenticated composition. */
class SessionCacheStorage : OfflineCacheStorage {
    private val values = mutableMapOf<String, String>()
    override fun getStringOrNull(key: String) = values[key]
    override fun putString(key: String, value: String) { values[key] = value }
    override fun remove(key: String) { values.remove(key) }
}

class SettingsCacheStorage(private val settings: Settings = Settings()) : OfflineCacheStorage {
    override fun getStringOrNull(key: String): String? = settings.getStringOrNull(key)
    override fun putString(key: String, value: String) {
        settings.putString(key, value)
    }
    override fun remove(key: String) {
        settings.remove(key)
    }
}

/**
 * Account-partitioned local read cache backed by multiplatform [Settings].
 *
 * Keeps the user's last synced travel history, dashboard summary, flight statistics,
 * countries progress, curated sights, visits, collections, and transport activities
 * browsable offline across Android, iOS, JVM, and Web without leaking data across accounts.
 */
class OfflineReadCache(
    private val storage: OfflineCacheStorage = OfflineStorageProvider.cacheStorage(),
    private val namespace: String = "local",
    private val onSave: ((String, LocalWriteResult) -> Unit)? = null
) {
    constructor(
        settings: Settings,
        namespace: String = "local",
        onSave: ((String, LocalWriteResult) -> Unit)? = null
    ) : this(SettingsCacheStorage(settings), namespace, onSave)

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    // Durable denials survive restarts and supersede older reads.
    private val denialSerializer = SetSerializer(String.serializer())
    private val storedInitialDenials = load(KEY_PRIVATE_READ_DENIALS, denialSerializer).orEmpty()
    private val initialDenials = storedInitialDenials + legacySensitiveDenials()
    private val _privateReadDenials = MutableStateFlow(initialDenials)
    // null means a marker write/removal was attempted but its durable contents are unknown.
    private var persistedDenials: Set<String>? = storedInitialDenials
    val privateReadDenials = _privateReadDenials.asStateFlow()
    private val _privateReadRevocations = MutableStateFlow(PrivateReadRevocations())
    val privateReadRevocations = _privateReadRevocations.asStateFlow()
    // Recorded-track retirement is independent of private-history and film source markers.
    data class FlightPackReadState(val generation: Long = 0, val allowed: Boolean = true)
    private val flightPackPersistence = FlightPackPersistence(storage, namespace)
    val flightPackAccess = flightPackPersistence.flightPackAccess
    private val _travelFilmHistoryRevision = MutableStateFlow(0L)
    val travelFilmHistoryRevision = _travelFilmHistoryRevision.asStateFlow()
    // On reopen, match the intended source digest against readable bytes. Legacy caches gain a witness on replacement.
    private val filmWitnessStorage: OfflineCacheStorage
        get() = (storage as? MigratingStorage)?.countryFallbackMarkerStorage() ?: storage
    private fun filmWitnessKey(key: String) = "tripventory.cache.$namespace.film-source-witness.$key"
    private fun filmDigest(raw: String) = "sha256:" + Sha256.hex(raw.encodeToByteArray())
    private fun filmRaw(key: String): String? =
        store(key).read() ?: if (key == KEY_COUNTRIES_PROGRESS) null else storage.getStringOrNull(legacyStorageKey(key))
    private fun filmWitnessMatches(key: String): Boolean = runCatching {
        when (val witness = filmWitnessStorage.getStringOrNull(filmWitnessKey(key))) {
            null -> true
            "absent" -> filmRaw(key) == null
            "blocked" -> false
            else -> filmRaw(key)?.let(::filmDigest) == witness
        }
    }.getOrDefault(false)

    private val failedTravelFilmWrites by lazy {
        MutableStateFlow(TRAVEL_FILM_HISTORY_KEYS.filterNot(::filmWitnessMatches).toSet())
    }
    val travelFilmHistoryWritesCurrent: Boolean get() = failedTravelFilmWrites.value.isEmpty()

    private fun reportFilmWrite(key: String, result: LocalWriteResult, changed: Boolean = false) {
        if (key !in TRAVEL_FILM_HISTORY_KEYS) return
        val before = failedTravelFilmWrites.value
        val after = if (result == LocalWriteResult.Stored && filmWitnessMatches(key)) before - key else before + key
        failedTravelFilmWrites.value = after
        if (changed || before != after) _travelFilmHistoryRevision.update { it + 1 }
    }

    private fun recordFilmWitness(key: String, witness: String, retireOnFailure: Boolean = true): Boolean {
        if (key !in TRAVEL_FILM_HISTORY_KEYS) return true
        // Initialize against previous bytes before changing the expectation.
        val before = failedTravelFilmWrites.value
        val recorded = runCatching {
            val marker = filmWitnessKey(key)
            if (filmWitnessStorage.getStringOrNull(marker) != witness) filmWitnessStorage.putString(marker, witness)
            filmWitnessStorage.getStringOrNull(marker) == witness
        }.getOrDefault(false)
        if (!recorded) {
            // If the independent witness cannot be written, retire old payloads where
            // possible. Never claim a durable purge if both stores refuse writes/deletes.
            failedTravelFilmWrites.value = before + key
            _travelFilmHistoryRevision.update { it + 1 }
            if (retireOnFailure) {
                bestEffort { store(key).clear() }
                bestEffort { storage.remove(legacyStorageKey(key)) }
            }
        }
        return recorded
    }

    init {
        // Both independently owned archive and film sources observe deferred platform rejections.
        OfflineStorageProvider.addDeferredFailureListener { storageKey, result ->
            val rest = storageKey.removePrefix("tripventory.store.cache.$namespace.")
            if (rest != storageKey) {
                val key = rest.removeSuffix(".manifest").replace(CHUNK_SUFFIX, "")
                if (key == KEY_FLIGHT_PACKS && result != LocalWriteResult.Stored) flightPackPersistence.invalidateFlightPacks(false)
                if (key in TRAVEL_FILM_HISTORY_KEYS) recordFilmWitness(key, "blocked")
                reportFilmWrite(key, result)
                onSave?.invoke(key, result)
            } else if (storageKey == flightPackPersistence.retirementKey && result != LocalWriteResult.Stored) {
                flightPackPersistence.invalidateFlightPacks(false)
            }
        }
    }
    private var readSequence = 0L
    private var cacheEpoch = 0L
    private var dateOnlyWriteRevision = 0L
    private var dateOnlyReceiptSequence = 0L
    private val _dateOnlyReceipt = MutableStateFlow(DateOnlyReceiptState())
    val dateOnlyReceipt = _dateOnlyReceipt.asStateFlow()
    private val readGenerations = mutableMapOf<String, Long>()
    fun beginPrivateRead(scope: String): Long = (++readSequence).also {
        readGenerations[scope] = it
        if (scope == KEY_DATE_ONLY_FLIGHTS && _dateOnlyReceipt.value.status == DateOnlyReceiptStatus.Pending)
            _dateOnlyReceipt.value = _dateOnlyReceipt.value.copy(status = DateOnlyReceiptStatus.Unconfirmed)
    }
    fun currentPrivateRead(scope: String, attempt: Long): Boolean = readGenerations[scope] == attempt
    fun privateReadDenied(scope: String): Boolean = scope in _privateReadDenials.value

    private val denialPersistence = Mutex()

    suspend fun resolvePrivateRead(scope: String, attempt: Long, allowed: Boolean, evictOnFailure: List<String> = emptyList(),
        relatedDenial: Pair<String, Long>? = null, grantCurrent: () -> Boolean = { true }): Boolean =
        if (scope.startsWith(FLIGHT_JOURNEY_SCOPE_PREFIX)) {
            require(relatedDenial == null && evictOnFailure.isEmpty())
            if (allowed) false else denyFlightJourneyRead(scope, attempt)
        } else resolvePrivateReadInternal(scope, attempt, allowed,
            if (scope == KEY_VISIT_TIMELINE) (evictOnFailure + KEY_VISITS).distinct() else evictOnFailure,
            relatedDenial, countryProgress = null, grantCurrent = grantCurrent)

    // Journey denials preserve the archive and use an independent fallback.
    private suspend fun persistJourneyFallback(scope: String): Boolean {
        val fallback = (storage as? MigratingStorage)?.countryFallbackMarkerStorage() ?: return false
        return try {
            val old = readLegacyCountryMarkers(fallback)
            val desired = old.scopes + scope
            if (old.chunked != desired &&
                fallbackMarkerStore(fallback).write(json.encodeToString(denialSerializer, desired)) != LocalWriteResult.Stored) return false
            fallback.awaitPersistence()
            val confirmed = readLegacyCountryMarkers(fallback)
            confirmed.chunked == desired && desired.all { it in confirmed.scopes }
        } catch (cancelled: CancellationException) { throw cancelled } catch (_: Throwable) { false }
    }

    private suspend fun persistJourneyPrimary(desired: Set<String>): Boolean {
        persistedDenials = null
        val confirmed = try {
            save(KEY_PRIVATE_READ_DENIALS, denialSerializer, desired) == LocalWriteResult.Stored &&
                confirmsPersisted(KEY_PRIVATE_READ_DENIALS, denialSerializer, desired)
        } catch (cancelled: CancellationException) { throw cancelled } catch (_: Throwable) { false }
        if (confirmed) persistedDenials = desired
        return confirmed
    }

    private suspend fun denyFlightJourneyRead(scope: String, attempt: Long): Boolean {
        if (!currentPrivateRead(scope, attempt)) return false
        val epoch = cacheEpoch
        _privateReadDenials.update { it + scope }
        _privateReadRevocations.update { it.copy(scopes = it.scopes + (scope to attempt)) }
        // Persist revocations even after a new read or route disposal.
        val confirmed = withContext(NonCancellable) {
            // Time each storage operation separately from lock acquisition.
            denialPersistence.withLock {
                if (cacheEpoch != epoch || !privateReadDenied(scope)) return@withLock false
                val fallback = withTimeoutOrNull(900L) { persistJourneyFallback(scope) } == true
                val primary = withTimeoutOrNull(900L) { persistJourneyPrimary(_privateReadDenials.value) } == true
                fallback || primary
            }
        }
        currentCoroutineContext().ensureActive()
        return confirmed && cacheEpoch == epoch
    }

    /**
     * The caller has checked a positive authoritative same-flight response. The
     * old route must be reconciled durably while its refusal is still in force.
     * A bare generic grant cannot reopen this domain.
     */
    suspend fun grantFlightJourneyRead(scope: String, attempt: Long, stillAuthorized: () -> Boolean = { true }, reconcileArchive: suspend () -> Boolean): Boolean {
        require(scope.startsWith(FLIGHT_JOURNEY_SCOPE_PREFIX))
        val epoch = cacheEpoch
        fun current() = cacheEpoch == epoch && currentPrivateRead(scope, attempt) && stillAuthorized()
        return denialPersistence.withLock {
            if (!current()) return@withLock false
            val recovering = privateReadDenied(scope)
            if (recovering && !privateFlightHistoryStorageAvailable) return@withLock false
            if (withTimeoutOrNull(2_000L) { reconcileArchive() } != true || !current()) return@withLock false
            if (!recovering) return@withLock !privateReadDenied(scope)
            // Retain the fallback until the primary grant commits.
            suspend fun repair() {
                if (cacheEpoch != epoch) return
                withContext(NonCancellable) {
                    withTimeoutOrNull(2_000L) {
                        try { persistJourneyFallback(scope) } catch (_: Throwable) { Unit }
                        try { persistJourneyPrimary(_privateReadDenials.value) } catch (_: Throwable) { Unit }
                    }
                }
            }
            try {
                val granted = withTimeoutOrNull(2_000L) {
                    (storage !is MigratingStorage || persistJourneyFallback(scope)) && current() &&
                        persistJourneyPrimary(_privateReadDenials.value - scope) && current() &&
                        clearLegacyDenial(scope) && current()
                } == true
                if (!granted || !current()) {
                    repair()
                    return@withLock false
                }
                _privateReadDenials.update { it - scope }
                true
            } catch (cancelled: CancellationException) {
                repair()
                throw cancelled
            } catch (_: Throwable) {
                repair()
                false
            }
        }
    }

    /**
     * A fresh, authoritative country response may restore this exact denied payload.
     * A durable refusal cannot be cleared while a surviving older offline copy is still readable.
     * Ordinary authorized responses remain usable in memory if their offline copy cannot be updated.
     */
    suspend fun grantCountryProgress(attempt: Long, fresh: CountryProgressDto): Boolean {
        val scope = KEY_COUNTRIES_PROGRESS
        val epoch = cacheEpoch
        currentCoroutineContext().ensureActive()
        if (cacheEpoch != epoch || !currentPrivateRead(scope, attempt)) return false
        if (!privateReadDenied(scope)) {
            // An ordinary refresh cannot lift a denial. Publish this authorized
            // result independently of unrelated marker persistence.
            save(scope, CountryProgressDto.serializer(), fresh)
            return cacheEpoch == epoch && currentPrivateRead(scope, attempt) && !privateReadDenied(scope)
        }
        // A refused scope still requires exact durable replacement under the lock.
        if (!resolvePrivateReadInternal(scope, attempt, true, listOf(scope), null, fresh)) return false
        currentCoroutineContext().ensureActive()
        return cacheEpoch == epoch && currentPrivateRead(scope, attempt) && !privateReadDenied(scope)
    }

    /** A timeline refusal also guards the superseded legacy visit episode cache. */
    suspend fun grantVisitTimeline(attempt: Long, fresh: List<VisitTimelineEntryDto>): Boolean {
        val scope = KEY_VISIT_TIMELINE
        val epoch = cacheEpoch
        val recovering = privateReadDenied(scope)
        val serializer = ListSerializer(VisitTimelineEntryDto.serializer())
        val encoded = if (recovering) {
            runCatching { json.encodeToString(serializer, fresh) }.getOrNull() ?: return false
        } else null
        if (!resolvePrivateReadInternal(scope, attempt, true, listOf(scope, KEY_VISITS), null,
                countryProgress = null, visitTimelineRecovery = encoded)) return false
        currentCoroutineContext().ensureActive()
        if (cacheEpoch != epoch || !currentPrivateRead(scope, attempt) || privateReadDenied(scope)) return false
        if (!recovering) save(scope, serializer, fresh)
        return cacheEpoch == epoch && currentPrivateRead(scope, attempt) && !privateReadDenied(scope)
    }

    suspend fun grantTopSights(attempt: Long, fresh: List<SightCatalogItemDto>): Boolean =
        grantRecordSource(KEY_TOP_SIGHTS, attempt, ListSerializer(SightCatalogItemDto.serializer()), fresh)

    suspend fun grantRoadTrips(attempt: Long, fresh: List<RoadTripDto>): Boolean =
        grantRecordSource(KEY_ROAD_TRIPS, attempt, ListSerializer(RoadTripDto.serializer()), fresh)

    suspend fun grantObservedElevations(attempt: Long, fresh: AchievementElevationExtremaDto): Boolean =
        grantRecordSource(KEY_OBSERVED_ELEVATIONS, attempt, AchievementElevationExtremaDto.serializer(), fresh)

    suspend fun grantWrappedAchievements(attempt: Long, fresh: AchievementsDto): Boolean =
        grantRecordSource(KEY_WRAPPED_ACHIEVEMENTS, attempt, AchievementsDto.serializer(), fresh)

    suspend fun grantRarestFinds(attempt: Long, fresh: RarestFindsCacheDto): Boolean =
        grantRecordSource(KEY_RAREST_FINDS, attempt, RarestFindsCacheDto.serializer(), fresh)

    private suspend fun <T> grantRecordSource(key: String, attempt: Long, serializer: KSerializer<T>, fresh: T): Boolean {
        val epoch = cacheEpoch
        currentCoroutineContext().ensureActive()
        if (cacheEpoch != epoch || !currentPrivateRead(key, attempt)) return false
        if (!privateReadDenied(key)) {
            // Allowed scopes need no marker write. Uncertain durable denials still block on restart.
            save(key, serializer, fresh)
            return cacheEpoch == epoch && currentPrivateRead(key, attempt) && !privateReadDenied(key)
        }
        // Only recovery of a previously denied scope needs durable replacement,
        // retirement of derived aggregates and serialized marker clearance.
        val encoded = runCatching { json.encodeToString(serializer, fresh) }.getOrNull() ?: return false
        if (!resolvePrivateReadInternal(key, attempt, true, listOf(key), null,
                countryProgress = null, recordRecovery = encoded)) return false
        currentCoroutineContext().ensureActive()
        return cacheEpoch == epoch && currentPrivateRead(key, attempt) && !privateReadDenied(key)
    }

    private data class FlightRecovery(
        val key: String,
        val encoded: String,
        val sourceAttempts: Map<String, Long> = emptyMap(),
        val expectedSources: Map<String, String> = emptyMap(),
    )

    suspend fun grantTimedFlightHistory(attempt: Long, fresh: List<FlightActivityDto>): Boolean =
        grantFlightHistory(KEY_FLIGHTS, attempt, ListSerializer(FlightActivityDto.serializer()), fresh)

    suspend fun grantDateOnlyFlightHistory(attempt: Long, fresh: List<DateOnlyFlightDto>): Boolean =
        grantFlightHistory(KEY_DATE_ONLY_FLIGHTS, attempt, ListSerializer(DateOnlyFlightDto.serializer()), fresh)

    private suspend fun <T> grantFlightHistory(key: String, attempt: Long, serializer: KSerializer<T>, fresh: T): Boolean {
        // A current response to an already authorized source changes no refusal marker.
        // As with other permitted record sources, do not queue it behind unrelated
        // durable denial/repair work. The controller still owns the ordinary save and
        // exact date-only persistence receipt. Any surviving cold refusal remains closed.
        currentCoroutineContext().ensureActive()
        val epoch = cacheEpoch
        if (!currentPrivateRead(key, attempt)) return false
        if (!privateReadDenied(key) && !privateReadDenied(KEY_FLIGHT_BRIEFING_HISTORY_SCOPE))
            return cacheEpoch == epoch && currentPrivateRead(key, attempt) &&
                !privateReadDenied(key) && !privateReadDenied(KEY_FLIGHT_BRIEFING_HISTORY_SCOPE)
        val encoded = runCatching { json.encodeToString(serializer, fresh) }.getOrNull() ?: return false
        return resolvePrivateReadInternal(key, attempt, true, listOf(key), null, countryProgress = null,
            flightRecovery = FlightRecovery(key, encoded))
    }

    /** Only the same two fresh, durably replaced sources can restore the briefing domain. */
    suspend fun grantFlightBriefingHistory(
        attempt: Long, timedAttempt: Long, dateAttempt: Long,
        timed: List<FlightActivityDto>, dates: List<DateOnlyFlightDto>,
    ): Boolean = resolvePrivateReadInternal(
        KEY_FLIGHT_BRIEFING_HISTORY_SCOPE, attempt, true, listOf(KEY_FLIGHT_BRIEFINGS), null, countryProgress = null,
        flightRecovery = FlightRecovery(KEY_FLIGHT_BRIEFINGS, "[]",
            sourceAttempts = mapOf(KEY_FLIGHTS to timedAttempt, KEY_DATE_ONLY_FLIGHTS to dateAttempt),
            expectedSources = mapOf(
                KEY_FLIGHTS to json.encodeToString(ListSerializer(FlightActivityDto.serializer()), timed),
                KEY_DATE_ONLY_FLIGHTS to json.encodeToString(ListSerializer(DateOnlyFlightDto.serializer()), dates),
            )),
    )

    private suspend fun resolvePrivateReadInternal(
        scope: String, attempt: Long, allowed: Boolean, evictOnFailure: List<String>,
        relatedDenial: Pair<String, Long>?, countryProgress: CountryProgressDto?,
        flightRecovery: FlightRecovery? = null,
        visitTimelineRecovery: String? = null,
        recordRecovery: String? = null,
        grantCurrent: () -> Boolean = { true },
    ): Boolean {
        require(!allowed || relatedDenial == null)
        if (allowed && !grantCurrent()) return false
        if (!currentPrivateRead(scope, attempt) || relatedDenial?.let { !currentPrivateRead(it.first, it.second) } == true) return false
        val epoch = cacheEpoch
        fun recoveryCurrent() = flightRecovery?.sourceAttempts?.all { (key, generation) ->
            currentPrivateRead(key, generation) && !privateReadDenied(key)
        } != false
        if (!recoveryCurrent()) return false
        // Revoke in memory before the first suspension. The outbox is never evicted.
        if (!allowed) {
            // The route pair and rejected endpoint are made private in one in-memory transition
            // and in the same durable marker, not separate writes that can lose one refusal.
            _privateReadDenials.value = _privateReadDenials.value + scope + listOfNotNull(relatedDenial?.first)
            _privateReadRevocations.update { it.copy(scopes = it.scopes + (scope to attempt) + listOfNotNull(relatedDenial)) }
            // Direct denied cache domains are removed immediately, but denial of one entity
            // must not erase unrelated account-wide flight/visit history on a working store.
            if (scope == KEY_DATE_ONLY_FLIGHTS || scope == KEY_FLIGHT_BRIEFING_HISTORY_SCOPE ||
                relatedDenial?.first == KEY_FLIGHT_BRIEFING_HISTORY_SCOPE) {
                _dateOnlyReceipt.value = DateOnlyReceiptState(++dateOnlyReceiptSequence)
            }
            if (scope in evictOnFailure) remove(scope)
            if (scope == KEY_VISIT_TIMELINE) remove(KEY_VISITS)
            if (scope == "overview-stats" || relatedDenial != null) evictOnFailure.forEach(::remove)
        }
        return try {
            denialPersistence.withLock {
                if (cacheEpoch != epoch || (allowed && !grantCurrent())) return@withLock false
                val current = currentPrivateRead(scope, attempt)
                // A paired denial was installed while this attempt was authoritative, before
                // it could suspend on the mutex. A later begin does not undo that refusal.
                // Persist the currently active markers, without re-adding a superseded scope
                // that a newer authorized read may already have cleared.
                if (!current && (allowed || relatedDenial == null)) return@withLock false
                if (allowed && privateReadDenied(scope) &&
                    ((scope == KEY_COUNTRIES_PROGRESS && countryProgress == null) ||
                        (scope == KEY_VISIT_TIMELINE && visitTimelineRecovery == null) ||
                        (scope in RECORD_RECOVERY_SCOPES && recordRecovery == null) ||
                        (scope in FLIGHT_RECOVERY_SCOPES && flightRecovery == null))) return@withLock false
                // Aggregate Worldmark facts derived from a refused source may not reappear
                // after that source is freshly authorized. Retire the older physical copy first.
                if (allowed && privateReadDenied(scope) && scope in WORLDMARK_EVIDENCE_SCOPES) {
                    val retired = try {
                        withTimeoutOrNull(2_000L) {
                            retireWorldmarkAggregate()
                        } == true
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) { false }
                    currentCoroutineContext().ensureActive()
                    if (!retired || cacheEpoch != epoch || !currentPrivateRead(scope, attempt)) return@withLock false
                }
                // The public guarded save stays closed while denied. Only a typed, current
                // authoritative response may write its replacement here under the same lock.
                // Keep the marker in force until the replacement itself is confirmed durable.
                if (allowed && scope == KEY_COUNTRIES_PROGRESS && privateReadDenied(scope)) {
                    val fresh = countryProgress ?: return@withLock false
                    val serializer = CountryProgressDto.serializer()
                    val replacementConfirmed = try {
                        saveInternal(scope, serializer, fresh) == LocalWriteResult.Stored &&
                            withTimeoutOrNull(2_000L) {
                                confirmsPersisted(scope, serializer, fresh) &&
                                    currentPrivateRead(scope, attempt) && cacheEpoch == epoch &&
                                    clearLegacyDenial(KEY_COUNTRIES_PROGRESS)
                            } == true
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        false
                    }
                    currentCoroutineContext().ensureActive()
                    if (!replacementConfirmed || cacheEpoch != epoch || !currentPrivateRead(scope, attempt)) return@withLock false
                }
                // A refused timeline must replace the exact old payload and durably retire the
                // pre-timeline visit copy before lifting the shared denial.
                if (allowed && scope == KEY_VISIT_TIMELINE && privateReadDenied(scope)) {
                    val encoded = visitTimelineRecovery ?: return@withLock false
                    val confirmed = try {
                        withTimeoutOrNull(2_000L) {
                            persistFlightRecovery(FlightRecovery(KEY_VISITS, "null")) &&
                                persistFlightRecovery(FlightRecovery(scope, encoded)) &&
                                currentPrivateRead(scope, attempt) && cacheEpoch == epoch && clearLegacyDenial(scope)
                        } == true
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        false
                    }
                    currentCoroutineContext().ensureActive()
                    if (!confirmed || cacheEpoch != epoch || !currentPrivateRead(scope, attempt)) return@withLock false
                }
                // Record sources have typed authoritative recovery, not an untyped marker grant
                // followed by a best-effort save that could resurrect an older physical payload.
                if (allowed && scope in RECORD_RECOVERY_SCOPES && privateReadDenied(scope)) {
                    val encoded = recordRecovery ?: return@withLock false
                    val confirmed = try {
                        withTimeoutOrNull(2_000L) {
                            persistFlightRecovery(FlightRecovery(scope, encoded)) &&
                                currentPrivateRead(scope, attempt) && cacheEpoch == epoch && clearLegacyDenial(scope)
                        } == true
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) { false }
                    currentCoroutineContext().ensureActive()
                    if (!confirmed || cacheEpoch != epoch || !currentPrivateRead(scope, attempt)) return@withLock false
                }
                // A flight grant may not clear its source marker over a surviving older
                // payload. While the pair is denied, both fresh sources also need proof
                // even if one source's own marker had already been cleared.
                if (allowed && scope in FLIGHT_RECOVERY_SCOPES &&
                    (privateReadDenied(scope) || privateReadDenied(KEY_FLIGHT_BRIEFING_HISTORY_SCOPE))) {
                    val replacement = flightRecovery ?: return@withLock false
                    val confirmed = try {
                        withTimeoutOrNull(2_000L) {
                            persistFlightRecovery(replacement) && recoveryCurrent() &&
                                currentPrivateRead(scope, attempt) && cacheEpoch == epoch &&
                                clearLegacyDenial(scope)
                        } == true
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        false
                    }
                    currentCoroutineContext().ensureActive()
                    if (!confirmed || cacheEpoch != epoch || !currentPrivateRead(scope, attempt) ||
                        !recoveryCurrent()) return@withLock false
                }
                // Another scope can be revoked while the country write is flushing. Read
                // the live marker set only now, so that its denial is not dropped.
                if (allowed && !grantCurrent()) return@withLock false
                val old = _privateReadDenials.value
                val next = if (allowed) old - scope else if (current) old + scope + listOfNotNull(relatedDenial?.first) else old
                if (allowed && old == next && persistedDenials?.let { scope !in it && it == next } == true) return@withLock true
                if (!allowed && persistedDenials == next) return@withLock current
                suspend fun restoreDenialMarker() {
                    // Compensation is serialized with grants/denials. A stale or cancelled grant must
                    // not leave its optimistic disk marker cleared while the in-memory scope stays denied.
                    // Bound the await; if storage refuses the repair, evict private read payloads.
                    if (cacheEpoch != epoch) return
                    val desired = _privateReadDenials.value
                    persistedDenials = null
                    val repaired = withContext(NonCancellable) {
                        try {
                            save(KEY_PRIVATE_READ_DENIALS, denialSerializer, desired) == LocalWriteResult.Stored &&
                                withTimeoutOrNull(2_000L) { confirmsPersisted(KEY_PRIVATE_READ_DENIALS, denialSerializer, desired) } == true
                        } catch (_: Throwable) { false }
                    }
                    if (cacheEpoch != epoch) {
                        remove(KEY_PRIVATE_READ_DENIALS)
                        persistedDenials = null
                        return
                    }
                    if (repaired) persistedDenials = desired
                    else if (privateReadDenied(scope)) evictOnFailure.forEach(::remove)
                }
                // A failed confirmation or cancelled write can have changed disk already.
                persistedDenials = null
                val persisted = try {
                    save(KEY_PRIVATE_READ_DENIALS, denialSerializer, next) == LocalWriteResult.Stored &&
                        withTimeoutOrNull(2_000L) { confirmsPersisted(KEY_PRIVATE_READ_DENIALS, denialSerializer, next) } == true
                } catch (cancelled: CancellationException) {
                    if (allowed) restoreDenialMarker()
                    throw cancelled
                } catch (_: Throwable) {
                    false
                }
                if (cacheEpoch != epoch) {
                    remove(KEY_PRIVATE_READ_DENIALS)
                    persistedDenials = null
                    return@withLock false
                }
                if (!currentPrivateRead(scope, attempt) || !recoveryCurrent() || (allowed && !grantCurrent())) {
                    if (allowed) restoreDenialMarker()
                    else if (relatedDenial != null) {
                        if (persisted) persistedDenials = next
                        else if (privateReadDenied(scope) || privateReadDenied(relatedDenial.first)) evictOnFailure.forEach(::remove)
                    }
                    return@withLock false
                }
                if (persisted) persistedDenials = next
                // Clear only the same successfully persisted authoritative grant, preserving concurrent
                // denials for other scopes (whose serialized marker write follows this operation).
                if (allowed && persisted) _privateReadDenials.value = _privateReadDenials.value - scope
                else if (allowed) restoreDenialMarker()
                if (!allowed && !persisted) evictOnFailure.forEach(::remove)
                !allowed || persisted
            }
        } catch (cancelled: CancellationException) {
            if (!allowed && cacheEpoch == epoch && (privateReadDenied(scope) || relatedDenial?.let { privateReadDenied(it.first) } == true)) {
                // A route may be disposed while waiting for the marker lock. Preserve the refusal
                // on disk when possible; otherwise conservatively evict the private read payloads.
                val repaired = withContext(NonCancellable) {
                    try {
                        withTimeoutOrNull(2_000L) {
                            denialPersistence.withLock {
                                if (cacheEpoch != epoch) return@withLock true
                                val desired = _privateReadDenials.value
                                persistedDenials = null
                                val ok = save(KEY_PRIVATE_READ_DENIALS, denialSerializer, desired) == LocalWriteResult.Stored &&
                                    confirmsPersisted(KEY_PRIVATE_READ_DENIALS, denialSerializer, desired)
                                if (ok) persistedDenials = desired
                                ok
                            }
                        } == true
                    } catch (_: Throwable) { false }
                }
                if (!repaired && cacheEpoch == epoch && (privateReadDenied(scope) || relatedDenial?.let { privateReadDenied(it.first) } == true)) {
                    evictOnFailure.forEach(::remove)
                }
            }
            throw cancelled
        }
    }

    /** Persist the index first; an unindexed historical snapshot is never written. */
    suspend fun <T> saveOverviewPeriod(
        key: String, serializer: KSerializer<T>, value: T, stillCurrent: (() -> Boolean)? = null,
    ): LocalWriteResult {
        require(key.startsWith("overview_stats_v3_"))
        val epoch = cacheEpoch
        val primary = (storage as? MigratingStorage)?.primaryPrivateMarkerStorage() ?: storage
        val root = "tripventory.store.cache.$namespace.$KEY_OVERVIEW_PERIOD_KEYS"
        val index = ChunkedLocalStore(primary, root)
        val failed = LocalWriteResult.Failed("period-index")
        fun current() = cacheEpoch == epoch && stillCurrent?.invoke() != false &&
            !privateReadDenied("overview-stats") && !privateReadDenied(key)
        val (expected, manifest, receipt) = denialPersistence.withLock {
            if (!current()) return LocalWriteResult.Failed("denied")
            val keys = load(KEY_OVERVIEW_PERIOD_KEYS, denialSerializer).orEmpty() + key
            val encoded = json.encodeToString(denialSerializer, keys)
            // A refresh may arrive while the browser is still delivering the first
            // transaction's callback. Never replace an identical primary generation.
            if (index.read() != encoded) {
                val result = save(KEY_OVERVIEW_PERIOD_KEYS, denialSerializer, keys)
                if (result != LocalWriteResult.Stored) {
                    val failure = if (result == LocalWriteResult.QuotaExceeded) result else failed
                    if (current()) onSave?.invoke(key, failure)
                    return failure
                }
            }
            Triple(encoded, primary.getStringOrNull("$root.manifest") ?: return failed,
                index.generationReceipt(encoded) ?: return failed)
        }
        // Never block a revocation on browser callbacks. Only an owner who can
        // revalidate both reads may observe the same late receipt for a second window.
        val outcome = withTimeoutOrNull(2_000L) { receipt() }
            ?: if (stillCurrent != null && current()) withTimeoutOrNull(2_000L) { receipt() } else null
        if (outcome != GenerationReceiptOutcome.Confirmed) {
            if (current() && primary.getStringOrNull("$root.manifest") == manifest) onSave?.invoke(key, failed)
            return failed
        }
        return denialPersistence.withLock {
            currentCoroutineContext().ensureActive()
            if (!current()) return@withLock LocalWriteResult.Failed("denied")
            if (primary.getStringOrNull("$root.manifest") != manifest || index.read() != expected) return@withLock failed
            save(key, serializer, value)
        }
    }

    fun overviewPeriodKeys(): Set<String> = load(KEY_OVERVIEW_PERIOD_KEYS, denialSerializer).orEmpty()
        .filterTo(mutableSetOf()) { it.startsWith("overview_stats_v3_") }

    /** Chunked store for one payload; keys include the account namespace, so accounts never share a copy. */
    // A previous country copy can survive failed asynchronous deletion. Do not mix
    // country chunks with an older Settings store if the current platform store is available.
    private val countryStorage = countryProgressStorage(storage)
    private fun store(key: String) = ChunkedLocalStore(
        when {
            key == KEY_COUNTRIES_PROGRESS -> countryStorage
            key == KEY_PRIVATE_READ_DENIALS && storage is MigratingStorage -> storage.primaryPrivateMarkerStorage()
            else -> storage
        },
        "tripventory.store.cache.$namespace.$key",
    )

    /** The pre-chunking single-entry key, read once for migration and then deleted. */
    private fun legacyStorageKey(key: String): String = "tripventory.cache.$namespace.$key"

    private data class LegacyCountryMarkers(val chunked: Set<String>?, val single: Set<String>?) {
        val scopes: Set<String> get() = chunked.orEmpty() + single.orEmpty()
    }

    private fun fallbackMarkerStore(legacy: OfflineCacheStorage) =
        ChunkedLocalStore(legacy, "tripventory.store.cache.$namespace.$KEY_PRIVATE_READ_DENIALS")

    private fun readLegacyCountryMarkers(legacy: OfflineCacheStorage): LegacyCountryMarkers {
        val raw = fallbackMarkerStore(legacy).read()
        // A present but corrupt marker is not evidence that the refusal was lifted.
        check(raw != null || legacy.getStringOrNull("tripventory.store.cache.$namespace.$KEY_PRIVATE_READ_DENIALS.manifest") == null)
        val single = legacy.getStringOrNull(legacyStorageKey(KEY_PRIVATE_READ_DENIALS))
        return LegacyCountryMarkers(
            raw?.let { checkNotNull(decode(denialSerializer, it)) },
            single?.let { checkNotNull(decode(denialSerializer, it)) },
        )
    }

    private fun legacySensitiveDenials(): Set<String> {
        val legacy = (storage as? MigratingStorage)?.countryFallbackMarkerStorage() ?: return emptySet()
        val sensitive = FLIGHT_RECOVERY_SCOPES + KEY_COUNTRIES_PROGRESS + KEY_VISIT_TIMELINE + RECORD_RECOVERY_SCOPES
        return runCatching { readLegacyCountryMarkers(legacy).scopes.filter {
            it in sensitive || it.startsWith(FLIGHT_JOURNEY_SCOPE_PREFIX)
        }.toSet() }.getOrDefault(sensitive + KEY_FLIGHT_JOURNEY_MARKER_UNCERTAIN)
    }

    /** Under the denial mutex, only after the exact replacement is independently durable. */
    private suspend fun clearLegacyDenial(scope: String): Boolean {
        val legacy = (storage as? MigratingStorage)?.countryFallbackMarkerStorage() ?: return true
        val old = readLegacyCountryMarkers(legacy)
        if (scope !in old.scopes && old.single == null) return true
        // Retain all other scopes even when the single-entry marker differs from chunks.
        val chunked = old.scopes - scope
        val single = old.single?.minus(scope)
        if (chunked != old.chunked &&
            fallbackMarkerStore(legacy).write(json.encodeToString(denialSerializer, chunked)) != LocalWriteResult.Stored) return false
        if (single != old.single) legacy.putString(legacyStorageKey(KEY_PRIVATE_READ_DENIALS),
            json.encodeToString(denialSerializer, checkNotNull(single)))
        legacy.awaitPersistence()
        val confirmed = readLegacyCountryMarkers(legacy)
        return scope !in confirmed.scopes && confirmed.chunked == chunked && confirmed.single == single
    }

    /** An absent aggregate need not produce a new write. Retain the old physical bytes while
     * denied (load/save are guarded), then retire any surviving readable representation before granting. */
    private suspend fun retireWorldmarkAggregate(): Boolean {
        if (storage is PlatformUnavailableStorage) return false
        val primary = (storage as? MigratingStorage)?.primaryPrivateMarkerStorage() ?: storage
        val fallback = (storage as? MigratingStorage)?.countryFallbackMarkerStorage()
        val key = KEY_WRAPPED_ACHIEVEMENTS
        val manifest = "tripventory.store.cache.$namespace.$key.manifest"
        fun hasCopy(target: OfflineCacheStorage) = target.getStringOrNull(manifest) != null ||
            target.getStringOrNull(legacyStorageKey(key)) != null
        if (!hasCopy(primary) && (fallback == null || !hasCopy(fallback))) return true
        return persistFlightRecovery(FlightRecovery(key, "null"))
    }

    /** Verify the real current store, never a read assembled from primary and Settings chunks.
     * Retire any previously readable old payload by a confirmed tombstone, not a best-effort delete.
     * A source tombstone is JSON null (unavailable, not empty history); briefing tombstones are empty lists.
     */
    private suspend fun persistFlightRecovery(replacement: FlightRecovery): Boolean {
        if (storage is PlatformUnavailableStorage) return false
        val primary = (storage as? MigratingStorage)?.primaryPrivateMarkerStorage() ?: storage
        val fallback = (storage as? MigratingStorage)?.countryFallbackMarkerStorage()
        fun direct(target: OfflineCacheStorage, key: String) =
            ChunkedLocalStore(target, "tripventory.store.cache.$namespace.$key")
        if (replacement.expectedSources.any { (key, expected) -> direct(primary,key).read() != expected }) return false
        val key = replacement.key
        val value = replacement.encoded
        val tombstone = if (key == KEY_FLIGHT_BRIEFINGS) "[]" else "null"
        val primaryCopy = direct(primary,key)
        val changed = primaryCopy.read() != value
        if (key in MEMORY_HISTORY_KEYS && changed) {
            remove(KEY_ON_THIS_DAY)
            invalidateRegionalCollection()
        }
        val witnessRecorded = key !in TRAVEL_FILM_HISTORY_KEYS || recordFilmWitness(key, filmDigest(value), retireOnFailure = changed)
        val result = primaryCopy.write(value)
        onSave?.invoke(key,result)
        if (result != LocalWriteResult.Stored) {
            reportFilmWrite(key, result)
            return false
        }
        val singleKey = legacyStorageKey(key)
        // A previous unchunked entry must not reappear if the new manifest later disappears.
        if (primary.getStringOrNull(singleKey) != null) primary.putString(singleKey,tombstone)
        if (fallback != null) {
            val oldCopy = direct(fallback,key)
            val manifestKey = "tripventory.store.cache.$namespace.$key.manifest"
            if (oldCopy.read() != null || fallback.getStringOrNull(manifestKey) != null) {
                if (oldCopy.write(tombstone) != LocalWriteResult.Stored) return false
            }
            if (fallback.getStringOrNull(singleKey) != null) fallback.putString(singleKey,tombstone)
        }
        primary.awaitPersistence()
        fallback?.awaitPersistence()
        if (primaryCopy.read() != value || primary.getStringOrNull(singleKey).let { it != null && it != tombstone }) return false
        if (replacement.expectedSources.any { (source, expected) -> direct(primary,source).read() != expected }) return false
        if (fallback != null) {
            val old = direct(fallback,key).read()
            val manifest = fallback.getStringOrNull("tripventory.store.cache.$namespace.$key.manifest")
            if ((old != null && old != tombstone) || (old == null && manifest != null) ||
                fallback.getStringOrNull(singleKey).let { it != null && it != tombstone }) return false
        }
        reportFilmWrite(key, if (witnessRecorded) LocalWriteResult.Stored else LocalWriteResult.Failed("film-witness"), changed)
        return true
    }

    // A single, account-scoped last-read edition. Superseded requests cannot repopulate
    // the copy after a history change, a preference change, or account cleanup.
    suspend fun refreshRegionalCollection(
        code: String,
        fetch: suspend () -> RegionalCollectionDto,
    ): RegionalCollectionDto? {
        val request = Any()
        regionalReads.update { it + (namespace to request) }
        try {
            val result = fetch()
            currentCoroutineContext().ensureActive()
            return regionalPublication.withLock {
                if (regionalReads.value[namespace] !== request) return@withLock null
                require(result.code == code)
                if (result.state == "UNAVAILABLE" || result.edition == null) {
                    clearRegionalSnapshot()
                } else {
                    // Never persist owner-only navigation links.
                    val snapshot = result.copy(members = result.members.map { it.copy(evidence = emptyList()) })
                    save(KEY_REGIONAL_COLLECTION, RegionalCollectionDto.serializer(), snapshot)
                }
                // A synchronous history write or account cleanup can invalidate this request
                // even during manifest publication. Undo it before allowing another publisher.
                if (regionalReads.value[namespace] !== request) {
                    clearRegionalSnapshot()
                    return@withLock null
                }
                result
            }
        } finally {
            regionalReads.update { if (it[namespace] === request) it - namespace else it }
        }
    }

    fun invalidateRegionalCollection() {
        regionalReads.update { if (namespace in it) it - namespace else it }
        if (store(KEY_REGIONAL_COLLECTION).storedLabel() != null) clearRegionalSnapshot()
    }

    private fun clearRegionalSnapshot() {
        store(KEY_REGIONAL_COLLECTION).clear()
        bestEffort { storage.remove(legacyStorageKey(KEY_REGIONAL_COLLECTION)) }
    }

    fun cachedRegionalCollection(code: String, edition: String): RegionalCollectionDto? {
        if (!regionalPublication.tryLock()) return null
        return try {
            load(KEY_REGIONAL_COLLECTION, RegionalCollectionDto.serializer())
                ?.takeIf { it.code == code && it.edition == edition }
        } finally {
            regionalPublication.unlock()
        }
    }

    /**
     * Saves [value]. A [LocalWriteResult.QuotaExceeded] or [LocalWriteResult.Failed] result is returned, not dropped,
     * so the caller can tell the user the offline copy is not up to date; the previous copy stays readable.
     */
    val privateFlightHistoryStorageAvailable: Boolean get() = storage !is PlatformUnavailableStorage

    private fun flightPayloadDenied(key: String): Boolean =
        (key in FLIGHT_SOURCE_KEYS && privateReadDenied(key)) ||
            (key == KEY_FLIGHT_BRIEFINGS && (privateReadDenied(KEY_FLIGHT_BRIEFING_HISTORY_SCOPE) ||
                FLIGHT_SOURCE_KEYS.any(::privateReadDenied)))

    private fun visitPayloadDenied(key: String): Boolean =
        (key == KEY_VISIT_TIMELINE || key == KEY_VISITS) && privateReadDenied(KEY_VISIT_TIMELINE)

    private fun recordPayloadDenied(key: String): Boolean =
        (key in RECORD_RECOVERY_SCOPES && privateReadDenied(key)) ||
            (key == KEY_WRAPPED_ACHIEVEMENTS && WORLDMARK_EVIDENCE_SCOPES.any(::privateReadDenied))

    // If the current platform store is inaccessible its unseen private marker
    // may contain a newer refusal. Neither loading nor claiming a saved copy
    // from the old Settings fallback can establish durable authorization.
    private fun unavailablePrivatePayload(key: String): Boolean =
        !privateFlightHistoryStorageAvailable && (key == KEY_COUNTRIES_PROGRESS || key in FLIGHT_SOURCE_KEYS ||
            key == KEY_FLIGHT_BRIEFINGS || key == KEY_VISIT_TIMELINE || key == KEY_VISITS || key in RECORD_RECOVERY_SCOPES)

    fun <T> save(key: String, serializer: KSerializer<T>, value: T): LocalWriteResult =
        saveChecked(key, serializer, value, reportStored = true)

    /** Only the exact primary receipt may clear an earlier failure, even for equal rows. */
    suspend fun saveDateOnlyHistory(
        flights: List<DateOnlyFlightDto>,
        ownerCurrent: () -> Boolean,
        launchLateReceipt: (suspend () -> Unit) -> Job,
    ) {
        currentCoroutineContext().ensureActive()
        if (!ownerCurrent()) return
        val key = KEY_DATE_ONLY_FLIGHTS
        val stored = saveChecked(key, ListSerializer(DateOnlyFlightDto.serializer()), flights, reportStored = false)
        if (stored == LocalWriteResult.Stored) {
            confirmHistory(flights, ownerCurrent, launchLateReceipt) { onSave?.invoke(key, LocalWriteResult.Stored) }
        }
    }

    private fun <T> saveChecked(key: String, serializer: KSerializer<T>, value: T, reportStored: Boolean): LocalWriteResult {
        if ((key in GUARDED_COUNTRY_PAYLOADS && privateReadDenied(key)) || flightPayloadDenied(key) || visitPayloadDenied(key) || recordPayloadDenied(key))
            return LocalWriteResult.Failed("denied")
        if (unavailablePrivatePayload(key)) {
            val result = LocalWriteResult.Failed("platform-storage-unavailable")
            onSave?.invoke(key, result)
            return result
        }
        if (key != KEY_FLIGHT_PACKS) return saveInternal(key, serializer, value, reportStored)
        if (!privateFlightHistoryStorageAvailable || privateReadDenied(KEY_FLIGHT_JOURNEY_MARKER_UNCERTAIN))
            return LocalWriteResult.Failed("flight-pack-storage-unavailable")
        return flightPackPersistence.replace { saveInternal(key, serializer, value, reportStored) }
    }

    private fun <T> saveInternal(key: String, serializer: KSerializer<T>, value: T, reportStored: Boolean = true): LocalWriteResult {
        if (key == KEY_DATE_ONLY_FLIGHTS) dateOnlyWriteRevision++
        // Encoding can fail (for example on a NaN Double); that must not escape into the caller's UI code.
        var filmChanged = false
        var witnessRecorded = true
        val result = runCatching { json.encodeToString(serializer, value) }.fold(
            onSuccess = { encoded ->
                // History refreshes are common; invalidate memories only when the stored evidence changes.
                val changed = (key in MEMORY_HISTORY_KEYS || key in TRAVEL_FILM_HISTORY_KEYS) && store(key).read() != encoded
                filmChanged = changed && key in TRAVEL_FILM_HISTORY_KEYS
                if (key in TRAVEL_FILM_HISTORY_KEYS)
                    witnessRecorded = recordFilmWitness(key, filmDigest(encoded), retireOnFailure = filmChanged)
                if (key in MEMORY_HISTORY_KEYS && changed) {
                    remove(KEY_ON_THIS_DAY)
                    invalidateRegionalCollection()
                }
                if (key == KEY_COUNTRIES_PROGRESS) invalidateRegionalCollection()
                try {
                    store(key).write(encoded)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Throwable) {
                    reportFilmWrite(key, LocalWriteResult.Failed("write"))
                    throw failure
                }
            },
            onFailure = {
                if (key in TRAVEL_FILM_HISTORY_KEYS) recordFilmWitness(key, "blocked")
                LocalWriteResult.Failed("encode")
            }
        )
        reportFilmWrite(key, if (witnessRecorded) result else LocalWriteResult.Failed("film-witness"),
            filmChanged && result == LocalWriteResult.Stored)
        if (result == LocalWriteResult.Stored) removeMigratedLegacyEntry(key)
        if (reportStored || result != LocalWriteResult.Stored) onSave?.invoke(key, result)
        return result
    }

    /** A successful synchronous save is insufficient on Wasm until the IndexedDB queue drains. */
    suspend fun <T> confirmsPersisted(key: String, serializer: KSerializer<T>, value: T): Boolean {
        if (unavailablePrivatePayload(key)) return false
        if (key == KEY_FLIGHT_PACKS && (!privateFlightHistoryStorageAvailable || privateReadDenied(KEY_FLIGHT_JOURNEY_MARKER_UNCERTAIN))) return false
        val generation = flightPackAccess.value.generation
        storage.awaitPersistence()
        val expected = json.encodeToString(serializer, value)
        if (key != KEY_FLIGHT_PACKS) return store(key).read() == expected
        return flightPackPersistence.confirm(generation, expected)
    }

    /** Confirm only the just-written ordinary historical flight generation, not unrelated later catalogue writes.
     * A legacy Settings copy cannot witness a new primary generation. Privacy recovery still uses its stricter
     * existing full persistence and marker protocol.
     */
    suspend fun confirmsDateOnlyHistoryGeneration(
        value: List<DateOnlyFlightDto>,
        ownerCurrent: () -> Boolean = { true },
        launchLateReceipt: ((suspend () -> Unit) -> Job)? = null,
    ): Boolean = confirmHistory(value, ownerCurrent, launchLateReceipt) {}

    private suspend fun confirmHistory(
        value: List<DateOnlyFlightDto>,
        ownerCurrent: () -> Boolean,
        launchLateReceipt: ((suspend () -> Unit) -> Job)?,
        onConfirmed: () -> Unit,
    ): Boolean {
        val key = KEY_DATE_ONLY_FLIGHTS
        val pair = KEY_FLIGHT_BRIEFING_HISTORY_SCOPE
        if (unavailablePrivatePayload(key) || flightPayloadDenied(key) || privateReadDenied(pair)) return false
        val epoch = cacheEpoch
        val attempt = readGenerations[key]
        val writeRevision = dateOnlyWriteRevision
        val receiptSequence = ++dateOnlyReceiptSequence
        val stamp = privateReadRevocations.value
        fun receiptIdentityCurrent() = cacheEpoch == epoch && readGenerations[key] == attempt &&
            dateOnlyWriteRevision == writeRevision && dateOnlyReceiptSequence == receiptSequence &&
            !flightPayloadDenied(key) && !privateReadDenied(pair) &&
            stamp.currentFor(privateReadRevocations.value, key) && stamp.currentFor(privateReadRevocations.value, pair)
        fun current() = ownerCurrent() && receiptIdentityCurrent()
        fun publish(status: DateOnlyReceiptStatus) {
            if (current()) _dateOnlyReceipt.value = DateOnlyReceiptState(receiptSequence, status)
        }
        fun retirePending() {
            // The observing controller may be closed/restarted offline. It cannot confirm
            // anything after retirement, but this exact still-pending receipt is now unconfirmed.
            // Never mutate a newer receipt, failure, denial or account's state.
            if (receiptIdentityCurrent() &&
                _dateOnlyReceipt.value == DateOnlyReceiptState(receiptSequence, DateOnlyReceiptStatus.Pending)) {
                _dateOnlyReceipt.value = DateOnlyReceiptState(receiptSequence, DateOnlyReceiptStatus.Unconfirmed)
            }
        }
        val primary = (storage as? MigratingStorage)?.primaryPrivateMarkerStorage() ?: storage
        val receipt = ChunkedLocalStore(primary, "tripventory.store.cache.$namespace.$key")
            .generationReceipt(json.encodeToString(ListSerializer(DateOnlyFlightDto.serializer()), value))
        currentCoroutineContext().ensureActive()
        if (!current()) return false
        suspend fun finish(outcome: GenerationReceiptOutcome?): Boolean {
            currentCoroutineContext().ensureActive()
            if (!current()) return false
            when (outcome) {
                GenerationReceiptOutcome.Confirmed -> {
                    publish(DateOnlyReceiptStatus.None)
                    if (current()) onConfirmed()
                }
                GenerationReceiptOutcome.Failed -> publish(DateOnlyReceiptStatus.Failed)
                GenerationReceiptOutcome.Superseded, null -> publish(DateOnlyReceiptStatus.Unconfirmed)
            }
            return outcome == GenerationReceiptOutcome.Confirmed
        }
        if (receipt == null) return finish(GenerationReceiptOutcome.Failed)
        // The foreground bound is still exactly two seconds. A timeout is not a failed transaction.
        val immediate = withTimeoutOrNull(2_000L) { receipt() }
        currentCoroutineContext().ensureActive()
        if (!current()) return false
        if (immediate != null) return finish(immediate)
        if (launchLateReceipt == null) return finish(null)
        publish(DateOnlyReceiptStatus.Pending)
        // Bound the spinner, not the lifetime of the exact session-owned receipt.
        val observer = launchLateReceipt {
            if (current()) kotlinx.coroutines.coroutineScope {
                val timer = launch { kotlinx.coroutines.delay(2_000L); retirePending() }
                try { finish(receipt()) } finally { timer.cancel() }
            }
        }
        // Also runs when the owner cancels before the coroutine body ever starts.
        observer.invokeOnCompletion { retirePending() }
        return false
    }

    fun <T> load(key: String, serializer: KSerializer<T>): T? {
        if (key == KEY_FLIGHT_PACKS && (!privateFlightHistoryStorageAvailable || flightPackPersistence.flightPacksRetired() || !flightPackAccess.value.allowed ||
                privateReadDenied(KEY_FLIGHT_JOURNEY_MARKER_UNCERTAIN))) return null
        if ((key in GUARDED_COUNTRY_PAYLOADS && privateReadDenied(key)) || flightPayloadDenied(key) || visitPayloadDenied(key) || recordPayloadDenied(key)) return null
        // Genuine current online responses remain usable in memory, but not as
        // an authorization to recover a possibly revoked older offline copy.
        if (unavailablePrivatePayload(key)) return null
        val raw = store(key).read()
            ?: (if (key == KEY_PRIVATE_READ_DENIALS && storage is MigratingStorage)
                fallbackMarkerStore(storage.countryFallbackMarkerStorage()).read() else null)
            ?: return if (key == KEY_COUNTRIES_PROGRESS) null else migrateLegacy(key, serializer)
        return decode(serializer, raw)
    }

    /** Only a verified empty retirement may seed a new archive collection. An uncertain nonempty
     * pack stays unavailable instead of silently losing unrelated journeys during an update. */
    fun canInitializeFlightPacks(): Boolean {
        if (!privateFlightHistoryStorageAvailable || privateReadDenied(KEY_FLIGHT_JOURNEY_MARKER_UNCERTAIN)) return false
        return flightPackPersistence.canInitialize()
    }

    fun remove(key: String) {
        if (key == KEY_FLIGHT_PACKS) {
            flightPackPersistence.retire()
            return
        }
        if (key == KEY_DATE_ONLY_FLIGHTS) {
            dateOnlyWriteRevision++
            _dateOnlyReceipt.value = DateOnlyReceiptState(++dateOnlyReceiptSequence)
        }
        val filmChanged = key in TRAVEL_FILM_HISTORY_KEYS && (store(key).read() != null ||
            runCatching { storage.getStringOrNull(legacyStorageKey(key)) != null }.getOrDefault(true))
        val witnessRecorded = key !in TRAVEL_FILM_HISTORY_KEYS || recordFilmWitness(key, "absent")
        if (key in MEMORY_HISTORY_KEYS) remove(KEY_ON_THIS_DAY)
        if (key in MEMORY_HISTORY_KEYS || key == KEY_COUNTRIES_PROGRESS) invalidateRegionalCollection()
        if (key == KEY_REGIONAL_COLLECTION) regionalReads.update { it - namespace }
        store(key).clear()
        if (key == KEY_PRIVATE_READ_DENIALS && storage is MigratingStorage) {
            fallbackMarkerStore(storage.countryFallbackMarkerStorage()).clear()
        }
        bestEffort { storage.remove(legacyStorageKey(key)) }
        if (key in TRAVEL_FILM_HISTORY_KEYS) reportFilmWrite(key,
            if (witnessRecorded) LocalWriteResult.Stored else LocalWriteResult.Failed("film-witness"), filmChanged)
    }

    /**
     * Copies a legacy single-entry value into the chunked store, then deletes the legacy entry. A legacy value that does
     * not decode is deleted without being copied, which matches the old behaviour of returning null for it.
     */
    private fun <T> migrateLegacy(key: String, serializer: KSerializer<T>): T? {
        val legacyKey = legacyStorageKey(key)
        val raw = runCatching { storage.getStringOrNull(legacyKey) }.getOrNull() ?: return null
        val value = decode(serializer, raw)
        if (value == null) {
            removeMigratedLegacyEntry(key)
            return null
        }
        if (store(key).write(raw) == LocalWriteResult.Stored) removeMigratedLegacyEntry(key)
        return value
    }

    private fun removeMigratedLegacyEntry(key: String) {
        bestEffort {
            // The Settings refusal is independent of the current primary marker. A
            // primary migration or refresh may retire only its own old entry. Country
            // recovery explicitly canonicalizes/updates the fallback marker after proof.
            if (key == KEY_PRIVATE_READ_DENIALS && storage is MigratingStorage) {
                storage.removePrimaryLegacyEntry(legacyStorageKey(key))
            } else storage.remove(legacyStorageKey(key))
        }
    }

    private fun <T> decode(serializer: KSerializer<T>, raw: String): T? =
        runCatching { json.decodeFromString(serializer, raw) }.getOrNull()

    fun clearAll() {
        cacheEpoch++
        _privateReadRevocations.value = PrivateReadRevocations(accountEpoch = cacheEpoch)
        overviewPeriodKeys().forEach(::remove)
        ALL_KEYS.forEach(::remove)
        _privateReadDenials.value = emptySet()
        persistedDenials = null
        readGenerations.clear()
    }

    companion object {
        private val CHUNK_SUFFIX = Regex("""\.g\d+\.c\d+$""")
        const val KEY_PRIVATE_READ_DENIALS = "private_read_denials"
        const val KEY_FLIGHT_BRIEFING_HISTORY_SCOPE = "flight-briefing-history"
        private val FLIGHT_SOURCE_KEYS = setOf(KEY_FLIGHTS, KEY_DATE_ONLY_FLIGHTS)
        private val FLIGHT_RECOVERY_SCOPES = FLIGHT_SOURCE_KEYS + KEY_FLIGHT_BRIEFING_HISTORY_SCOPE
        const val KEY_OVERVIEW_PERIOD_KEYS = "overview_period_keys"
        const val KEY_DASHBOARD_SUMMARY = "dashboard_summary"
        const val KEY_FLIGHT_STATISTICS = "flight_statistics"
        const val KEY_FLIGHT_BRIEFINGS = "flight_briefings"
        const val KEY_FLIGHT_BRIEFING_DENIED = "flight_briefing_denied"
        const val KEY_FLIGHT_PACKS = "flight_journey_packs"
        private const val FLIGHT_JOURNEY_SCOPE_PREFIX = "flight-journey:"
        private const val KEY_FLIGHT_JOURNEY_MARKER_UNCERTAIN = "flight-journey-marker-uncertain"
        fun flightJourneyReadScope(id: String): String = "$FLIGHT_JOURNEY_SCOPE_PREFIX$id"
        const val KEY_CONNECTION_ACCEPTANCES = "connection_acceptances"
        const val KEY_FLIGHTS = "flights"
        const val KEY_DATE_ONLY_FLIGHTS = "flights_date_only"
        const val KEY_COUNTRIES_PROGRESS = "countries_progress"
        const val KEY_COUNTRY_DRAFT = "country_memory_draft"
        const val KEY_COUNTRY_DIRECTORY = "country_directory"
        const val KEY_COUNTRY_HISTORY_PROPOSALS = "country_history_proposals"
        const val KEY_COUNTRY_HISTORY_LOCAL_DRAFTS = "country_history_local_drafts"
        const val KEY_COUNTRY_HISTORY_SERVER_PROPOSALS = "country_history_server_proposals"
        private val GUARDED_COUNTRY_PAYLOADS = setOf(KEY_COUNTRIES_PROGRESS, KEY_COUNTRY_HISTORY_SERVER_PROPOSALS)
        const val KEY_TOP_SIGHTS = "top_sights"
        const val KEY_UNESCO_SIGHTS = "unesco_sights"
        const val KEY_VISITS = "visits"
        const val KEY_VISIT_TIMELINE = "visit_timeline"
        const val KEY_ON_THIS_DAY = "on_this_day"
        // The same account can have multiple cache handles. Keep only active request identities.
        private val regionalPublication = Mutex()
        private val regionalReads = MutableStateFlow<Map<String, Any>>(emptyMap())
        private const val KEY_REGIONAL_COLLECTION = "regional_collection"
        const val KEY_COLLECTIONS = "collections"
        const val KEY_ROAD_TRIPS = "road_trips"
        const val KEY_CSV_IMPORT_BATCH_ID = "csv_import_active_batch_id"
        const val KEY_ICS_IMPORT_BATCH_ID = "ics_import_active_batch_id"
        const val KEY_FLIGHT_IMPORT_COMMIT_RECOVERY = "flight_import_commit_recovery"
        const val KEY_ACHIEVEMENTS_SEEN_UNLOCKS = "achievements.seen-unlocks"
        const val KEY_WRAPPED_ACHIEVEMENTS = "wrapped.achievements"
        const val KEY_WRAPPED_AIRCRAFT_TIERS = "wrapped.aircraft-tiers"
        const val KEY_EXPLORE_STATE = "explore_state"
        const val KEY_CANDIDATE_PREVIEW = "candidate_preview"
        const val KEY_PRIVATE_SIGHT_SCORE_PILOT = "private_sight_score_pilot"
        const val KEY_EXPERIENCE_INTERESTS = "experience.interests"
        const val KEY_EXPERIENCE_FIT_CONSTRAINTS = "experience.fit_constraints"
        const val KEY_RAREST_FINDS = "overview.rarest-finds"

        const val KEY_OBSERVED_ELEVATIONS = "records.observed-elevations"

        private val RECORD_RECOVERY_SCOPES = setOf(KEY_TOP_SIGHTS, KEY_ROAD_TRIPS, KEY_OBSERVED_ELEVATIONS, KEY_WRAPPED_ACHIEVEMENTS, KEY_RAREST_FINDS)
        private val WORLDMARK_EVIDENCE_SCOPES = FLIGHT_RECOVERY_SCOPES + setOf(KEY_VISITS, KEY_VISIT_TIMELINE,
            KEY_COUNTRIES_PROGRESS, KEY_TOP_SIGHTS, KEY_ROAD_TRIPS)

        private val TRAVEL_FILM_HISTORY_KEYS = setOf(KEY_FLIGHTS, KEY_DATE_ONLY_FLIGHTS, KEY_ROAD_TRIPS,
            KEY_COUNTRIES_PROGRESS, KEY_FLIGHT_BRIEFING_DENIED)
        private val MEMORY_HISTORY_KEYS = setOf(KEY_FLIGHTS, KEY_DATE_ONLY_FLIGHTS, KEY_VISITS, KEY_VISIT_TIMELINE, KEY_ROAD_TRIPS)

        val ALL_KEYS = listOf(
            KEY_PRIVATE_READ_DENIALS, KEY_OVERVIEW_PERIOD_KEYS, KEY_FLIGHT_BRIEFING_DENIED, KEY_FLIGHT_BRIEFINGS, KEY_FLIGHT_PACKS, KEY_CONNECTION_ACCEPTANCES, KEY_DASHBOARD_SUMMARY, KEY_FLIGHT_STATISTICS, KEY_FLIGHTS, KEY_DATE_ONLY_FLIGHTS,
            KEY_COUNTRIES_PROGRESS, KEY_COUNTRY_DRAFT, KEY_COUNTRY_DIRECTORY, KEY_COUNTRY_HISTORY_PROPOSALS,
            KEY_COUNTRY_HISTORY_LOCAL_DRAFTS, KEY_COUNTRY_HISTORY_SERVER_PROPOSALS,
            KEY_TOP_SIGHTS, KEY_UNESCO_SIGHTS, KEY_VISITS, KEY_VISIT_TIMELINE, KEY_ON_THIS_DAY,
            KEY_COLLECTIONS, KEY_REGIONAL_COLLECTION, KEY_ROAD_TRIPS, KEY_CSV_IMPORT_BATCH_ID, KEY_ICS_IMPORT_BATCH_ID, KEY_FLIGHT_IMPORT_COMMIT_RECOVERY,
            KEY_OBSERVED_ELEVATIONS,
            KEY_ACHIEVEMENTS_SEEN_UNLOCKS, KEY_WRAPPED_ACHIEVEMENTS, KEY_WRAPPED_AIRCRAFT_TIERS,
            KEY_EXPLORE_STATE, KEY_RAREST_FINDS, KEY_CANDIDATE_PREVIEW, KEY_PRIVATE_SIGHT_SCORE_PILOT, KEY_EXPERIENCE_INTERESTS,
            KEY_EXPERIENCE_FIT_CONSTRAINTS
        )
    }
}
