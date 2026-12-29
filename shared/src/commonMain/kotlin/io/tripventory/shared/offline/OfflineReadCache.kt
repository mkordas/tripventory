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
import io.tripventory.shared.offline.store.GenerationReceiptOutcome
import io.tripventory.shared.offline.store.LocalWriteResult
import io.tripventory.shared.offline.store.countryProgressStorage
import io.tripventory.shared.offline.store.MigratingStorage
import io.tripventory.shared.offline.store.PlatformUnavailableStorage
import io.tripventory.shared.offline.store.OfflineStorageProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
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

enum class DateOnlyReceiptStatus { None, Pending, Unconfirmed, Failed }

data class DateOnlyReceiptState(val attempt: Long = 0, val status: DateOnlyReceiptStatus = DateOnlyReceiptStatus.None)

/** Monotonic in-memory revocations distinguish a new authorization from stale rendered data. */
data class PrivateReadRevocations(val accountEpoch: Long = 0, val scopes: Map<String, Long> = emptyMap()) {
    fun currentFor(other: PrivateReadRevocations, scope: String): Boolean =
        accountEpoch == other.accountEpoch && scopes[scope] == other.scopes[scope]
}

interface OfflineCacheStorage {
    fun getStringOrNull(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
    /** Wait until previously accepted writes are persisted (IndexedDB queues them asynchronously). */
    suspend fun awaitPersistence() = Unit
    /** Optional exact-key receipt; null means the caller must use the existing full persistence barrier. */
    suspend fun awaitPersistenceFor(keys: Set<String>): Boolean? = null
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

    // Account-local authoritative denials survive reopening a route or restarting offline.
    // A generation makes a late success unable to clear a newer denial.
    private val denialSerializer = SetSerializer(String.serializer())
    private val storedInitialDenials = load(KEY_PRIVATE_READ_DENIALS, denialSerializer).orEmpty()
    private val initialDenials = storedInitialDenials + legacySensitiveDenials()
    private val _privateReadDenials = MutableStateFlow(initialDenials)
    // null means a marker write/removal was attempted but its durable contents are unknown.
    private var persistedDenials: Set<String>? = storedInitialDenials
    val privateReadDenials = _privateReadDenials.asStateFlow()
    private val _privateReadRevocations = MutableStateFlow(PrivateReadRevocations())
    val privateReadRevocations = _privateReadRevocations.asStateFlow()
    private val _travelFilmHistoryRevision = MutableStateFlow(0L)
    val travelFilmHistoryRevision = _travelFilmHistoryRevision.asStateFlow()
    // The independent film witness must match actual cold bytes, not an optimistic save result.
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
            // A failed witness retires payloads where possible; both-store failure is not a durable purge.
            failedTravelFilmWrites.value = before + key
            _travelFilmHistoryRevision.update { it + 1 }
            if (retireOnFailure) {
                bestEffort { store(key).clear() }
                bestEffort { storage.remove(legacyStorageKey(key)) }
            }
        }
        return recorded
    }

    // Internal period tombstones/index receipts must not overwrite a newer
    // storage failure with an optimistic or late generic success/failure notice.
    private val overviewWriteFailureRevisions = mutableMapOf<String, Long>()
    private fun overviewFailureRevision(key: String) = overviewWriteFailureRevisions[key] ?: 0L
    private fun recordOverviewWriteFailure(key: String, result: LocalWriteResult) {
        if ((key == KEY_OVERVIEW_PERIOD_KEYS || overviewPeriodStorageKey(key)) && result != LocalWriteResult.Stored)
            overviewWriteFailureRevisions[key] = overviewFailureRevision(key) + 1
    }

    init {
        // Observe queued platform rejections as well as synchronous write failures.
        if (onSave != null || storage is MigratingStorage) {
            OfflineStorageProvider.addDeferredFailureListener { storageKey, result ->
                val rest = storageKey.removePrefix("tripventory.store.cache.$namespace.")
                if (rest != storageKey) {
                    val key = rest.removeSuffix(".manifest").replace(CHUNK_SUFFIX, "")
                    if (key in TRAVEL_FILM_HISTORY_KEYS) recordFilmWitness(key, "blocked")
                    reportFilmWrite(key, result)
                    recordOverviewWriteFailure(key, result)
                    onSave?.invoke(key, result)
                }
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
        resolvePrivateReadInternal(scope, attempt, allowed,
            if (scope == KEY_VISIT_TIMELINE) (evictOnFailure + KEY_VISITS).distinct() else evictOnFailure,
            relatedDenial, countryProgress = null, grantCurrent = grantCurrent)

    /**
     * A fresh, authoritative country response may restore this exact denied payload.
     * A durable refusal cannot be cleared while a surviving older offline copy is still readable.
     * Ordinary authorized responses remain usable in memory if their offline copy cannot be updated.
     */
    suspend fun grantCountryProgress(attempt: Long, fresh: CountryProgressDto): Boolean = grantCountryProgress(attempt, fresh) { true }

    suspend fun grantCountryProgress(attempt: Long, fresh: CountryProgressDto, stillCurrent: () -> Boolean): Boolean {
        val scope = KEY_COUNTRIES_PROGRESS
        val epoch = cacheEpoch
        currentCoroutineContext().ensureActive()
        if (!stillCurrent() || cacheEpoch != epoch || !currentPrivateRead(scope, attempt)) return false
        if (!privateReadDenied(scope)) {
            // Ordinary authoritative country reads do not wait for unrelated denial repair.
            save(scope, CountryProgressDto.serializer(), fresh)
            return stillCurrent() && cacheEpoch == epoch && currentPrivateRead(scope, attempt) && !privateReadDenied(scope)
        }
        // Refused reads require durable typed recovery.
        if (!resolvePrivateReadInternal(scope, attempt, true, listOf(scope), null, fresh, grantCurrent = stillCurrent)) return false
        currentCoroutineContext().ensureActive()
        return stillCurrent() && cacheEpoch == epoch && currentPrivateRead(scope, attempt) && !privateReadDenied(scope)
    }

    suspend fun grantOverviewRead(periodKey: String, overviewAttempt: Long, periodAttempt: Long,
        fresh: io.tripventory.shared.api.OverviewStatsDto, stillCurrent: () -> Boolean): OverviewReadGrant {
        val epoch = cacheEpoch
        fun current() = stillCurrent() && cacheEpoch == epoch && currentPrivateRead(OVERVIEW_READ_SCOPE, overviewAttempt) &&
            currentPrivateRead(periodKey, periodAttempt)
        currentCoroutineContext().ensureActive()
        if (overviewPeriodKey(fresh) != periodKey || !current()) return OverviewReadGrant.Rejected
        if (!overviewPayloadDenied(periodKey)) return OverviewReadGrant.Ordinary
        val encoded = runCatching { json.encodeToString(io.tripventory.shared.api.OverviewStatsDto.serializer(), fresh) }
            .getOrNull() ?: return OverviewReadGrant.Rejected
        val granted = resolvePrivateReadInternal(OVERVIEW_READ_SCOPE, overviewAttempt, true,
            overviewPeriodKeys().toList() + periodKey, null, countryProgress = null, grantCurrent = ::current,
            overviewRecovery = OverviewRecovery(periodKey, periodAttempt, encoded))
        return if (granted && current() && !overviewPayloadDenied(periodKey)) OverviewReadGrant.Recovered else OverviewReadGrant.Rejected
    }

    /** A timeline refusal also guards the superseded legacy visit episode cache. */
    suspend fun grantVisitTimeline(attempt: Long, fresh: List<VisitTimelineEntryDto>): Boolean = grantVisitTimeline(attempt, fresh) { true }

    suspend fun grantVisitTimeline(attempt: Long, fresh: List<VisitTimelineEntryDto>, stillCurrent: () -> Boolean): Boolean {
        if (!stillCurrent()) return false
        val scope = KEY_VISIT_TIMELINE
        val epoch = cacheEpoch
        val recovering = privateReadDenied(scope)
        val serializer = ListSerializer(VisitTimelineEntryDto.serializer())
        val encoded = if (recovering) {
            runCatching { json.encodeToString(serializer, fresh) }.getOrNull() ?: return false
        } else null
        if (!resolvePrivateReadInternal(scope, attempt, true, listOf(scope, KEY_VISITS), null,
                countryProgress = null, visitTimelineRecovery = encoded, grantCurrent = stillCurrent)) return false
        currentCoroutineContext().ensureActive()
        if (!stillCurrent() || cacheEpoch != epoch || !currentPrivateRead(scope, attempt) || privateReadDenied(scope)) return false
        if (!recovering) save(scope, serializer, fresh)
        return stillCurrent() && cacheEpoch == epoch && currentPrivateRead(scope, attempt) && !privateReadDenied(scope)
    }

    suspend fun grantTopSights(attempt: Long, fresh: List<SightCatalogItemDto>): Boolean = grantTopSights(attempt, fresh) { true }

    suspend fun grantTopSights(attempt: Long, fresh: List<SightCatalogItemDto>, stillCurrent: () -> Boolean): Boolean =
        grantRecordSource(KEY_TOP_SIGHTS, attempt, ListSerializer(SightCatalogItemDto.serializer()), fresh, stillCurrent)

    suspend fun grantRoadTrips(attempt: Long, fresh: List<RoadTripDto>): Boolean = grantRoadTrips(attempt, fresh) { true }

    suspend fun grantRoadTrips(attempt: Long, fresh: List<RoadTripDto>, stillCurrent: () -> Boolean): Boolean =
        grantRecordSource(KEY_ROAD_TRIPS, attempt, ListSerializer(RoadTripDto.serializer()), fresh, stillCurrent)

    suspend fun grantObservedElevations(attempt: Long, fresh: AchievementElevationExtremaDto): Boolean = grantObservedElevations(attempt, fresh) { true }

    suspend fun grantObservedElevations(attempt: Long, fresh: AchievementElevationExtremaDto, stillCurrent: () -> Boolean): Boolean =
        grantRecordSource(KEY_OBSERVED_ELEVATIONS, attempt, AchievementElevationExtremaDto.serializer(), fresh, stillCurrent)

    suspend fun grantWrappedAchievements(attempt: Long, fresh: AchievementsDto): Boolean =
        grantRecordSource(KEY_WRAPPED_ACHIEVEMENTS, attempt, AchievementsDto.serializer(), fresh)

    suspend fun grantRarestFinds(attempt: Long, fresh: RarestFindsCacheDto): Boolean = grantRarestFinds(attempt, fresh) { true }

    suspend fun grantRarestFinds(attempt: Long, fresh: RarestFindsCacheDto, stillCurrent: () -> Boolean): Boolean =
        grantRecordSource(KEY_RAREST_FINDS, attempt, RarestFindsCacheDto.serializer(), fresh, stillCurrent)

    private suspend fun <T> grantRecordSource(key: String, attempt: Long, serializer: KSerializer<T>, fresh: T, stillCurrent: () -> Boolean = { true }): Boolean {
        val epoch = cacheEpoch
        currentCoroutineContext().ensureActive()
        if (!stillCurrent() || cacheEpoch != epoch || !currentPrivateRead(key, attempt)) return false
        if (!privateReadDenied(key)) {
            // A current authoritative response for an already allowed scope does
            // not change any refusal marker. Do not wait for an unrelated scope's
            // storage transaction before publishing it. A surviving durable
            // refusal (if storage was uncertain) remains fail-closed on restart.
            save(key, serializer, fresh)
            return stillCurrent() && cacheEpoch == epoch && currentPrivateRead(key, attempt) && !privateReadDenied(key)
        }
        // Only recovery of a previously denied scope needs durable replacement,
        // retirement of derived aggregates and serialized marker clearance.
        val encoded = runCatching { json.encodeToString(serializer, fresh) }.getOrNull() ?: return false
        if (!resolvePrivateReadInternal(key, attempt, true, listOf(key), null,
                countryProgress = null, recordRecovery = encoded, grantCurrent = stillCurrent)) return false
        currentCoroutineContext().ensureActive()
        return stillCurrent() && cacheEpoch == epoch && currentPrivateRead(key, attempt) && !privateReadDenied(key)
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
        overviewRecovery: OverviewRecovery? = null,
    ): Boolean {
        require(!allowed || relatedDenial == null)
        if (allowed && !grantCurrent()) return false
        if (!currentPrivateRead(scope, attempt) || relatedDenial?.let { !currentPrivateRead(it.first, it.second) } == true) return false
        val epoch = cacheEpoch
        fun recoveryCurrent() = (!allowed || grantCurrent()) && (flightRecovery?.sourceAttempts?.all { (key, generation) ->
            currentPrivateRead(key, generation) && !privateReadDenied(key)
        } != false)
        if (!recoveryCurrent()) return false
        // Revoke in memory before the first suspension. The outbox is never evicted.
        if (!allowed) {
            // Revoke the route pair and endpoint together.
            _privateReadDenials.value = _privateReadDenials.value + scope + listOfNotNull(relatedDenial?.first)
            _privateReadRevocations.update { it.copy(scopes = it.scopes + (scope to attempt) + listOfNotNull(relatedDenial)) }
            if (scope == KEY_DATE_ONLY_FLIGHTS || scope == KEY_FLIGHT_BRIEFING_HISTORY_SCOPE ||
                relatedDenial?.first == KEY_FLIGHT_BRIEFING_HISTORY_SCOPE) {
                _dateOnlyReceipt.value = DateOnlyReceiptState(++dateOnlyReceiptSequence)
            }
            // Evict only the denied domains, not unrelated account history.
            if (scope in evictOnFailure) remove(scope)
            if (scope == KEY_VISIT_TIMELINE) remove(KEY_VISITS)
            if (scope == "overview-stats" || relatedDenial != null) evictOnFailure.forEach(::remove)
        }
        return try {
            denialPersistence.withLock {
                if (cacheEpoch != epoch || !recoveryCurrent()) return@withLock false
                val current = currentPrivateRead(scope, attempt)
                // A paired refusal was installed before suspension; persist live markers only.
                if (!current && (allowed || relatedDenial == null)) return@withLock false
                if (allowed && overviewReadScope(scope) && overviewRecovery == null &&
                    (privateReadDenied(scope) || privateReadDenied(OVERVIEW_READ_SCOPE))) return@withLock false
                if (allowed && privateReadDenied(scope) &&
                    ((scope == KEY_COUNTRIES_PROGRESS && countryProgress == null) ||
                        (scope == KEY_VISIT_TIMELINE && visitTimelineRecovery == null) ||
                        (scope in RECORD_RECOVERY_SCOPES && recordRecovery == null) ||
                        (scope in FLIGHT_RECOVERY_SCOPES && flightRecovery == null))) return@withLock false
                // Confirm primary refusal before clearing fallback.
                val typedDenied = listOfNotNull(scope, overviewRecovery?.periodKey).filter(::privateReadDenied)
                if (allowed && typedDenied.isNotEmpty() &&
                    (overviewRecovery != null || scope in (RECORD_RECOVERY_SCOPES + KEY_COUNTRIES_PROGRESS + KEY_VISIT_TIMELINE)) &&
                    (storage is MigratingStorage || typedDenied.any { persistedDenials?.contains(it) != true })) {
                    val denied = _privateReadDenials.value
                    persistedDenials = null
                    val confirmed = try {
                        save(KEY_PRIVATE_READ_DENIALS, denialSerializer, denied) == LocalWriteResult.Stored &&
                            withTimeoutOrNull(2_000L) { confirmsPersisted(KEY_PRIVATE_READ_DENIALS, denialSerializer, denied) } == true
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Throwable) { false }
                    currentCoroutineContext().ensureActive()
                    if (!confirmed || cacheEpoch != epoch) return@withLock false
                    persistedDenials = denied
                    if (!recoveryCurrent() || !currentPrivateRead(scope, attempt)) return@withLock false
                }
                if (allowed && overviewRecovery != null && typedDenied.isNotEmpty()) {
                    val confirmed = try {
                        withTimeoutOrNull(2_000L) {
                            recoverOverviewPeriods(storage, namespace, overviewRecovery, _privateReadDenials.value,
                                { cacheEpoch == epoch && currentPrivateRead(scope, attempt) && recoveryCurrent() },
                                { key, encoded -> persistFlightRecovery(FlightRecovery(key, encoded)) }, ::clearLegacyDenial)
                        } == true
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Throwable) { false }
                    currentCoroutineContext().ensureActive()
                    if (!confirmed || cacheEpoch != epoch || !currentPrivateRead(scope, attempt) || !recoveryCurrent()) return@withLock false
                }
                // Retire old derived Worldmark facts before regrant.
                if (allowed && privateReadDenied(scope) && scope in WORLDMARK_EVIDENCE_SCOPES) {
                    val retired = try {
                        withTimeoutOrNull(2_000L) {
                            retireWorldmarkAggregate()
                        } == true
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) { false }
                    currentCoroutineContext().ensureActive()
                    if (!retired || cacheEpoch != epoch || !currentPrivateRead(scope, attempt) || !recoveryCurrent()) return@withLock false
                }
                // Keep the refusal until a current typed replacement is durable.
                if (allowed && scope == KEY_COUNTRIES_PROGRESS && privateReadDenied(scope)) {
                    val fresh = countryProgress ?: return@withLock false
                    val serializer = CountryProgressDto.serializer()
                    val replacementConfirmed = try {
                        saveInternal(scope, serializer, fresh) == LocalWriteResult.Stored &&
                            withTimeoutOrNull(2_000L) {
                                confirmsPersisted(scope, serializer, fresh) &&
                                    recoveryCurrent() && currentPrivateRead(scope, attempt) && cacheEpoch == epoch &&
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
                // Timeline recovery retires legacy visits before regrant.
                if (allowed && scope == KEY_VISIT_TIMELINE && privateReadDenied(scope)) {
                    val encoded = visitTimelineRecovery ?: return@withLock false
                    val confirmed = try {
                        withTimeoutOrNull(2_000L) {
                            persistFlightRecovery(FlightRecovery(KEY_VISITS, "null")) &&
                                persistFlightRecovery(FlightRecovery(scope, encoded)) &&
                                recoveryCurrent() && currentPrivateRead(scope, attempt) && cacheEpoch == epoch && clearLegacyDenial(scope)
                        } == true
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        false
                    }
                    currentCoroutineContext().ensureActive()
                    if (!confirmed || cacheEpoch != epoch || !currentPrivateRead(scope, attempt)) return@withLock false
                }
                // Record recovery replaces bytes before clearing a marker.
                if (allowed && scope in RECORD_RECOVERY_SCOPES && privateReadDenied(scope)) {
                    val encoded = recordRecovery ?: return@withLock false
                    val confirmed = try {
                        withTimeoutOrNull(2_000L) {
                            persistFlightRecovery(FlightRecovery(scope, encoded)) &&
                                recoveryCurrent() && currentPrivateRead(scope, attempt) && cacheEpoch == epoch && clearLegacyDenial(scope)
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
                if (!recoveryCurrent()) return@withLock false
                val old = _privateReadDenials.value
                val next = if (allowed) old - listOfNotNull(scope, overviewRecovery?.periodKey)
                    else if (current) old + scope + listOfNotNull(relatedDenial?.first) else old
                if (allowed && old == next && persistedDenials?.let { scope !in it && it == next } == true) return@withLock true
                if (!allowed && persistedDenials == next) return@withLock current
                suspend fun restoreDenialMarker() {
                    // Repair a retired grant's optimistic marker under the same lock.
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
                    else if (privateReadDenied(scope) || overviewRecovery?.periodKey?.let(::privateReadDenied) == true)
                        evictOnFailure.forEach(::remove)
                }
                // A failed confirmation or cancelled write can have changed disk already.
                persistedDenials = null
                val persisted = try {
                    save(KEY_PRIVATE_READ_DENIALS, denialSerializer, next) == LocalWriteResult.Stored &&
                        confirmsPersisted(KEY_PRIVATE_READ_DENIALS, denialSerializer, next)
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
                if (allowed && persisted) _privateReadDenials.value = _privateReadDenials.value - listOfNotNull(scope, overviewRecovery?.periodKey)
                else if (allowed) restoreDenialMarker()
                if (!allowed && !persisted) evictOnFailure.forEach(::remove)
                !allowed || persisted
            }
        } catch (cancelled: CancellationException) {
            if (!allowed && cacheEpoch == epoch && (privateReadDenied(scope) || relatedDenial?.let { privateReadDenied(it.first) } == true)) {
                // Persist a received refusal after route disposal; evict on failed repair.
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

    /** Retire an orphan, persist index, then save the period. */
    suspend fun <T> saveOverviewPeriod(key: String, serializer: KSerializer<T>, value: T,
        stillCurrent: () -> Boolean = { true }): LocalWriteResult {
        require(key.startsWith("overview_stats_v3_"))
        val epoch = cacheEpoch
        return denialPersistence.withLock {
            if (cacheEpoch != epoch || !stillCurrent()) return@withLock LocalWriteResult.Failed("account-reset")
            fun current() = cacheEpoch == epoch && stillCurrent() && !overviewPayloadDenied(key)
            if (!current()) return@withLock LocalWriteResult.Failed("denied")
            if (unavailablePrivatePayload(key)) return@withLock LocalWriteResult.Failed("platform-storage-unavailable")
                .also { onSave?.invoke(key, it) }
            val known = overviewPeriodKeys()
            if (key !in known) {
                val retirementFailureRevision = overviewFailureRevision(key)
                val retired = withTimeoutOrNull(2_000L) {
                    retireUnindexedOverviewPeriod(storage, namespace, key, ::current) {
                        persistFlightRecovery(FlightRecovery(key, "null"), reportStored = false, exactOrdinaryTombstone = true)
                    }
                } == true
                currentCoroutineContext().ensureActive()
                if (!current()) return@withLock LocalWriteResult.Failed("retired-owner")
                if (!retired) {
                    if (overviewFailureRevision(key) == retirementFailureRevision)
                        onSave?.invoke(key, LocalWriteResult.Failed("period-retirement-receipt"))
                    return@withLock LocalWriteResult.Failed("period-retirement")
                }
            }
            if (!current()) return@withLock LocalWriteResult.Failed("retired-owner")
            val keys = known + key
            val indexFailureRevision = overviewFailureRevision(KEY_OVERVIEW_PERIOD_KEYS)
            if (saveChecked(KEY_OVERVIEW_PERIOD_KEYS, denialSerializer, keys, reportStored = false) != LocalWriteResult.Stored)
                return@withLock LocalWriteResult.Failed("period-index")
            val primary = (storage as? MigratingStorage)?.primaryPrivateMarkerStorage() ?: storage
            val indexReceipt = ChunkedLocalStore(primary, "tripventory.store.cache.$namespace.$KEY_OVERVIEW_PERIOD_KEYS")
                .generationReceipt(json.encodeToString(denialSerializer, keys))
            val confirmed = try {
                indexReceipt?.invoke() == GenerationReceiptOutcome.Confirmed
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                false
            }
            currentCoroutineContext().ensureActive()
            if (cacheEpoch != epoch) {
                remove(key)
                remove(KEY_OVERVIEW_PERIOD_KEYS)
                return@withLock LocalWriteResult.Failed("account-reset")
            }
            if (!stillCurrent()) return@withLock LocalWriteResult.Failed("retired-owner")
            if (overviewPayloadDenied(key)) return@withLock LocalWriteResult.Failed("denied")
            // A newer deferred failure, especially QuotaExceeded, is stronger
            // evidence than this older exact receipt; leave that notice alone.
            if (overviewFailureRevision(KEY_OVERVIEW_PERIOD_KEYS) == indexFailureRevision)
                onSave?.invoke(KEY_OVERVIEW_PERIOD_KEYS,
                    if (confirmed) LocalWriteResult.Stored else LocalWriteResult.Failed("period-index-receipt"))
            if (!confirmed) return@withLock LocalWriteResult.Failed("period-index")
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
            overviewPeriodStorageKey(key) && storage is MigratingStorage -> storage.withoutLegacyReads()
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
        return runCatching { readLegacyCountryMarkers(legacy).scopes.filterTo(mutableSetOf()) { it in sensitive || overviewReadScope(it) } }
            .getOrDefault(sensitive + OVERVIEW_READ_SCOPE)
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

    /** Confirm exact primary/fallback bytes and tombstones; null is unavailable, not empty history. */
    private suspend fun persistFlightRecovery(replacement: FlightRecovery, reportStored: Boolean = true,
        exactOrdinaryTombstone: Boolean = false): Boolean {
        require(!exactOrdinaryTombstone || (overviewPeriodStorageKey(replacement.key) && replacement.encoded == "null" &&
            replacement.expectedSources.isEmpty() && !reportStored))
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
        if (exactOrdinaryTombstone) recordOverviewWriteFailure(key, result)
        if (reportStored || result != LocalWriteResult.Stored) onSave?.invoke(key,result)
        if (result != LocalWriteResult.Stored) {
            reportFilmWrite(key, result)
            return false
        }
        val singleKey = legacyStorageKey(key)
        // Ordinary unindexed Overview retirement must replace even a legacy key
        // forgotten from optimistic memory after a failed browser write.
        // Privacy recovery keeps its existing full-store confirmation protocol.
        val ordinaryReceipt = if (exactOrdinaryTombstone) primaryCopy.generationReceipt(value) else null
        if (exactOrdinaryTombstone && ordinaryReceipt == null) return false
        // A previous unchunked entry must not reappear if the new manifest later disappears.
        if (exactOrdinaryTombstone || primary.getStringOrNull(singleKey) != null) primary.putString(singleKey,tombstone)
        if (fallback != null) {
            val oldCopy = direct(fallback,key)
            val manifestKey = "tripventory.store.cache.$namespace.$key.manifest"
            if (oldCopy.read() != null || fallback.getStringOrNull(manifestKey) != null) {
                if (oldCopy.write(tombstone) != LocalWriteResult.Stored) return false
            }
            if (fallback.getStringOrNull(singleKey) != null) fallback.putString(singleKey,tombstone)
        }
        if (exactOrdinaryTombstone) {
            // The exact primary manifest and its referenced chunks, plus the
            // independently written legacy key, must all have crossed the FIFO
            // transaction boundary. Later unrelated writes cannot delay them.
            if (ordinaryReceipt?.invoke() != GenerationReceiptOutcome.Confirmed) return false
            val singleConfirmed = primary.awaitPersistenceFor(setOf(singleKey)) ?: run {
                primary.awaitPersistence()
                true
            }
            if (!singleConfirmed || primary.getStringOrNull(singleKey) != tombstone) return false
        } else primary.awaitPersistence()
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
    private fun overviewPayloadDenied(key: String) = overviewPeriodStorageKey(key) &&
        (privateReadDenied(OVERVIEW_READ_SCOPE) || privateReadDenied(key))
    private fun unavailablePrivatePayload(key: String): Boolean =
        !privateFlightHistoryStorageAvailable && (key == KEY_COUNTRIES_PROGRESS || key in FLIGHT_SOURCE_KEYS ||
            key == KEY_FLIGHT_BRIEFINGS || key == KEY_VISIT_TIMELINE || key == KEY_VISITS ||
            key in RECORD_RECOVERY_SCOPES || overviewPeriodStorageKey(key))

    fun <T> save(key: String, serializer: KSerializer<T>, value: T): LocalWriteResult =
        saveChecked(key, serializer, value, reportStored = true)

    private fun <T> saveChecked(key: String, serializer: KSerializer<T>, value: T, reportStored: Boolean): LocalWriteResult {
        if ((key in GUARDED_COUNTRY_PAYLOADS && privateReadDenied(key)) || flightPayloadDenied(key) || visitPayloadDenied(key) ||
            recordPayloadDenied(key) || overviewPayloadDenied(key)) return LocalWriteResult.Failed("denied")
        if (overviewPeriodStorageKey(key) && key !in overviewPeriodKeys()) return LocalWriteResult.Failed("period-index")
        if (unavailablePrivatePayload(key)) {
            val result = LocalWriteResult.Failed("platform-storage-unavailable")
            onSave?.invoke(key, result)
            return result
        }
        return saveInternal(key, serializer, value, reportStored)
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
        recordOverviewWriteFailure(key, result)
        if (reportStored || result != LocalWriteResult.Stored) onSave?.invoke(key, result)
        return result
    }

    /** A successful synchronous save is insufficient on Wasm until the IndexedDB queue drains. */
    suspend fun <T> confirmsPersisted(key: String, serializer: KSerializer<T>, value: T): Boolean {
        if (unavailablePrivatePayload(key)) return false
        storage.awaitPersistence()
        val expected = json.encodeToString(serializer, value)
        return store(key).read() == expected
    }

    /** Confirm only the just-written ordinary historical flight generation, not unrelated later catalogue writes.
     * A legacy Settings copy cannot witness a new primary generation. Privacy recovery still uses its stricter
     * existing full persistence and marker protocol.
     */
    suspend fun confirmsDateOnlyHistoryGeneration(
        value: List<DateOnlyFlightDto>,
        ownerCurrent: () -> Boolean = { true },
        launchLateReceipt: ((suspend () -> Unit) -> Job)? = null,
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
                GenerationReceiptOutcome.Confirmed -> publish(DateOnlyReceiptStatus.None)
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
        // The controller owns/cancels this one bounded late observation; no re-save or marker grant.
        // A separate two-second observation can clear only this exact receipt. On another timeout,
        // report unconfirmed rather than leaving a spinner indefinitely or falsely claiming failure.
        val observer = launchLateReceipt {
            if (current()) finish(withTimeoutOrNull(2_000L) { receipt() })
        }
        // Also runs when the owner cancels before the coroutine body ever starts.
        observer.invokeOnCompletion { retirePending() }
        return false
    }

    fun <T> load(key: String, serializer: KSerializer<T>): T? {
        if ((key in GUARDED_COUNTRY_PAYLOADS && privateReadDenied(key)) || flightPayloadDenied(key) || visitPayloadDenied(key) ||
            recordPayloadDenied(key) || overviewPayloadDenied(key)) return null
        if (overviewPeriodStorageKey(key) && key !in overviewPeriodKeys()) return null
        // Genuine current online responses remain usable in memory, but not as
        // an authorization to recover a possibly revoked older offline copy.
        if (unavailablePrivatePayload(key)) return null
        val raw = store(key).read()
            ?: (if (key == KEY_PRIVATE_READ_DENIALS && storage is MigratingStorage)
                fallbackMarkerStore(storage.countryFallbackMarkerStorage()).read() else null)
            ?: return if (key == KEY_COUNTRIES_PROGRESS || overviewPeriodStorageKey(key)) null else migrateLegacy(key, serializer)
        return decode(serializer, raw)
    }

    fun remove(key: String) {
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
