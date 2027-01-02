package io.tripventory.compose

import com.russhwolf.settings.Settings
import io.tripventory.shared.api.AirportDto
import io.tripventory.shared.api.DashboardSummaryDto
import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.FlightCandidateDto
import io.tripventory.shared.api.FlightCorrectionRequestDto
import io.tripventory.shared.api.FlightNumberSearchRequest
import io.tripventory.shared.api.FlightPotentialBriefingDto
import io.tripventory.shared.api.FlightPotentialBriefingValueDto
import io.tripventory.shared.api.FlightSearchRequest
import io.tripventory.shared.api.FlightStatisticsDto
import io.tripventory.shared.api.FlightTimeDto
import io.tripventory.shared.api.FlightTimelinePageDto
import io.tripventory.shared.api.SelectFlightRequest
import io.tripventory.shared.domain.AirportOption
import io.tripventory.shared.offline.MutationSendResult
import io.tripventory.shared.offline.MutationTransport
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.OfflineSyncEngine
import io.tripventory.shared.offline.store.MigratingStorage
import io.tripventory.shared.offline.DateOnlyReceiptStatus
import io.tripventory.shared.offline.store.LocalWriteResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AppSessionControllerTest {
    private val strings = UiStrings(UiLanguages.fromCode("en", "en"))

    private class MapStorage : OfflineCacheStorage {
        private val values = mutableMapOf<String, String>()
        override fun getStringOrNull(key: String) = values[key]
        override fun putString(key: String, value: String) { values[key] = value }
        override fun remove(key: String) { values.remove(key) }
    }

    /** In-memory [Settings] so the outbox never touches the machine's real preferences. */
    private class MapSettings : Settings {
        private val values = mutableMapOf<String, Any>()
        override val keys: Set<String> get() = values.keys
        override val size: Int get() = values.size
        override fun clear() = values.clear()
        override fun remove(key: String) { values.remove(key) }
        override fun hasKey(key: String) = key in values
        override fun putInt(key: String, value: Int) { values[key] = value }
        override fun getInt(key: String, defaultValue: Int) = values[key] as? Int ?: defaultValue
        override fun getIntOrNull(key: String) = values[key] as? Int
        override fun putLong(key: String, value: Long) { values[key] = value }
        override fun getLong(key: String, defaultValue: Long) = values[key] as? Long ?: defaultValue
        override fun getLongOrNull(key: String) = values[key] as? Long
        override fun putString(key: String, value: String) { values[key] = value }
        override fun getString(key: String, defaultValue: String) = values[key] as? String ?: defaultValue
        override fun getStringOrNull(key: String) = values[key] as? String
        override fun putFloat(key: String, value: Float) { values[key] = value }
        override fun getFloat(key: String, defaultValue: Float) = values[key] as? Float ?: defaultValue
        override fun getFloatOrNull(key: String) = values[key] as? Float
        override fun putDouble(key: String, value: Double) { values[key] = value }
        override fun getDouble(key: String, defaultValue: Double) = values[key] as? Double ?: defaultValue
        override fun getDoubleOrNull(key: String) = values[key] as? Double
        override fun putBoolean(key: String, value: Boolean) { values[key] = value }
        override fun getBoolean(key: String, defaultValue: Boolean) = values[key] as? Boolean ?: defaultValue
        override fun getBooleanOrNull(key: String) = values[key] as? Boolean
    }

    /** Records every request. Dashboard and statistics fail (their DTOs are large); only the requests matter here. */
    private class FakeFlightApi : FlightApi {
        val calls = mutableListOf<String>()
        var flights: List<FlightActivityDto> = emptyList()
        var dateOnlyFlights: List<DateOnlyFlightDto> = emptyList()
        var timedFailure = false
        var dateOnlyFailure = false
        var selectedFlight: FlightActivityDto? = null
        var selectionSuccessGate: CompletableDeferred<Unit>? = null
        var correctionSuccessGate: CompletableDeferred<Unit>? = null
        var timedError: Throwable? = null
        var dateOnlyError: Throwable? = null
        var dashboardError: Throwable? = null
        var statsError: Throwable? = null
        var statsResponse: (suspend (Int?) -> FlightStatisticsDto)? = null
        var dashboardResponse: (suspend (Int?) -> DashboardSummaryDto)? = null
        var flightsGate: CompletableDeferred<Unit>? = null
        var dateOnlyGate: CompletableDeferred<Unit>? = null
        var dateOnlyNonCooperative: CompletableDeferred<Unit>? = null
        var dateOnlyCalls = 0
        val airportGates = mutableMapOf<String, CompletableDeferred<List<AirportDto>>>()

        fun airportGate(query: String) = airportGates.getOrPut(query) { CompletableDeferred() }

        override suspend fun searchAirports(query: String): List<AirportDto> {
            calls += "searchAirports:$query"
            return airportGate(query).await()
        }
        override suspend fun searchFlights(request: FlightSearchRequest): List<FlightCandidateDto> { calls += "searchFlights"; return emptyList() }
        val numberRequests = mutableListOf<FlightNumberSearchRequest>()
        var numberResponse: (suspend (FlightNumberSearchRequest) -> List<FlightCandidateDto>)? = null
        override suspend fun searchFlightsByNumber(request: FlightNumberSearchRequest): List<FlightCandidateDto> {
            calls += "searchFlightsByNumber"
            numberRequests += request
            return numberResponse?.invoke(request) ?: emptyList()
        }
        override suspend fun selectFlight(request: SelectFlightRequest): FlightActivityDto {
            calls += "selectFlight"
            val saved = checkNotNull(selectedFlight)
            flights = flights.filterNot { it.id == saved.id } + saved
            selectionSuccessGate?.await()
            return saved
        }
        override suspend fun myFlights(): List<FlightActivityDto> {
            calls += "myFlights"
            flightsGate?.await()
            timedError?.let { throw it }
            if (timedFailure) throw kotlinx.io.IOException("offline")
            return flights
        }
        override suspend fun myDateOnlyFlights(): List<DateOnlyFlightDto> {
            dateOnlyCalls++
            // Snapshot an old result before the non-cooperative platform callback.
            dateOnlyNonCooperative?.let { gate ->
                val old = dateOnlyFlights
                withContext(NonCancellable) { gate.await() }
                return old
            }
            dateOnlyGate?.await()
            dateOnlyError?.let { throw it }
            if (dateOnlyFailure) throw kotlinx.io.IOException("offline")
            return dateOnlyFlights
        }
        override suspend fun flightTimeline(page: Int, size: Int, year: Int?, timeZoneId: String?, airline: String?, airport: String?, status: String?): FlightTimelinePageDto =
            error("not used")
        override suspend fun flightStatistics(timeZoneId: String?, year: Int?): FlightStatisticsDto {
            calls += "flightStatistics"
            statsResponse?.let { return it(year) }
            statsError?.let { throw it }
            error("offline")
        }
        override suspend fun dashboardSummary(timeZoneId: String?, year: Int?): DashboardSummaryDto {
            calls += "dashboardSummary"
            dashboardResponse?.let { return it(year) }
            dashboardError?.let { throw it }
            error("offline")
        }
        override suspend fun correctFlight(flightId: String, request: FlightCorrectionRequestDto) {
            calls += "correctFlight"
            flights = flights.map { row ->
                if (row.id != flightId) row else row.copy(status = request.status ?: row.status, rowVersion = row.rowVersion + 1)
            }
            correctionSuccessGate?.await()
        }
    }

    private fun flight(id: String) = FlightActivityDto(
        id = id,
        status = "PLANNED",
        flight = FlightCandidateDto(
            "synthetic", "cand-$id", "ZZ100", "ZZ", "ZZ", "AAA", "BBB",
            FlightTimeDto("2026-06-10T06:30", "Europe/Warsaw", "+02:00", "2026-06-10T04:30:00Z"),
            FlightTimeDto("2026-06-10T08:05", "Europe/Paris", "+02:00", "2026-06-10T06:05:00Z"),
            null, "SYNTHETIC"
        ),
        createdAt = "2026-06-01T00:00:00Z"
    )

    private fun airport(iata: String) = AirportDto("geo-$iata", iata, null, "Airport $iata", "City $iata", "Country", "ACTIVE")

    private class Setup(
        val controller: AppSessionController,
        val api: FakeFlightApi,
        val outbox: OfflineOutbox,
        val cache: OfflineReadCache,
    )

    private fun TestScope.setup(
        api: FakeFlightApi = FakeFlightApi(),
        settings: Settings = MapSettings(),
        storage: OfflineCacheStorage = MapStorage(),
        namespace: String = "acct-a",
        onSave: ((String, LocalWriteResult) -> Unit)? = null,
        transport: MutationTransport = MutationTransport { MutationSendResult.Applied },
        fallback: suspend (String) -> List<AirportOption> = { emptyList() }
    ): Setup {
        val outbox = OfflineOutbox(settings, namespace)
        val cache = OfflineReadCache(storage, namespace, onSave = onSave)
        val controller = AppSessionController(api, outbox, cache, OfflineSyncEngine(outbox, transport), this, { strings }, fallback)
        return Setup(controller, api, outbox, cache)
    }

    private suspend fun OfflineOutbox.enqueueOne() {
        enqueue("FLIGHT_SELECT", "{}", createdAtEpochMillis = 1L)
    }

    @Test
    fun `unchanged number and date callbacks retain one pending lookup and its completed candidate`() = runTest {
        val s = setup()
        val result = CompletableDeferred<List<FlightCandidateDto>>()
        s.api.numberResponse = { result.await() }
        val criteria = FlightNumberSearchRequest("ZZ100", "2026-06-10")
        s.controller.onOriginChanged(criteria.flightNumber)
        s.controller.onDepartureDateChanged(criteria.departureDate)
        advanceTimeBy(301); runCurrent()
        assertEquals(listOf(criteria), s.api.numberRequests)
        s.controller.onDepartureDateChanged(criteria.departureDate)
        s.controller.onOriginChanged(criteria.flightNumber)
        result.complete(listOf(flight("current").flight))
        advanceUntilIdle()
        assertEquals(listOf(criteria), s.api.numberRequests)
        assertEquals(listOf("cand-current"), s.controller.state.value.candidates.map { it.candidateId })
        s.controller.onDepartureDateChanged(criteria.departureDate)
        s.controller.onOriginChanged(criteria.flightNumber)
        advanceUntilIdle()
        assertEquals(listOf(criteria), s.api.numberRequests)
        assertEquals(listOf("cand-current"), s.controller.state.value.candidates.map { it.candidateId })
    }

    @Test
    fun `a late noncooperative number search cannot replace the next date's results`() = runTest {
        val s = setup()
        val old = CompletableDeferred<List<FlightCandidateDto>>()
        val current = CompletableDeferred<List<FlightCandidateDto>>()
        s.api.numberResponse = { request ->
            if (request.departureDate == "2026-06-10") withContext(NonCancellable) { old.await() }
            else current.await()
        }
        s.controller.onOriginChanged("ZZ100")
        s.controller.onDepartureDateChanged("2026-06-10")
        advanceTimeBy(301); runCurrent()
        s.controller.onDepartureDateChanged("2026-06-11")
        advanceTimeBy(301); runCurrent()
        current.complete(listOf(flight("new").flight)); runCurrent()
        old.complete(listOf(flight("old").flight)); advanceUntilIdle()
        assertEquals(listOf(FlightNumberSearchRequest("ZZ100", "2026-06-10"), FlightNumberSearchRequest("ZZ100", "2026-06-11")), s.api.numberRequests)
        assertEquals(listOf("cand-new"), s.controller.state.value.candidates.map { it.candidateId })
    }

    @Test
    fun `a cancelled number lookup failure cannot overwrite fresh results for the same criteria`() = runTest {
        val s = setup()
        val old = CompletableDeferred<Unit>()
        val current = CompletableDeferred<List<FlightCandidateDto>>()
        var oldFailed = false
        s.api.numberResponse = {
            when (s.api.numberRequests.size) {
                1 -> withContext(NonCancellable) {
                    old.await()
                    oldFailed = true
                    throw kotlinx.io.IOException("Retired transport failed")
                }
                2 -> emptyList()
                else -> current.await()
            }
        }
        val a = FlightNumberSearchRequest("ZZ100", "2026-06-10")
        val b = FlightNumberSearchRequest("ZZ100", "2026-06-11")
        try {
            s.controller.onOriginChanged(a.flightNumber)
            s.controller.onDepartureDateChanged(a.departureDate)
            advanceTimeBy(301); runCurrent()
            s.controller.onDepartureDateChanged(b.departureDate)
            advanceTimeBy(301); runCurrent()
            s.controller.onDepartureDateChanged(a.departureDate)
            advanceTimeBy(301); runCurrent()
            assertEquals(listOf(a, b, a), s.api.numberRequests)
            current.complete(listOf(flight("fresh-a").flight)); runCurrent()
            assertEquals(listOf("cand-fresh-a"), s.controller.state.value.candidates.map { it.candidateId })
            old.complete(Unit); advanceUntilIdle()
            assertTrue(oldFailed, "The retired transport must actually finish with an error")
            assertEquals(listOf(a, b, a), s.api.numberRequests)
            assertEquals(listOf("cand-fresh-a"), s.controller.state.value.candidates.map { it.candidateId })
            assertEquals(io.tripventory.shared.domain.FlightSearchPhase.RESULTS, s.controller.state.value.phase)
            assertNull(s.controller.state.value.errorMessage)
        } finally {
            old.complete(Unit)
            current.complete(emptyList())
        }
    }

    @Test
    fun `a current number lookup failure remains visible and the same date can retry`() = runTest {
        val s = setup()
        s.api.numberResponse = {
            if (s.api.numberRequests.size == 1) throw kotlinx.io.IOException("Current transport failed")
            listOf(flight("recovered").flight)
        }
        val criteria = FlightNumberSearchRequest("ZZ100", "2026-06-10")
        s.controller.onOriginChanged(criteria.flightNumber)
        s.controller.onDepartureDateChanged(criteria.departureDate)
        advanceUntilIdle()
        assertEquals(io.tripventory.shared.domain.FlightSearchPhase.ERROR, s.controller.state.value.phase)
        assertNotNull(s.controller.state.value.errorMessage)
        s.controller.onDepartureDateChanged(criteria.departureDate)
        advanceUntilIdle()
        assertEquals(listOf(criteria, criteria), s.api.numberRequests)
        assertEquals(listOf("cand-recovered"), s.controller.state.value.candidates.map { it.candidateId })
        assertEquals(io.tripventory.shared.domain.FlightSearchPhase.RESULTS, s.controller.state.value.phase)
        assertNull(s.controller.state.value.errorMessage)
    }

    @Test
    fun `a new airport search cancels the previous one that is still waiting on the server`() = runTest {
        val s = setup()
        s.controller.onOriginChanged("par")
        advanceTimeBy(221); runCurrent() // first request is now in flight
        s.controller.onOriginChanged("PAR") // same text ignoring case, so a stale answer would pass the "still current" check
        advanceTimeBy(221); runCurrent()
        assertEquals(listOf("searchAirports:par", "searchAirports:PAR"), s.api.calls)

        s.api.airportGate("PAR").complete(listOf(airport("CDG")))
        advanceUntilIdle()
        s.api.airportGate("par").complete(listOf(airport("ORY"))) // late answer from the cancelled search
        advanceUntilIdle()

        assertEquals(listOf("CDG"), s.controller.state.value.originOptions.map { it.iataCode })
    }

    @Test
    fun `unchanged field callbacks preserve pending and completed airport searches`() = runTest {
        val s = setup()
        s.controller.onOriginChanged("KRK")
        s.controller.onDestinationChanged("FRA")
        advanceTimeBy(221); runCurrent()
        s.controller.onOriginChanged("KRK")
        s.controller.onDestinationChanged("FRA")
        advanceTimeBy(221); runCurrent()
        assertEquals(listOf("searchAirports:KRK", "searchAirports:FRA"), s.api.calls)
        s.api.airportGate("KRK").complete(listOf(airport("KRK")))
        s.api.airportGate("FRA").complete(listOf(airport("FRA")))
        advanceUntilIdle()
        s.controller.onOriginChanged("KRK")
        s.controller.onDestinationChanged("FRA")
        advanceUntilIdle()
        assertEquals(listOf("KRK"), s.controller.state.value.originOptions.map { it.iataCode })
        assertEquals(listOf("FRA"), s.controller.state.value.destinationOptions.map { it.iataCode })
        assertEquals(2, s.api.calls.size)
    }

    @Test
    fun `airport search results are kept when input includes surrounding whitespace`() = runTest {
        val s = setup()
        s.controller.onOriginChanged("KRK ")
        s.controller.onDestinationChanged(" FRA ")
        advanceTimeBy(221); runCurrent()
        assertEquals(listOf("searchAirports:KRK", "searchAirports:FRA"), s.api.calls)
        s.api.airportGate("KRK").complete(listOf(airport("KRK")))
        s.api.airportGate("FRA").complete(listOf(airport("FRA")))
        advanceUntilIdle()
        assertEquals(listOf("KRK"), s.controller.state.value.originOptions.map { it.iataCode })
        assertEquals(listOf("FRA"), s.controller.state.value.destinationOptions.map { it.iataCode })
    }

    @Test
    fun `typing faster than the debounce sends only the last query`() = runTest {
        val s = setup()
        s.controller.onOriginChanged("pa")
        advanceTimeBy(100)
        s.controller.onOriginChanged("par")
        advanceTimeBy(100)
        s.controller.onOriginChanged("pari")
        advanceTimeBy(221); runCurrent()
        assertEquals(listOf("searchAirports:pari"), s.api.calls)
        s.api.airportGate("pari").complete(emptyList())
        advanceUntilIdle()
    }

    @Test
    fun `origin and destination searches do not cancel each other`() = runTest {
        val s = setup()
        s.controller.onOriginChanged("war")
        s.controller.onDestinationChanged("par")
        advanceTimeBy(221); runCurrent()
        s.api.airportGate("war").complete(listOf(airport("WAW")))
        s.api.airportGate("par").complete(listOf(airport("CDG")))
        advanceUntilIdle()
        assertEquals(listOf("WAW"), s.controller.state.value.originOptions.map { it.iataCode })
        assertEquals(listOf("CDG"), s.controller.state.value.destinationOptions.map { it.iataCode })
    }

    @Test
    fun `a failed server search falls back to the on-device airports`() = runTest {
        val s = setup(fallback = { listOf(AirportOption("WAW", "Chopin", "Warsaw", "Poland")) })
        s.controller.onOriginChanged("waw")
        advanceTimeBy(221); runCurrent()
        s.api.airportGate("waw").completeExceptionally(RuntimeException("offline"))
        advanceUntilIdle()
        assertEquals(listOf("WAW"), s.controller.state.value.originOptions.map { it.iataCode })
    }

    @Test
    fun `close cancels a pending search`() = runTest {
        val s = setup()
        s.controller.onOriginChanged("par")
        s.controller.close()
        advanceUntilIdle()
        assertEquals(emptyList(), s.api.calls)
    }

    @Test
    fun `sync that applied something reloads flights, dashboard and statistics once each, in order`() = runTest {
        val s = setup()
        s.outbox.enqueueOne()
        s.controller.performOfflineSync()
        assertEquals(listOf("myFlights", "dashboardSummary", "flightStatistics"), s.api.calls)
        assertEquals(emptyList(), s.controller.pendingMutations.value)
        assertEquals(strings.text(UiText.SYNC_APPLIED, 1), s.controller.syncMessage.value)
    }

    @Test
    fun `sync that applied nothing reloads nothing`() = runTest {
        val s = setup(transport = { MutationSendResult.RetryableFailure("offline") })
        s.outbox.enqueueOne()
        s.controller.performOfflineSync()
        assertEquals(emptyList(), s.api.calls)
        assertEquals(1, s.controller.pendingMutations.value.size)
        assertEquals(strings.text(UiText.SYNC_REMAINING, 1), s.controller.syncMessage.value)
    }

    @Test
    fun `sync with a conflict and nothing applied reloads nothing`() = runTest {
        val s = setup(transport = { MutationSendResult.Conflict("version") })
        s.outbox.enqueueOne()
        s.controller.performOfflineSync()
        assertEquals(emptyList(), s.api.calls)
        assertEquals(strings.text(UiText.SYNC_CONFLICTS, 1), s.controller.syncMessage.value)
    }

    @Test
    fun `a new account starts from its own cache, not the previous account's state`() = runTest {
        val settings = MapSettings()
        val storage = MapStorage()
        OfflineReadCache(storage, "acct-a").save(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()), listOf(flight("f1")))

        val a = setup(settings = settings, storage = storage, namespace = "acct-a")
        val b = setup(settings = settings, storage = storage, namespace = "acct-b")

        assertEquals(listOf("f1"), a.controller.state.value.savedFlights.map { it.id })
        assertEquals(emptyList(), b.controller.state.value.savedFlights)
        assertTrue(b.controller.dashboard.value.loading)
        assertNull(b.controller.dashboard.value.summary)
    }

    @Test
    fun `start resets in-memory account state back to the cache and drops queued searches`() = runTest {
        val storage = MapStorage()
        OfflineReadCache(storage, "acct-a").save(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()), listOf(flight("f1")))
        val s = setup(storage = storage)
        s.controller.onOriginChanged("par") // typed under the previous session
        s.controller.selectRecapYear(2024)
        s.controller.dispatch(io.tripventory.shared.domain.AddFlightEvent.DepartureDateChanged("2026-06-10"))
        s.api.calls.clear()

        launch { s.controller.start() }
        advanceUntilIdle()

        assertEquals("", s.controller.state.value.originInput)
        assertEquals("", s.controller.state.value.departureDate)
        assertNull(s.controller.selectedRecapYear.value)
        assertTrue("searchAirports:par" !in s.api.calls, "the stale search must not reach the server")
    }

    @Test
    fun `opening Overview at startup sends each request exactly once`() = runTest {
        val s = setup()
        launch { s.controller.start() }
        launch { s.controller.loadForDestination(AppDestination.OVERVIEW) }
        advanceUntilIdle()
        assertEquals(1, s.api.calls.count { it == "myFlights" }, s.api.calls.toString())
        assertEquals(1, s.api.calls.count { it == "dashboardSummary" }, s.api.calls.toString())
        assertEquals(1, s.api.calls.count { it == "flightStatistics" }, s.api.calls.toString())
        assertEquals(3, s.api.calls.size, s.api.calls.toString())
    }

    @Test
    fun `startup without opening Overview does not load dashboard or statistics`() = runTest {
        val s = setup()
        launch { s.controller.start() }
        launch { s.controller.loadForDestination(AppDestination.FLIGHTS) }
        advanceUntilIdle()
        assertEquals(listOf("myFlights"), s.api.calls)
    }

    @Test
    fun `failed dashboard load leaves an error and keeps the controller usable`() = runTest {
        val s = setup()
        s.controller.loadDashboardSummary()
        assertNotNull(s.controller.dashboard.value.errorMessage)
    }

    @Test
    fun `first cached or partial history publication is baseline but later actual edits change the map revision`() = runTest {
        for (completeCache in listOf(false, true)) {
            val storage = MapStorage()
            val cache = OfflineReadCache(storage, "acct-a")
            cache.save(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()), listOf(flight("cached")))
            if (completeCache) cache.save(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer()), emptyList())
            val s = setup(storage = storage)
            assertEquals(if (completeCache) FlightHistoryAvailability.CACHED else FlightHistoryAvailability.PARTIAL,
                s.controller.flightHistoryAvailability.value)
            val date = DateOnlyFlightDto("date", originIata = "KRK", destinationIata = "FRA", departureDate = "2024-06-01")
            s.api.flights = listOf(flight("server"))
            s.api.dateOnlyFlights = listOf(date)
            s.controller.start()
            advanceUntilIdle()
            assertEquals(0L, s.controller.mappaHistoryRevision.value)
            assertEquals(setOf("server", "date"), s.controller.state.value.savedFlights.map { it.id }.toSet())
            s.api.flights = listOf(flight("server").copy(rowVersion = 2))
            s.controller.loadMyFlights()
            assertEquals(1L, s.controller.mappaHistoryRevision.value)
            s.api.dateOnlyFlights = listOf(date.copy(rowVersion = 2))
            s.controller.loadMyFlights()
            assertEquals(2L, s.controller.mappaHistoryRevision.value)
            s.controller.loadMyFlights()
            assertEquals(2L, s.controller.mappaHistoryRevision.value)
            // A subsequent start establishes a new hydration baseline, without resetting the monotonic revision.
            s.api.flights = listOf(flight("other"))
            s.controller.start()
            advanceUntilIdle()
            assertEquals(2L, s.controller.mappaHistoryRevision.value)
        }
    }

    @Test
    fun `direct completed flight selection changes the map revision while startup history is held`() = runTest {
        val s = setup()
        val gate = CompletableDeferred<Unit>()
        s.api.flightsGate = gate
        launch { s.controller.start() }
        runCurrent()
        assertEquals(FlightHistoryAvailability.LOADING, s.controller.flightHistoryAvailability.value)
        assertEquals(0L, s.controller.mappaHistoryRevision.value)
        val saved = flight("direct").copy(status = "COMPLETED")
        s.api.selectedFlight = saved
        s.controller.addFlight(saved.flight.toOption(strings))
        runCurrent()
        assertEquals(listOf("direct"), s.controller.state.value.savedFlights.map { it.id })
        assertEquals(1L, s.controller.mappaHistoryRevision.value, "The committed mutation must invalidate the footprint before hydration")
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("direct"), s.controller.state.value.savedFlights.map { it.id })
        assertEquals(1L, s.controller.mappaHistoryRevision.value, "Hydration and an identical follow-up must not invalidate again")
    }

    @Test
    fun `committed cancellation before cached startup publication also invalidates the footprint once`() = runTest {
        val storage = MapStorage()
        val cache = OfflineReadCache(storage, "acct-a")
        val planned = flight("planned")
        cache.save(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()), listOf(planned))
        cache.save(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer()), emptyList())
        val s = setup(storage = storage)
        s.api.flights = listOf(planned)
        val gate = CompletableDeferred<Unit>()
        s.api.flightsGate = gate
        launch { s.controller.start() }
        runCurrent()
        assertEquals(FlightHistoryAvailability.CACHED, s.controller.flightHistoryAvailability.value)
        assertEquals(0L, s.controller.mappaHistoryRevision.value)
        s.controller.cancelFlight(s.controller.state.value.savedFlights.single())
        runCurrent()
        assertTrue("correctFlight" in s.api.calls)
        assertEquals(1L, s.controller.mappaHistoryRevision.value, "The committed correction cannot disappear into the initial publication")
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals("CANCELLED", s.controller.state.value.savedFlights.single().status)
        assertEquals(1L, s.controller.mappaHistoryRevision.value, "The identical follow-up is not a second mutation")
    }

    @Test
    fun `late committed selection response still invalidates if startup already published its row`() = runTest {
        val s = setup()
        val historyGate = CompletableDeferred<Unit>()
        val successGate = CompletableDeferred<Unit>()
        s.api.flightsGate = historyGate
        s.api.selectionSuccessGate = successGate
        launch { s.controller.start() }
        runCurrent()
        val saved = flight("direct").copy(status = "COMPLETED")
        s.api.selectedFlight = saved
        s.controller.addFlight(saved.flight.toOption(strings))
        runCurrent()
        assertTrue("selectFlight" in s.api.calls)
        assertEquals(0L, s.controller.mappaHistoryRevision.value, "The committed response is still held")
        historyGate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("direct"), s.controller.state.value.savedFlights.map { it.id })
        assertEquals(0L, s.controller.mappaHistoryRevision.value, "Startup publication is still baseline")
        successGate.complete(Unit)
        advanceUntilIdle()
        assertEquals(1L, s.controller.mappaHistoryRevision.value, "The later certified success cannot vanish into the baseline")
    }

    @Test
    fun `late committed correction response still invalidates after startup published the changed row`() = runTest {
        val storage = MapStorage()
        val cache = OfflineReadCache(storage, "acct-a")
        val planned = flight("planned")
        cache.save(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()), listOf(planned))
        cache.save(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer()), emptyList())
        val s = setup(storage = storage)
        s.api.flights = listOf(planned)
        val historyGate = CompletableDeferred<Unit>()
        val successGate = CompletableDeferred<Unit>()
        s.api.flightsGate = historyGate
        s.api.correctionSuccessGate = successGate
        launch { s.controller.start() }
        runCurrent()
        s.controller.cancelFlight(s.controller.state.value.savedFlights.single())
        runCurrent()
        assertTrue("correctFlight" in s.api.calls)
        assertEquals(0L, s.controller.mappaHistoryRevision.value)
        historyGate.complete(Unit)
        advanceUntilIdle()
        assertEquals("CANCELLED", s.controller.state.value.savedFlights.single().status)
        assertEquals(0L, s.controller.mappaHistoryRevision.value, "Initial publication establishes baseline")
        successGate.complete(Unit)
        advanceUntilIdle()
        assertEquals(1L, s.controller.mappaHistoryRevision.value, "Committed response must invalidate despite identical reload")
    }

    @Test
    fun `external committed callback invalidates once and later distinct history edits are not suppressed`() = runTest {
        val s = setup()
        s.api.flights = listOf(flight("already-published").copy(rowVersion = 2))
        s.controller.start()
        advanceUntilIdle()
        assertEquals(0L, s.controller.mappaHistoryRevision.value)
        s.controller.launchLoadsAfterHistoryMutation(reloadsAfterFlightChange())
        assertEquals(1L, s.controller.mappaHistoryRevision.value)
        advanceUntilIdle()
        assertEquals(1L, s.controller.mappaHistoryRevision.value, "Identical follow-up does not bump")
        val gate = CompletableDeferred<Unit>()
        s.api.flightsGate = gate
        s.controller.launchLoadsAfterHistoryMutation(reloadsAfterFlightChange())
        runCurrent()
        assertEquals(2L, s.controller.mappaHistoryRevision.value)
        s.api.flights = s.api.flights + flight("distinct-concurrent-edit")
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(3L, s.controller.mappaHistoryRevision.value, "A distinct changed row discovered by the later read remains observable")
    }

    @Test
    fun `cold history is loading until both sources confirm empty`() = runTest {
        val s = setup()
        s.api.flightsGate = CompletableDeferred()
        launch { s.controller.loadMyFlights() }
        runCurrent()
        assertEquals(FlightHistoryAvailability.LOADING, s.controller.flightHistoryAvailability.value)
        assertTrue(!s.controller.flightHistoryAvailability.value.hasKnownTotal)
        s.api.flightsGate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(FlightHistoryAvailability.READY, s.controller.flightHistoryAvailability.value)
        assertTrue(s.controller.flightHistoryAvailability.value.hasKnownTotal)
        assertEquals(emptyList(), s.controller.state.value.savedFlights)
    }

    @Test
    fun `cold superseded history source leaves retryable state without exposing stale rows`() = runTest {
        val s = setup()
        s.api.flights = listOf(flight("old"))
        s.api.flightsGate = CompletableDeferred()
        val loading = launch { s.controller.loadMyFlights() }
        runCurrent()
        s.cache.beginPrivateRead(OfflineReadCache.KEY_FLIGHTS)
        s.api.flightsGate!!.complete(Unit)
        advanceUntilIdle()
        assertTrue(loading.isCompleted)
        assertEquals(FlightHistoryAvailability.UNAVAILABLE, s.controller.flightHistoryAvailability.value)
        assertTrue(s.controller.state.value.savedFlights.isEmpty())
        assertFalse(s.controller.briefingAccessAllowed.value)
        s.api.flights = listOf(flight("fresh"))
        s.controller.loadMyFlights()
        assertEquals(FlightHistoryAvailability.READY, s.controller.flightHistoryAvailability.value)
        assertEquals(listOf("fresh"), s.controller.state.value.savedFlights.map { it.id })
        s.controller.close()
    }

    @Test
    fun `fresh timed rows do not grant historical access before the relevant primary receipt in migrating storage`() = runTest {
        val gate = CompletableDeferred<Boolean>()
        val entered = CompletableDeferred<Unit>()
        val root = "tripventory.store.cache.acct-a.${OfflineReadCache.KEY_DATE_ONLY_FLIGHTS}."
        val primary = object : OfflineCacheStorage by MapStorage() {
            override suspend fun awaitPersistenceFor(keys: Set<String>): Boolean {
                if (keys.any { it.startsWith(root) }) {
                    assertTrue(keys.all { it.startsWith(root) })
                    assertTrue(keys.any { it.endsWith(".manifest") } && keys.any { it.endsWith(".c0") })
                    entered.complete(Unit)
                    return gate.await()
                }
                return true
            }
        }
        val events = mutableListOf<LocalWriteResult>()
        val s = setup(storage = MigratingStorage(primary, MapStorage()), onSave = { key, result ->
            if (key == OfflineReadCache.KEY_DATE_ONLY_FLIGHTS) events += result
        })
        s.api.flights = listOf(flight("timed"))
        s.api.dateOnlyFlights = listOf(briefingDateFixture().copy(id = "date"))
        val loading = launch { s.controller.loadMyFlights() }
        entered.await()
        assertFalse(loading.isCompleted)
        assertFalse(s.controller.flightHistoryAvailability.value.hasKnownTotal)
        assertEquals(FlightHistoryAvailability.LOADING, s.controller.flightHistoryAvailability.value)
        val onlineRows = s.controller.state.value.savedFlights
        assertEquals(listOf("timed"), onlineRows.map { it.id },
            "Only the independently authorized online timed row may precede the historical storage receipt")
        assertTrue(onlineRows.none { it.dateOnly })
        assertFalse(s.controller.briefingAccessAllowed.value)
        assertFalse(s.controller.flightHistoryExportGuard(onlineRows)())
        assertTrue(events.isEmpty(), "A visible online row does not acknowledge the primary historical write")
        gate.complete(true)
        advanceUntilIdle()
        assertTrue(loading.isCompleted)
        assertEquals(FlightHistoryAvailability.READY, s.controller.flightHistoryAvailability.value)
        assertEquals(setOf("timed", "date"), s.controller.state.value.savedFlights.map { it.id }.toSet())
        assertEquals(listOf<LocalWriteResult>(LocalWriteResult.Stored), events)
        assertEquals(DateOnlyReceiptStatus.None, s.cache.dateOnlyReceipt.value.status)
        s.controller.close()
    }

    @Test
    fun `a stalled historical GET settles to partial without fabricating a total or retrying`() = runTest {
        val s = setup()
        s.api.flights = listOf(flight("timed"))
        s.api.dateOnlyGate = CompletableDeferred()
        val load = launch { s.controller.loadMyFlights() }
        runCurrent()
        assertEquals(FlightHistoryAvailability.LOADING, s.controller.flightHistoryAvailability.value)
        assertEquals(listOf("timed"), s.controller.state.value.savedFlights.map { it.id })
        advanceTimeBy(FLIGHT_HISTORY_SOURCE_TIMEOUT_MS - 1); runCurrent()
        assertFalse(load.isCompleted)
        advanceTimeBy(1); runCurrent()
        assertTrue(load.isCompleted)
        assertEquals(FlightHistoryAvailability.PARTIAL, s.controller.flightHistoryAvailability.value)
        assertEquals(listOf("timed"), s.controller.state.value.savedFlights.map { it.id })
        assertFalse(s.controller.flightHistoryAvailability.value.hasKnownTotal)
        assertFalse(s.controller.flightHistoryExportGuard(s.controller.state.value.savedFlights)())
        assertEquals(listOf("myFlights"), s.api.calls)
        assertEquals(1, s.api.dateOnlyCalls)
        // Explicit retry reads both sources, including the genuinely empty date lane.
        s.api.dateOnlyGate!!.complete(Unit)
        s.controller.loadMyFlights()
        assertEquals(FlightHistoryAvailability.READY, s.controller.flightHistoryAvailability.value)
        assertEquals(listOf("timed"), s.controller.state.value.savedFlights.map { it.id })
        assertEquals(listOf("myFlights", "myFlights"), s.api.calls)
        assertEquals(2, s.api.dateOnlyCalls)
        s.controller.close()
    }

    @Test
    fun `noncooperative history body cannot block UI or cause another same-source GET`() = runTest {
        val s = setup()
        val late = CompletableDeferred<Unit>()
        s.api.flights = listOf(flight("timed"))
        s.api.dateOnlyFlights = listOf(briefingDateFixture().copy(id = "old"))
        s.api.dateOnlyNonCooperative = late
        try {
            val load = launch { s.controller.loadMyFlights() }
            runCurrent()
            assertEquals(FlightHistoryAvailability.LOADING, s.controller.flightHistoryAvailability.value)
            assertEquals(1, s.api.dateOnlyCalls)
            advanceTimeBy(FLIGHT_HISTORY_SOURCE_TIMEOUT_MS); runCurrent()
            assertTrue(load.isCompleted, "Foreground may not join a noncooperative transport callback")
            assertEquals(FlightHistoryAvailability.PARTIAL, s.controller.flightHistoryAvailability.value)
            assertEquals(listOf("timed"), s.controller.state.value.savedFlights.map { it.id })
            assertFalse(s.controller.flightHistoryExportGuard(s.controller.state.value.savedFlights)())

            s.controller.loadMyFlights()
            assertEquals(1, s.api.dateOnlyCalls, "Do not duplicate a still-retiring GET")
            late.complete(Unit); runCurrent()
            assertEquals(listOf("timed"), s.controller.state.value.savedFlights.map { it.id })
            assertFalse(s.controller.flightHistoryAvailability.value.hasKnownTotal)

            s.api.dateOnlyNonCooperative = null
            s.api.dateOnlyFlights = listOf(briefingDateFixture().copy(id = "fresh"))
            s.controller.loadMyFlights()
            assertEquals(2, s.api.dateOnlyCalls)
            assertEquals(FlightHistoryAvailability.READY, s.controller.flightHistoryAvailability.value)
            assertEquals(setOf("timed", "fresh"), s.controller.state.value.savedFlights.map { it.id }.toSet())
        } finally {
            late.complete(Unit)
            s.controller.close()
        }
    }

    @Test
    fun `closing a session retires its stalled history before a new session can load`() = runTest {
        val s = setup()
        val late = CompletableDeferred<Unit>()
        s.api.flights = listOf(flight("old-timed"))
        s.api.dateOnlyFlights = listOf(briefingDateFixture().copy(id = "old-date"))
        s.api.dateOnlyNonCooperative = late
        try {
            val old = launch { s.controller.loadMyFlights() }
            runCurrent()
            assertEquals(1, s.api.dateOnlyCalls)
            s.controller.close()
            runCurrent()
            assertTrue(old.isCompleted, "Closing a session releases the old foreground wait")

            s.api.dateOnlyNonCooperative = null
            s.api.flights = listOf(flight("new-timed"))
            s.api.dateOnlyFlights = listOf(briefingDateFixture().copy(id = "new-date"))
            s.controller.start()
            assertEquals(FlightHistoryAvailability.READY, s.controller.flightHistoryAvailability.value)
            assertEquals(setOf("new-timed", "new-date"), s.controller.state.value.savedFlights.map { it.id }.toSet())
            late.complete(Unit); runCurrent()
            assertEquals(setOf("new-timed", "new-date"), s.controller.state.value.savedFlights.map { it.id }.toSet())
        } finally {
            late.complete(Unit)
            s.controller.close()
        }
    }

    @Test
    fun `cancelled current history read releases loading without authorizing dated rows or total`() = runTest {
        val s = setup()
        s.api.flights = listOf(flight("timed"))
        s.api.dateOnlyFlights = listOf(briefingDateFixture().copy(id = "date"))
        s.api.dateOnlyGate = CompletableDeferred()
        val load = launch { s.controller.loadMyFlights() }
        runCurrent()
        assertEquals(FlightHistoryAvailability.LOADING, s.controller.flightHistoryAvailability.value)
        load.cancel(); runCurrent()
        assertTrue(load.isCancelled)
        assertEquals(FlightHistoryAvailability.PARTIAL, s.controller.flightHistoryAvailability.value)
        assertEquals(listOf("timed"), s.controller.state.value.savedFlights.map { it.id })
        assertFalse(s.controller.briefingAccessAllowed.value)
        assertFalse(s.controller.flightHistoryExportGuard(s.controller.state.value.savedFlights)())
        s.api.dateOnlyGate!!.complete(Unit)
        s.controller.loadMyFlights()
        assertEquals(FlightHistoryAvailability.READY, s.controller.flightHistoryAvailability.value)
        assertEquals(setOf("timed", "date"), s.controller.state.value.savedFlights.map { it.id }.toSet())
        s.controller.close()
    }

    @Test
    fun `stalled timed GET does not block the independent dated GET or invent an empty history`() = runTest {
        val s = setup()
        s.api.flightsGate = CompletableDeferred()
        s.api.dateOnlyFlights = listOf(briefingDateFixture().copy(id = "date"))
        val load = launch { s.controller.loadMyFlights() }
        runCurrent()
        advanceTimeBy(FLIGHT_HISTORY_SOURCE_TIMEOUT_MS); runCurrent()
        assertTrue(load.isCompleted)
        assertEquals(FlightHistoryAvailability.PARTIAL, s.controller.flightHistoryAvailability.value)
        assertEquals(listOf("date"), s.controller.state.value.savedFlights.map { it.id })
        assertFalse(s.controller.flightHistoryAvailability.value.hasKnownTotal)
        s.controller.close()
    }

    @Test
    fun `both failed history sources stay unknown and retry recovers`() = runTest {
        val s = setup()
        s.api.timedFailure = true
        s.api.dateOnlyFailure = true
        s.controller.loadMyFlights()
        assertEquals(FlightHistoryAvailability.UNAVAILABLE, s.controller.flightHistoryAvailability.value)
        assertTrue(!s.controller.flightHistoryAvailability.value.hasKnownTotal)
        assertEquals(0L, s.controller.mappaHistoryRevision.value)
        s.api.timedFailure = false
        s.api.dateOnlyFailure = false
        s.api.flights = listOf(flight("f1"))
        s.controller.loadMyFlights()
        assertEquals(FlightHistoryAvailability.READY, s.controller.flightHistoryAvailability.value)
        assertEquals(listOf("f1"), s.controller.state.value.savedFlights.map { it.id })
        assertEquals(1L, s.controller.mappaHistoryRevision.value, "A later successful history read is not startup hydration")
    }

    @Test
    fun `retry publishes changed timed history revision before the independent date source settles`() = runTest {
        val s = setup()
        s.api.timedFailure = true
        s.api.dateOnlyFailure = true
        s.controller.loadMyFlights()
        assertEquals(FlightHistoryAvailability.UNAVAILABLE, s.controller.flightHistoryAvailability.value)
        s.api.timedFailure = false
        s.api.dateOnlyFailure = false
        s.api.flights = listOf(flight("retry-timed"))
        val gate = CompletableDeferred<Unit>()
        s.api.dateOnlyGate = gate
        val retry = launch { s.controller.loadMyFlights() }
        runCurrent()
        assertEquals(listOf("retry-timed"), s.controller.state.value.savedFlights.map { it.id })
        assertEquals(1L, s.controller.mappaHistoryRevision.value)
        assertEquals(FlightHistoryAvailability.LOADING, s.controller.flightHistoryAvailability.value)
        gate.complete(Unit)
        retry.join()
        assertEquals(FlightHistoryAvailability.READY, s.controller.flightHistoryAvailability.value)
        assertEquals(1L, s.controller.mappaHistoryRevision.value, "Identical final publication must not invalidate again")
        s.controller.close()
    }

    @Test
    fun `one failed source exposes only partial history and never an exact total`() = runTest {
        val s = setup()
        s.api.timedFailure = true
        s.api.dateOnlyFlights = listOf(DateOnlyFlightDto(
            id = "date", flightNumber = null, originIata = "KRK", destinationIata = "FRA",
            departureDate = "2020-05-01", arrivalDate = "2020-05-01"
        ))
        s.controller.loadMyFlights()
        assertEquals(FlightHistoryAvailability.PARTIAL, s.controller.flightHistoryAvailability.value)
        assertTrue(!s.controller.flightHistoryAvailability.value.hasKnownTotal)
        assertEquals(listOf("date"), s.controller.state.value.savedFlights.map { it.id })
        s.api.timedFailure = false
        s.api.flights = listOf(flight("timed"))
        s.controller.loadMyFlights()
        assertEquals(FlightHistoryAvailability.READY, s.controller.flightHistoryAvailability.value)
        assertEquals(setOf("timed", "date"), s.controller.state.value.savedFlights.map { it.id }.toSet())
    }

    @Test
    fun `transient historical conflict recovers to exact total when empty history is returned`() = runTest {
        val s = setup()
        s.api.flights = listOf(flight("timed"))
        s.api.dateOnlyError = ApiCallException(409, "historical source temporarily unavailable")
        s.controller.loadMyFlights()
        assertEquals(FlightHistoryAvailability.PARTIAL, s.controller.flightHistoryAvailability.value)
        assertEquals(listOf("timed"), s.controller.state.value.savedFlights.map { it.id })
        assertFalse(s.controller.flightHistoryAvailability.value.hasKnownTotal)
        s.api.dateOnlyError = null
        s.api.dateOnlyFlights = emptyList()
        s.controller.loadMyFlights()
        assertEquals(FlightHistoryAvailability.READY, s.controller.flightHistoryAvailability.value)
        assertEquals(listOf("timed"), s.controller.state.value.savedFlights.map { it.id })
        assertTrue(s.controller.flightHistoryAvailability.value.hasKnownTotal)
    }

    @Test
    fun `changed historical month is not published before offline persistence drains`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val storage = object : OfflineCacheStorage by MapStorage() {
            override suspend fun awaitPersistence() { gate.await() }
        }
        val cache = OfflineReadCache(storage, "acct-a")
        val year = DateOnlyFlightDto(
            id = "date", timePrecision = "YEAR", originIata = "KRK", destinationIata = "FRA",
            departureSpanStart = "2024-01-01", departureSpanEnd = "2024-12-31",
        )
        val month = year.copy(
            timePrecision = "MONTH", departureSpanStart = "2024-03-01",
            departureSpanEnd = "2024-03-31", rowVersion = 1,
        )
        val serializer = ListSerializer(DateOnlyFlightDto.serializer())
        cache.save(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, serializer, listOf(year))
        val s = setup(storage = storage)
        s.api.dateOnlyFlights = listOf(month)
        launch { s.controller.loadMyFlights() }
        runCurrent()
        assertEquals("YEAR", s.controller.state.value.savedFlights.single().timePrecision)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals("MONTH", s.controller.state.value.savedFlights.single().timePrecision)
        assertEquals(listOf(month), cache.load(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, serializer))
    }

    @Test
    fun `historical generation receipt does not wait for unrelated queued writes`() = runTest {
        val relevant = CompletableDeferred<Unit>()
        val unrelated = CompletableDeferred<Unit>()
        val storage = object : OfflineCacheStorage by MapStorage() {
            override suspend fun awaitPersistence() { unrelated.await() }
            override suspend fun awaitPersistenceFor(keys: Set<String>): Boolean {
                assertTrue(keys.isNotEmpty() && keys.all {
                    it.startsWith("tripventory.store.cache.acct-a.flights_date_only.")
                }, keys.toString())
                assertTrue(keys.any { it.endsWith(".manifest") })
                assertTrue(keys.any { it.endsWith(".c0") })
                relevant.await()
                return true
            }
        }
        val s = setup(storage = storage)
        s.api.flights = listOf(flight("timed"))
        s.api.dateOnlyFlights = emptyList()
        val job = launch { s.controller.loadMyFlights() }
        runCurrent()
        assertFalse(s.controller.flightHistoryAvailability.value.hasKnownTotal)
        relevant.complete(Unit)
        runCurrent()
        assertTrue(job.isCompleted)
        assertEquals(FlightHistoryAvailability.READY, s.controller.flightHistoryAvailability.value)
        assertEquals(listOf("timed"), s.controller.state.value.savedFlights.map { it.id })
        assertFalse(unrelated.isCompleted)
        unrelated.complete(Unit)
        s.controller.close()
    }

    @Test
    fun `current authoritative flight history appears after a stalled ordinary storage receipt`() = runTest {
        var receiptStarted = CompletableDeferred<Unit>()
        var held = CompletableDeferred<Boolean>()
        var receiptKeys = emptySet<String>()
        val storage = object : OfflineCacheStorage by MapStorage() {
            override suspend fun awaitPersistenceFor(keys: Set<String>): Boolean {
                assertTrue(keys.all { it.startsWith("tripventory.store.cache.acct-a.flights_date_only.") })
                assertTrue(keys.any { it.endsWith(".manifest") } && keys.any { it.endsWith(".c0") })
                receiptKeys = keys
                receiptStarted.complete(Unit)
                return held.await()
            }
        }
        val events = mutableListOf<LocalWriteResult>()
        val s = setup(storage = storage, onSave = { key, result ->
            if (key == OfflineReadCache.KEY_DATE_ONLY_FLIGHTS) events += result
        })
        s.api.flights = listOf(flight("timed"))
        s.api.dateOnlyFlights = listOf(DateOnlyFlightDto(
            id = "date", flightNumber = null, originIata = "KRK", destinationIata = "FRA",
            departureDate = "2020-05-01", arrivalDate = "2020-05-01"
        ))
        val loading = launch { s.controller.loadMyFlights() }
        receiptStarted.await()
        assertFalse(s.controller.flightHistoryAvailability.value.hasKnownTotal)
        assertEquals(FlightHistoryAvailability.LOADING, s.controller.flightHistoryAvailability.value)
        assertEquals(listOf("timed"), s.controller.state.value.savedFlights.map { it.id },
            "A cold authorized online timed row is usable before the historical receipt")
        assertTrue(events.isEmpty(), "Visible online history is not an offline receipt")
        advanceTimeBy(1_999)
        runCurrent()
        assertFalse(loading.isCompleted)
        advanceTimeBy(1)
        runCurrent()
        assertTrue(loading.isCompleted)
        assertFalse(held.isCompleted, "Authoritative online rows are not proof that the held disk write completed")
        assertEquals(FlightHistoryAvailability.READY, s.controller.flightHistoryAvailability.value)
        assertEquals(setOf("timed", "date"), s.controller.state.value.savedFlights.map { it.id }.toSet())
        assertEquals(DateOnlyReceiptStatus.Pending, s.cache.dateOnlyReceipt.value.status)
        assertTrue(events.isEmpty())
        held.complete(true)
        runCurrent()
        assertEquals(DateOnlyReceiptStatus.None, s.cache.dateOnlyReceipt.value.status)
        assertEquals(listOf<LocalWriteResult>(LocalWriteResult.Stored), events)
        events.clear()
        val firstKeys = receiptKeys

        // Equal rows still produce new chunk/manifest keys; prove the new write, too.
        receiptStarted = CompletableDeferred()
        held = CompletableDeferred()
        val reload = launch { s.controller.loadMyFlights() }
        receiptStarted.await()
        assertTrue(firstKeys != receiptKeys)
        assertTrue(events.isEmpty())
        advanceTimeBy(2_000)
        runCurrent()
        assertTrue(reload.isCompleted)
        assertEquals(DateOnlyReceiptStatus.Pending, s.cache.dateOnlyReceipt.value.status)
        assertTrue(events.isEmpty())
        s.controller.start(offline = true)
        runCurrent()
        assertEquals(DateOnlyReceiptStatus.Unconfirmed, s.cache.dateOnlyReceipt.value.status)
        assertTrue(events.isEmpty())
        held.complete(true)
        runCurrent()
        assertEquals(DateOnlyReceiptStatus.Unconfirmed, s.cache.dateOnlyReceipt.value.status)
        assertTrue(events.isEmpty())
        s.controller.close()
    }

    @Test
    fun `noncooperative history receipt cannot hold online history or accumulate physical observers`() = runTest {
        val firstGate = CompletableDeferred<Boolean>()
        val skippedGate = CompletableDeferred<Boolean>()
        val latestGate = CompletableDeferred<Boolean>()
        var gate = firstGate
        var activeReceipts = 0
        var observations = 0
        val storage = object : OfflineCacheStorage by MapStorage() {
            override suspend fun awaitPersistenceFor(keys: Set<String>): Boolean {
                assertTrue(keys.all { it.startsWith("tripventory.store.cache.acct-a.flights_date_only.") })
                assertTrue(keys.any { it.endsWith(".manifest") } && keys.any { it.endsWith(".c0") })
                val observation = gate
                activeReceipts++
                observations++
                // A native callback can take arbitrarily long to unwind even
                // after its coroutine is cancelled. Do not simulate a success.
                return try { withContext(NonCancellable) { observation.await() } }
                finally { activeReceipts-- }
            }
        }
        val events = mutableListOf<LocalWriteResult>()
        val s = setup(storage = storage, onSave = { key, result ->
            if (key == OfflineReadCache.KEY_DATE_ONLY_FLIGHTS) events += result
        })
        try {
            s.api.flights = listOf(flight("old-timed"))
            s.api.dateOnlyFlights = listOf(briefingDateFixture().copy(id = "old-date"))
            val first = launch { s.controller.loadMyFlights() }
            runCurrent()
            assertEquals(1, activeReceipts)
            assertFalse(s.controller.flightHistoryAvailability.value.hasKnownTotal)
            assertEquals(listOf("old-timed"), s.controller.state.value.savedFlights.map { it.id })
            advanceTimeBy(1_999); runCurrent()
            assertFalse(first.isCompleted)
            advanceTimeBy(1); runCurrent()
            assertTrue(first.isCompleted, "The foreground must not join an uncooperative disk callback")
            assertEquals(FlightHistoryAvailability.READY, s.controller.flightHistoryAvailability.value)
            assertEquals(DateOnlyReceiptStatus.Pending, s.cache.dateOnlyReceipt.value.status)
            assertTrue(events.isEmpty())

            gate = skippedGate
            s.api.flights = listOf(flight("intermediate-timed"))
            s.api.dateOnlyFlights = listOf(briefingDateFixture().copy(id = "intermediate-date"))
            val second = launch { s.controller.loadMyFlights() }
            advanceTimeBy(2_000); runCurrent()
            assertTrue(second.isCompleted, "A queued receipt must not hold the next history load")
            assertEquals(1, activeReceipts)
            assertEquals(1, observations)
            assertTrue(events.isEmpty())

            gate = latestGate
            s.api.flights = listOf(flight("latest-timed"))
            s.api.dateOnlyFlights = listOf(briefingDateFixture().copy(id = "latest-date"))
            val latest = launch { s.controller.loadMyFlights() }
            advanceTimeBy(2_000); runCurrent()
            assertTrue(latest.isCompleted)
            assertEquals(setOf("latest-timed", "latest-date"), s.controller.state.value.savedFlights.map { it.id }.toSet())
            assertEquals(1, activeReceipts)
            assertEquals(1, observations)
            assertEquals(DateOnlyReceiptStatus.Pending, s.cache.dateOnlyReceipt.value.status)
            advanceTimeBy(2_000); runCurrent()
            assertEquals(DateOnlyReceiptStatus.Unconfirmed, s.cache.dateOnlyReceipt.value.status)
            assertTrue(events.isEmpty())

            firstGate.complete(true); runCurrent()
            // The cancelled first write cannot publish. The superseded queued
            // observer never runs; only the latest exact generation gets a turn.
            assertEquals(2, observations)
            assertEquals(1, activeReceipts)
            assertFalse(skippedGate.isCompleted)
            assertTrue(events.isEmpty())
            latestGate.complete(true); runCurrent()
            assertEquals(0, activeReceipts)
            assertEquals(DateOnlyReceiptStatus.None, s.cache.dateOnlyReceipt.value.status)
            assertEquals(listOf<LocalWriteResult>(LocalWriteResult.Stored), events)
            assertEquals(setOf("latest-timed", "latest-date"), s.controller.state.value.savedFlights.map { it.id }.toSet())
        } finally {
            s.controller.close()
            listOf(firstGate, skippedGate, latestGate).forEach { it.complete(true) }
            runCurrent()
        }
    }

    @Test
    fun `ordinary receipt callback failure settles without crashing the session or claiming storage`() = runTest {
        val immediateFailure = CompletableDeferred<Boolean>().apply {
            completeExceptionally(IllegalStateException("receipt callback failed"))
        }
        val lateFailure = CompletableDeferred<Boolean>()
        val recovered = CompletableDeferred<Boolean>()
        var gate = immediateFailure
        var observations = 0
        val storage = object : OfflineCacheStorage by MapStorage() {
            override suspend fun awaitPersistenceFor(keys: Set<String>): Boolean {
                observations++
                return gate.await()
            }
        }
        val events = mutableListOf<LocalWriteResult>()
        val s = setup(storage = storage, onSave = { key, result ->
            if (key == OfflineReadCache.KEY_DATE_ONLY_FLIGHTS) events += result
        })
        try {
            s.api.flights = listOf(flight("timed"))
            s.api.dateOnlyFlights = listOf(briefingDateFixture().copy(id = "date"))
            val first = launch { s.controller.loadMyFlights() }
            runCurrent()
            assertTrue(first.isCompleted)
            assertEquals(FlightHistoryAvailability.READY, s.controller.flightHistoryAvailability.value)
            assertEquals(DateOnlyReceiptStatus.Failed, s.cache.dateOnlyReceipt.value.status)
            assertEquals(1, observations)
            assertTrue(events.isEmpty())

            gate = lateFailure
            val second = launch { s.controller.loadMyFlights() }
            advanceTimeBy(2_000); runCurrent()
            assertTrue(second.isCompleted)
            assertEquals(DateOnlyReceiptStatus.Pending, s.cache.dateOnlyReceipt.value.status)
            lateFailure.completeExceptionally(IllegalStateException("late receipt callback failed"))
            runCurrent()
            assertEquals(DateOnlyReceiptStatus.Failed, s.cache.dateOnlyReceipt.value.status)
            assertEquals(2, observations)
            assertTrue(events.isEmpty())

            gate = recovered
            s.api.dateOnlyFlights = listOf(briefingDateFixture().copy(id = "new-date"))
            val third = launch { s.controller.loadMyFlights() }
            runCurrent()
            assertFalse(third.isCompleted)
            recovered.complete(true); runCurrent()
            assertTrue(third.isCompleted)
            assertEquals(FlightHistoryAvailability.READY, s.controller.flightHistoryAvailability.value)
            assertEquals(setOf("timed", "new-date"), s.controller.state.value.savedFlights.map { it.id }.toSet())
            assertEquals(DateOnlyReceiptStatus.None, s.cache.dateOnlyReceipt.value.status)
            assertEquals(3, observations, "Failures must not silently retry a platform observation")
            assertEquals(listOf<LocalWriteResult>(LocalWriteResult.Stored), events)
        } finally {
            s.controller.close()
            recovered.complete(false)
            runCurrent()
        }
    }

    @Test
    fun `a stalled history receipt retires on refresh and confirms only the latest generation`() = runTest {
        var activeReceipts = 0
        val receiptStarted = CompletableDeferred<Unit>()
        val held = CompletableDeferred<Boolean>()
        val storage = object : OfflineCacheStorage by MapStorage() {
            override suspend fun awaitPersistenceFor(keys: Set<String>): Boolean {
                assertTrue(keys.all { it.startsWith("tripventory.store.cache.acct-a.flights_date_only.") })
                assertTrue(keys.any { it.endsWith(".manifest") } && keys.any { it.endsWith(".c0") })
                receiptStarted.complete(Unit)
                activeReceipts++
                return try { held.await() } finally { activeReceipts-- }
            }
        }
        val events = mutableListOf<LocalWriteResult>()
        val s = setup(storage = storage, onSave = { key, result ->
            if (key == OfflineReadCache.KEY_DATE_ONLY_FLIGHTS) events += result
        })
        s.api.flights = listOf(flight("timed"))
        s.api.dateOnlyFlights = listOf(DateOnlyFlightDto(
            id = "date", flightNumber = null, originIata = "KRK", destinationIata = "FRA",
            departureDate = "2020-05-01", arrivalDate = "2020-05-01"
        ))
        val loading = launch { s.controller.loadMyFlights() }
        receiptStarted.await()
        assertFalse(s.controller.flightHistoryAvailability.value.hasKnownTotal)
        assertEquals(FlightHistoryAvailability.LOADING, s.controller.flightHistoryAvailability.value)
        assertEquals(listOf("timed"), s.controller.state.value.savedFlights.map { it.id },
            "A cold authorized online timed row is usable before the historical receipt")
        assertTrue(events.isEmpty(), "Visible online history is not an offline receipt")
        advanceTimeBy(1_999)
        runCurrent()
        assertFalse(loading.isCompleted)
        advanceTimeBy(1)
        runCurrent()
        assertTrue(loading.isCompleted)
        assertFalse(held.isCompleted, "Authoritative online rows are not proof that the held disk write completed")
        assertEquals(FlightHistoryAvailability.READY, s.controller.flightHistoryAvailability.value)
        assertEquals(setOf("timed", "date"), s.controller.state.value.savedFlights.map { it.id }.toSet())
        assertEquals(DateOnlyReceiptStatus.Pending, s.cache.dateOnlyReceipt.value.status)
        assertTrue(events.isEmpty())
        events.clear()
        val refresh = launch { s.controller.loadMyFlights() }
        runCurrent()
        assertTrue(events.isEmpty(), "Re-enqueuing the same rows cannot clear the warning")
        advanceTimeBy(2_000)
        runCurrent()
        assertTrue(refresh.isCompleted)
        advanceTimeBy(16_000)
        runCurrent()
        assertEquals(1, activeReceipts, "Only the latest generation may remain under observation")
        assertEquals(DateOnlyReceiptStatus.Unconfirmed, s.cache.dateOnlyReceipt.value.status)
        assertTrue(events.isEmpty())
        held.complete(true)
        runCurrent()
        assertEquals(DateOnlyReceiptStatus.None, s.cache.dateOnlyReceipt.value.status)
        assertEquals(listOf<LocalWriteResult>(LocalWriteResult.Stored), events)
        assertEquals(0, activeReceipts)
        s.controller.close()
    }

    @Test
    fun `definitively denied flight history stays hidden through offline restart until fresh authorization`() = runTest {
        val storage = MapStorage()
        val cache = OfflineReadCache(storage, "acct-a")
        val date = DateOnlyFlightDto(
            id = "date", flightNumber = null, originIata = "KRK", destinationIata = "FRA",
            departureDate = "2020-05-01", arrivalDate = "2020-05-01",
        )
        cache.save(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()), listOf(flight("cached")))
        cache.save(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer()), listOf(date))
        val s = setup(storage = storage)
        s.api.timedError = ApiCallException(403, "")
        s.api.dateOnlyFailure = true
        s.controller.loadMyFlights()
        assertEquals(FlightHistoryAvailability.PARTIAL, s.controller.flightHistoryAvailability.value)
        assertEquals(listOf("date"), s.controller.state.value.savedFlights.map { it.id })

        val restarted = setup(storage = storage)
        restarted.api.timedFailure = true
        restarted.api.dateOnlyFailure = true
        restarted.controller.loadMyFlights()
        assertEquals(FlightHistoryAvailability.PARTIAL, restarted.controller.flightHistoryAvailability.value)
        assertEquals(listOf("date"), restarted.controller.state.value.savedFlights.map { it.id })

        restarted.api.timedFailure = false
        restarted.api.dateOnlyFailure = false
        restarted.api.flights = listOf(flight("fresh"))
        restarted.api.dateOnlyFlights = listOf(date)
        restarted.controller.loadMyFlights()
        assertEquals(FlightHistoryAvailability.READY, restarted.controller.flightHistoryAvailability.value)
        assertEquals(setOf("fresh", "date"), restarted.controller.state.value.savedFlights.map { it.id }.toSet())
    }

    private fun briefingDateFixture() = DateOnlyFlightDto(
        id = "date", originIata = "KRK", destinationIata = "FRA",
        departureDate = "2020-05-01", arrivalDate = "2020-05-01",
    )

    private suspend fun warmBriefing(s: Setup) {
        s.api.flights = listOf(flight("timed"))
        s.api.dateOnlyFlights = listOf(briefingDateFixture())
        s.controller.refreshPendingMutations()
        s.controller.loadMyFlights()
        assertTrue(s.controller.briefingAccessAllowed.value)
        assertTrue(s.controller.canReadFlightBriefing("timed"))
    }

    @Test
    fun `either authoritative flight source denial closes a previously open briefing until dual success`() = runTest {
        for (denyDates in listOf(false, true)) {
            for (status in listOf(401, 403)) {
                val storage = MapStorage()
                val s = setup(storage = storage)
                warmBriefing(s)
                val rows = s.controller.state.value.savedFlights
                val oldExport = s.controller.flightHistoryExportGuard(rows)
                assertTrue(oldExport())
                if (denyDates) s.api.dateOnlyError = ApiCallException(status, "denied")
                else s.api.timedError = ApiCallException(status, "denied")
                s.controller.loadMyFlights()

                val deniedKey = if (denyDates) OfflineReadCache.KEY_DATE_ONLY_FLIGHTS else OfflineReadCache.KEY_FLIGHTS
                val remaining = if (denyDates) "timed" else "date"
                val persisted = OfflineReadCache(storage, "acct-a")
                assertTrue(persisted.privateReadDenied(deniedKey))
                assertTrue(briefingHistoryWasDenied(persisted))
                assertFalse(s.controller.briefingAccessAllowed.value)
                assertFalse(s.controller.canReadFlightBriefing("timed"))
                assertEquals(listOf(remaining), s.controller.state.value.savedFlights.map { it.id })
                assertEquals(FlightHistoryAvailability.PARTIAL, s.controller.flightHistoryAvailability.value)
                assertFalse(oldExport())
                assertFalse(s.controller.flightHistoryExportGuard(s.controller.state.value.savedFlights)())

                s.api.timedError = null
                s.api.dateOnlyError = null
                s.api.timedFailure = !denyDates
                s.api.dateOnlyFailure = denyDates
                s.controller.loadMyFlights()
                assertFalse(s.controller.briefingAccessAllowed.value)
                assertFalse(oldExport())
                assertFalse(s.controller.flightHistoryExportGuard(s.controller.state.value.savedFlights)())

                s.api.timedFailure = false
                s.api.dateOnlyFailure = false
                s.controller.loadMyFlights()
                assertTrue(s.controller.briefingAccessAllowed.value)
                assertFalse(briefingHistoryWasDenied(OfflineReadCache(storage, "acct-a")))
                assertEquals(FlightHistoryAvailability.READY, s.controller.flightHistoryAvailability.value)
                assertFalse(oldExport(), "same recovered rows cannot revive a previous export click")
                val freshExport = s.controller.flightHistoryExportGuard(s.controller.state.value.savedFlights)
                assertTrue(freshExport())
                s.controller.close()
                assertFalse(freshExport(), "a closed account session cannot hand off a file")
            }
        }
    }

    @Test
    fun `durable source marker alone survives restart and requires both current responses`() = runTest {
        val storage = MapStorage()
        val s = setup(storage = storage)
        warmBriefing(s)
        s.api.dateOnlyError = ApiCallException(403, "denied")
        s.controller.loadMyFlights()
        s.controller.close()
        // Simulate the independent compatibility marker being unavailable but the durable gate surviving.
        val persisted = OfflineReadCache(storage, "acct-a")
        persisted.remove(OfflineReadCache.KEY_FLIGHT_BRIEFING_DENIED)
        assertTrue(persisted.privateReadDenied(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS))
        assertTrue(persisted.privateReadDenied(FLIGHT_BRIEFING_HISTORY_SCOPE))

        val restarted = setup(storage = storage)
        restarted.controller.refreshPendingMutations()
        restarted.api.timedFailure = true
        restarted.api.dateOnlyFailure = true
        restarted.controller.loadMyFlights()
        assertFalse(restarted.controller.briefingAccessAllowed.value)
        assertEquals(listOf("timed"), restarted.controller.state.value.savedFlights.map { it.id })

        restarted.api.dateOnlyFailure = false
        restarted.api.dateOnlyFlights = listOf(briefingDateFixture())
        restarted.controller.loadMyFlights()
        assertFalse(restarted.controller.briefingAccessAllowed.value)
        restarted.controller.close()
        val partiallyGranted = OfflineReadCache(storage, "acct-a")
        assertFalse(partiallyGranted.privateReadDenied(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS))
        assertTrue(partiallyGranted.privateReadDenied(FLIGHT_BRIEFING_HISTORY_SCOPE))
        partiallyGranted.remove(OfflineReadCache.KEY_FLIGHT_BRIEFING_DENIED)

        val secondRestart = setup(storage = storage)
        secondRestart.controller.refreshPendingMutations()
        secondRestart.api.timedFailure = true
        secondRestart.api.dateOnlyFailure = true
        secondRestart.controller.loadMyFlights()
        assertFalse(secondRestart.controller.briefingAccessAllowed.value)
        secondRestart.api.timedFailure = false
        secondRestart.api.dateOnlyFailure = false
        secondRestart.api.flights = listOf(flight("timed"))
        secondRestart.api.dateOnlyFlights = listOf(briefingDateFixture())
        secondRestart.controller.loadMyFlights()
        assertTrue(secondRestart.controller.briefingAccessAllowed.value)
        assertFalse(OfflineReadCache(storage, "acct-a").privateReadDenied(FLIGHT_BRIEFING_HISTORY_SCOPE))
        secondRestart.controller.close()
    }

    @Test
    fun `legacy source-only denial gets a durable pair before partial recovery`() = runTest {
        val storage = MapStorage()
        val old = OfflineReadCache(storage, "acct-a")
        old.save(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()), listOf(flight("timed")))
        val key = OfflineReadCache.KEY_DATE_ONLY_FLIGHTS
        assertTrue(old.resolvePrivateRead(key, old.beginPrivateRead(key), false, listOf(key)))
        assertFalse(old.privateReadDenied(FLIGHT_BRIEFING_HISTORY_SCOPE))
        val s = setup(storage = storage)
        s.controller.refreshPendingMutations()
        s.api.timedFailure = true
        s.api.dateOnlyFlights = listOf(briefingDateFixture())
        s.controller.loadMyFlights()
        assertFalse(s.controller.briefingAccessAllowed.value)
        val migrated = OfflineReadCache(storage, "acct-a")
        assertFalse(migrated.privateReadDenied(key))
        assertTrue(migrated.privateReadDenied(FLIGHT_BRIEFING_HISTORY_SCOPE))
        s.controller.close()
    }

    @Test
    fun `dual denial preserves all three durable scopes and no private history rows`() = runTest {
        val storage = MapStorage()
        val s = setup(storage = storage)
        warmBriefing(s)
        s.api.timedError = ApiCallException(401, "denied")
        s.api.dateOnlyError = ApiCallException(403, "denied")
        s.controller.loadMyFlights()
        assertFalse(s.controller.briefingAccessAllowed.value)
        assertTrue(s.controller.state.value.savedFlights.isEmpty())
        assertEquals(FlightHistoryAvailability.UNAVAILABLE, s.controller.flightHistoryAvailability.value)
        val persisted = OfflineReadCache(storage, "acct-a")
        assertTrue(persisted.privateReadDenied(OfflineReadCache.KEY_FLIGHTS))
        assertTrue(persisted.privateReadDenied(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS))
        assertTrue(persisted.privateReadDenied(FLIGHT_BRIEFING_HISTORY_SCOPE))
        s.controller.close()
    }

    @Test
    fun `both successful responses cannot open briefing if durable pair grant fails`() = runTest {
        val delegate = MapStorage()
        var refusePairGrant = false
        var rejected = 0
        val storage = object : OfflineCacheStorage by delegate {
            override fun putString(key: String, value: String) {
                if (refusePairGrant && key.startsWith("tripventory.store.cache.acct-a.private_read_denials.") && value == "[]") {
                    rejected++
                    error("synthetic denial-marker storage refusal")
                }
                delegate.putString(key,value)
            }
        }
        val s = setup(storage = storage)
        warmBriefing(s)
        s.api.dateOnlyError = ApiCallException(403, "denied")
        s.controller.loadMyFlights()
        refusePairGrant = true
        s.api.dateOnlyError = null
        s.controller.loadMyFlights()
        assertTrue(rejected > 0)
        assertFalse(s.controller.briefingAccessAllowed.value)
        assertFalse(s.controller.canReadFlightBriefing("timed"))
        val persisted = OfflineReadCache(storage, "acct-a")
        assertFalse(persisted.privateReadDenied(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS))
        assertTrue(persisted.privateReadDenied(FLIGHT_BRIEFING_HISTORY_SCOPE))
        assertEquals(FlightHistoryAvailability.READY, s.controller.flightHistoryAvailability.value)

        refusePairGrant = false
        s.controller.loadMyFlights()
        assertTrue(s.controller.briefingAccessAllowed.value)
        assertFalse(briefingHistoryWasDenied(OfflineReadCache(storage, "acct-a")))
        s.controller.close()
    }

    @Test
    fun `date denial hides existing briefing and rows before persistence suspends and cancellation`() = runTest {
        val gate = CompletableDeferred<Unit>()
        var hold = false
        val storage = object : OfflineCacheStorage by MapStorage() {
            override suspend fun awaitPersistence() { if (hold) gate.await() }
        }
        val s = setup(storage = storage)
        warmBriefing(s)
        hold = true
        s.api.dateOnlyError = ApiCallException(403, "denied")
        val job = launch { s.controller.loadMyFlights() }
        runCurrent()
        assertFalse(s.controller.briefingAccessAllowed.value)
        assertFalse(s.controller.canReadFlightBriefing("timed"))
        assertEquals(listOf("timed"), s.controller.state.value.savedFlights.map { it.id })
        assertFalse(s.controller.flightHistoryAvailability.value.hasKnownTotal)
        assertTrue(briefingHistoryWasDenied(OfflineReadCache(storage, "acct-a")))
        job.cancel()
        gate.complete(Unit)
        advanceUntilIdle()
        assertFalse(s.controller.briefingAccessAllowed.value)
        s.controller.close()
    }

    @Test
    fun `timed denial closes briefing and known total before independent date source returns`() = runTest {
        val s = setup()
        warmBriefing(s)
        val revisionBeforeDenial = s.controller.mappaHistoryRevision.value
        s.api.timedError = ApiCallException(403, "denied")
        s.api.dateOnlyGate = CompletableDeferred()
        val job = launch { s.controller.loadMyFlights() }
        runCurrent()
        assertFalse(s.controller.briefingAccessAllowed.value)
        assertEquals(listOf("date"), s.controller.state.value.savedFlights.map { it.id })
        assertFalse(s.controller.flightHistoryAvailability.value.hasKnownTotal)
        assertEquals(revisionBeforeDenial + 1L, s.controller.mappaHistoryRevision.value)
        job.cancel()
        advanceUntilIdle()
        s.controller.close()
    }

    private class RefusingHistoryStorage(private val backing: MapStorage = MapStorage()) : OfflineCacheStorage by backing {
        var refuseRemove = false
        var refusedWrites = emptySet<String>()
        var failedWrites = 0
        var failedRemovals = 0

        private fun belongs(key: String, domain: String): Boolean =
            key.startsWith("tripventory.store.cache.acct-a.$domain.") || key == "tripventory.cache.acct-a.$domain"

        override fun putString(key: String, value: String) {
            if (refusedWrites.any { belongs(key,it) }) {
                failedWrites++
                error("synthetic private payload write refusal")
            }
            backing.putString(key,value)
        }

        override fun remove(key: String) {
            if (refuseRemove && listOf(OfflineReadCache.KEY_FLIGHTS, OfflineReadCache.KEY_DATE_ONLY_FLIGHTS,
                    OfflineReadCache.KEY_FLIGHT_BRIEFINGS).any { belongs(key,it) }) {
                failedRemovals++
                error("synthetic private payload removal refusal")
            }
            backing.remove(key)
        }

        fun loseManifest(domain: String) {
            backing.remove("tripventory.store.cache.acct-a.$domain.manifest")
        }
    }

    @Test
    fun `refused durable recovery leaves retryable history instead of an endless spinner`() = runTest {
        val storage = RefusingHistoryStorage()
        val s = setup(storage = storage)
        s.api.timedError = ApiCallException(403, "denied")
        s.api.dateOnlyError = ApiCallException(403, "denied")
        s.controller.loadMyFlights()
        assertEquals(FlightHistoryAvailability.UNAVAILABLE, s.controller.flightHistoryAvailability.value)
        assertTrue(s.controller.state.value.savedFlights.isEmpty())

        s.api.timedError = null
        s.api.dateOnlyError = null
        s.api.flights = listOf(flight("fresh"))
        s.api.dateOnlyFlights = listOf(briefingDateFixture())
        storage.refusedWrites = setOf(OfflineReadCache.KEY_FLIGHTS)
        s.controller.loadMyFlights()
        assertTrue(storage.failedWrites > 0)
        assertEquals(FlightHistoryAvailability.UNAVAILABLE, s.controller.flightHistoryAvailability.value)
        assertTrue(s.controller.state.value.savedFlights.isEmpty())
        assertFalse(s.controller.briefingAccessAllowed.value)
        assertTrue(s.cache.privateReadDenied(OfflineReadCache.KEY_FLIGHTS))

        storage.refusedWrites = emptySet()
        s.controller.loadMyFlights()
        assertEquals(FlightHistoryAvailability.READY, s.controller.flightHistoryAvailability.value)
        assertEquals(setOf("fresh", "date"), s.controller.state.value.savedFlights.map { it.id }.toSet())
        s.controller.close()
    }

    private fun staleBriefing() = FlightPotentialBriefingDto(
        loadedAt = "2026-12-24T12:00:00Z",
        distanceKilometers = FlightPotentialBriefingValueDto("KNOWN", 10_000.0),
        distanceEarthSharePercent = FlightPotentialBriefingValueDto("KNOWN", 25.0),
        scheduledDurationMinutes = FlightPotentialBriefingValueDto("KNOWN", 720L),
        clockChangeMinutes = FlightPotentialBriefingValueDto("KNOWN", 0L),
        crossesEquator = FlightPotentialBriefingValueDto("KNOWN", true),
        crossesDateLine = FlightPotentialBriefingValueDto("KNOWN", false),
        destinationRarityTier = FlightPotentialBriefingValueDto("KNOWN", "EPIC"),
        destinationAnnualPassengers = FlightPotentialBriefingValueDto("NOT_APPLICABLE"),
        destinationSpecialApproach = FlightPotentialBriefingValueDto("NOT_APPLICABLE"),
        firstAircraftType = FlightPotentialBriefingValueDto("KNOWN", true),
        firstCountry = FlightPotentialBriefingValueDto("KNOWN", true),
        firstAirport = FlightPotentialBriefingValueDto("KNOWN", true),
    )

    @Test
    fun `durable recovery cannot expose stale history or same-version briefing after failed deletion and writes`() = runTest {
        val primary = RefusingHistoryStorage()
        val legacy = RefusingHistoryStorage()
        val storage = MigratingStorage(primary,legacy)
        val s = setup(storage = storage)
        warmBriefing(s)
        val timed = flight("timed")
        val dateKey = OfflineReadCache.KEY_DATE_ONLY_FLIGHTS
        val briefingKey = OfflineReadCache.KEY_FLIGHT_BRIEFINGS
        val dateSerializer = ListSerializer(DateOnlyFlightDto.serializer())
        val briefingSerializer = ListSerializer(CachedFlightBriefing.serializer())
        val cachedBriefings = listOf(CachedFlightBriefing(timed.id,timed.rowVersion,staleBriefing()))
        val oldDate = listOf(briefingDateFixture().copy(id = "old-date"))
        val freshDate = listOf(briefingDateFixture().copy(id = "new-date"))
        val prior = OfflineReadCache(legacy, "acct-a")
        assertEquals(LocalWriteResult.Stored,prior.save(dateKey,dateSerializer,oldDate))
        assertEquals(LocalWriteResult.Stored,prior.save(briefingKey,briefingSerializer,cachedBriefings))
        legacy.putString("tripventory.cache.acct-a.$dateKey",Json.encodeToString(dateSerializer,oldDate))
        legacy.putString("tripventory.cache.acct-a.$briefingKey",Json.encodeToString(briefingSerializer,cachedBriefings))
        val primaryBefore = OfflineReadCache(primary,"acct-a")
        assertEquals(LocalWriteResult.Stored,primaryBefore.save(briefingKey,briefingSerializer,cachedBriefings))
        assertNotNull(cachedFlightBriefing(OfflineReadCache(storage,"acct-a"),timed.toSavedOption()))

        primary.refuseRemove = true
        legacy.refuseRemove = true
        s.api.dateOnlyError = ApiCallException(403,"denied")
        s.controller.loadMyFlights()
        assertTrue(primary.failedRemovals > 0)
        assertFalse(s.controller.briefingAccessAllowed.value)
        assertTrue(OfflineReadCache(storage,"acct-a").privateReadDenied(dateKey))

        primary.refusedWrites = setOf(dateKey)
        s.api.dateOnlyError = null
        s.api.dateOnlyFlights = freshDate
        s.controller.loadMyFlights()
        assertTrue(primary.failedWrites > 0)
        assertTrue(OfflineReadCache(storage,"acct-a").privateReadDenied(dateKey))
        assertFalse(s.controller.briefingAccessAllowed.value)
        s.controller.close()

        val firstRestart = setup(storage = storage)
        firstRestart.controller.refreshPendingMutations()
        firstRestart.api.timedFailure = true
        firstRestart.api.dateOnlyFailure = true
        firstRestart.controller.loadMyFlights()
        assertFalse(firstRestart.controller.briefingAccessAllowed.value)
        assertEquals(listOf("timed"),firstRestart.controller.state.value.savedFlights.map { it.id })

        primary.refusedWrites = setOf(briefingKey)
        firstRestart.api.timedFailure = false
        firstRestart.api.dateOnlyFailure = false
        firstRestart.api.flights = listOf(timed)
        firstRestart.api.dateOnlyFlights = freshDate
        val before = primary.failedWrites
        firstRestart.controller.loadMyFlights()
        assertTrue(primary.failedWrites > before)
        val partlyGranted = OfflineReadCache(storage,"acct-a")
        assertFalse(partlyGranted.privateReadDenied(dateKey))
        assertTrue(partlyGranted.privateReadDenied(FLIGHT_BRIEFING_HISTORY_SCOPE))
        assertEquals(freshDate,partlyGranted.load(dateKey,dateSerializer))
        assertNull(cachedFlightBriefing(partlyGranted,timed.toSavedOption()))
        assertFalse(firstRestart.controller.briefingAccessAllowed.value)
        firstRestart.controller.close()

        val secondRestart = setup(storage = storage)
        secondRestart.controller.refreshPendingMutations()
        secondRestart.api.timedFailure = true
        secondRestart.api.dateOnlyFailure = true
        secondRestart.controller.loadMyFlights()
        assertFalse(secondRestart.controller.briefingAccessAllowed.value)
        assertEquals(setOf("timed","new-date"),secondRestart.controller.state.value.savedFlights.map { it.id }.toSet())

        primary.refusedWrites = emptySet()
        secondRestart.api.timedFailure = false
        secondRestart.api.dateOnlyFailure = false
        secondRestart.api.flights = listOf(timed)
        secondRestart.api.dateOnlyFlights = freshDate
        secondRestart.controller.loadMyFlights()
        assertTrue(secondRestart.controller.briefingAccessAllowed.value)
        assertNull(cachedFlightBriefing(OfflineReadCache(storage,"acct-a"),timed.toSavedOption()))
        secondRestart.controller.close()

        // Loss of the new primary manifest must not revive either old Settings representation.
        primary.loseManifest(dateKey)
        primary.loseManifest(briefingKey)
        val fallback = OfflineReadCache(storage,"acct-a")
        assertNull(fallback.load(dateKey,dateSerializer))
        assertNull(cachedFlightBriefing(fallback,timed.toSavedOption()))
        assertEquals("null",legacy.getStringOrNull("tripventory.cache.acct-a.$dateKey"))
        assertEquals("[]",legacy.getStringOrNull("tripventory.cache.acct-a.$briefingKey"))
    }

    @Test
    fun `closed session immediately loses previously authorized briefing access`() = runTest {
        val s = setup()
        warmBriefing(s)
        s.controller.close()
        assertFalse(s.controller.briefingAccessAllowed.value)
        assertFalse(s.controller.canReadFlightBriefing("timed"))
    }

    @Test
    fun `other client errors retain an already authorized briefing and both cache sources`() = runTest {
        val storage = MapStorage()
        val s = setup(storage = storage)
        warmBriefing(s)
        for (status in listOf(400, 404, 409, 422)) {
            s.api.timedError = ApiCallException(status, "non-authoritative")
            s.api.dateOnlyError = ApiCallException(status, "non-authoritative")
            s.controller.loadMyFlights()
            val cached = OfflineReadCache(storage, "acct-a")
            assertFalse(briefingHistoryWasDenied(cached))
            assertTrue(s.controller.briefingAccessAllowed.value)
            assertEquals(setOf("timed", "date"), s.controller.state.value.savedFlights.map { it.id }.toSet())
        }
        s.controller.close()
    }

    @Test
    fun `failed refresh keeps both cached sources and marks them cached`() = runTest {
        val storage = MapStorage()
        val cache = OfflineReadCache(storage, "acct-a")
        cache.save(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()), listOf(flight("cached")))
        cache.save(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer()), emptyList())
        val s = setup(storage = storage)
        assertEquals(FlightHistoryAvailability.CACHED, s.controller.flightHistoryAvailability.value)
        s.api.timedFailure = true
        s.api.dateOnlyFailure = true
        s.controller.loadMyFlights()
        assertEquals(FlightHistoryAvailability.CACHED, s.controller.flightHistoryAvailability.value)
        assertEquals(listOf("cached"), s.controller.state.value.savedFlights.map { it.id })
    }

    @Test
    fun `non-auth errors on flight history do not persist denial or revoke briefings`() = runTest {
        val storage = MapStorage()
        val cache = OfflineReadCache(storage, "acct-a")
        cache.save(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()), listOf(flight("cached")))
        cache.save(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer()), emptyList())
        val s = setup(storage = storage)
        s.api.timedError = kotlinx.serialization.SerializationException("corrupt")
        s.api.dateOnlyError = ApiCallException(404, "")
        s.controller.loadMyFlights()
        val afterNonAuth = OfflineReadCache(storage, "acct-a")
        assertFalse(afterNonAuth.privateReadDenied(OfflineReadCache.KEY_FLIGHTS))
        assertFalse(afterNonAuth.privateReadDenied(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS))
        assertFalse(briefingHistoryWasDenied(afterNonAuth))
        assertEquals(listOf("cached"), s.controller.state.value.savedFlights.map { it.id })
    }

    @Test
    fun `year override 403 does not deny or wipe all-time dashboard and statistics cache`() = runTest {
        val storage = MapStorage()
        val cache = OfflineReadCache(storage, "acct-a")
        val summary = DashboardSummaryDto(
            referenceYear = 2026, timeZoneId = "UTC", totalFlights = 1, completedFlights = 1,
            plannedFlights = 0, unconfirmedFlights = 0, cancelledFlights = 0,
            airDistanceThisYearKm = 100.0, airDistanceAllTimeKm = 100.0,
            flightsMissingDistanceThisYear = 0, flightsMissingDistance = 0, partialAirDistance = false,
            visitedPlaces = 1, visitedCountries = 1, totalRoadTrips = 0, completedRoadTrips = 0,
            activeRecordings = 0, gpsRecordedRoadDistanceKm = 0.0
        )
        cache.save(OfflineReadCache.KEY_DASHBOARD_SUMMARY, DashboardSummaryDto.serializer(), summary)
        val period = io.tripventory.shared.api.FlightPeriodStatisticsDto(
            completedFlightCount = 1, completedOnScheduledRouteCount = 1, divertedFlightCount = 0,
            plannedFlightCount = 0, unconfirmedFlightCount = 0, cancelledFlightCount = 0,
            flownDistanceKm = 100.0, plannedDistanceKm = 0.0, unconfirmedDistanceKm = 0.0,
            flownSegmentsWithDistance = 1, flownSegmentsMissingCoordinates = 0,
            plannedSegmentsWithDistance = 0, plannedSegmentsMissingCoordinates = 0,
            unconfirmedSegmentsWithDistance = 0, unconfirmedSegmentsMissingCoordinates = 0,
            partialFlownDistance = false
        )
        val stats = FlightStatisticsDto(
            referenceYear = 2026, timeZoneId = "UTC", currentYear = period, allTime = period,
            methodology = io.tripventory.shared.api.FlightDistanceMethodologyDto(
                methodCode = "GREAT_CIRCLE", earthRadiusKm = 6371.0, unit = "km",
                actualFlownGpsDistance = false, coordinateSource = "AIRPORT",
                yearAttributionPolicy = "DEPARTURE_LOCAL", divertedRoutePolicy = "ACTUAL"
            )
        )
        cache.save(OfflineReadCache.KEY_FLIGHT_STATISTICS, FlightStatisticsDto.serializer(), stats)
        val s = setup(storage = storage)
        s.api.dashboardError = ApiCallException(403, "")
        s.api.statsError = ApiCallException(403, "")
        s.controller.loadDashboardSummary(yearOverride = 2024)
        s.controller.loadFlightStatistics(yearOverride = 2024)
        val afterYearOverride = OfflineReadCache(storage, "acct-a")
        assertFalse(afterYearOverride.privateReadDenied(OfflineReadCache.KEY_DASHBOARD_SUMMARY))
        assertFalse(afterYearOverride.privateReadDenied(OfflineReadCache.KEY_FLIGHT_STATISTICS))
        assertEquals(summary, afterYearOverride.load(OfflineReadCache.KEY_DASHBOARD_SUMMARY, DashboardSummaryDto.serializer()))
        assertEquals(stats, afterYearOverride.load(OfflineReadCache.KEY_FLIGHT_STATISTICS, FlightStatisticsDto.serializer()))

        s.api.dashboardError = kotlinx.serialization.SerializationException("bad")
        s.controller.loadDashboardSummary(yearOverride = null)
        val afterDecodeError = OfflineReadCache(storage, "acct-a")
        assertFalse(afterDecodeError.privateReadDenied(OfflineReadCache.KEY_DASHBOARD_SUMMARY))
        assertEquals(summary, afterDecodeError.load(OfflineReadCache.KEY_DASHBOARD_SUMMARY, DashboardSummaryDto.serializer()))

        s.api.dashboardError = ApiCallException(403, "")
        s.controller.loadDashboardSummary(yearOverride = null)
        val afterAllTime403 = OfflineReadCache(storage, "acct-a")
        assertTrue(afterAllTime403.privateReadDenied(OfflineReadCache.KEY_DASHBOARD_SUMMARY))
        assertEquals(null, afterAllTime403.load(OfflineReadCache.KEY_DASHBOARD_SUMMARY, DashboardSummaryDto.serializer()))
    }

    private fun recapSummary(year: Int, count: Int): DashboardSummaryDto =
        DashboardSummaryDto(
            referenceYear = year, timeZoneId = "UTC", totalFlights = count, completedFlights = count,
            plannedFlights = 0, unconfirmedFlights = 0, cancelledFlights = 0,
            airDistanceThisYearKm = 100.0, airDistanceAllTimeKm = 100.0,
            flightsMissingDistanceThisYear = 0, flightsMissingDistance = 0, partialAirDistance = false,
            visitedPlaces = 1, visitedCountries = 1, totalRoadTrips = 0, completedRoadTrips = 0,
            activeRecordings = 0, gpsRecordedRoadDistanceKm = 0.0
        )

    private fun recapStatistics(year: Int, count: Int): FlightStatisticsDto {
        val period = io.tripventory.shared.api.FlightPeriodStatisticsDto(
            completedFlightCount = count, completedOnScheduledRouteCount = count, divertedFlightCount = 0,
            plannedFlightCount = 0, unconfirmedFlightCount = 0, cancelledFlightCount = 0,
            flownDistanceKm = 100.0, plannedDistanceKm = 0.0, unconfirmedDistanceKm = 0.0,
            flownSegmentsWithDistance = 1, flownSegmentsMissingCoordinates = 0,
            plannedSegmentsWithDistance = 0, plannedSegmentsMissingCoordinates = 0,
            unconfirmedSegmentsWithDistance = 0, unconfirmedSegmentsMissingCoordinates = 0,
            partialFlownDistance = false
        )
        return FlightStatisticsDto(
            referenceYear = year, timeZoneId = "UTC", currentYear = period, allTime = period,
            methodology = io.tripventory.shared.api.FlightDistanceMethodologyDto(
                methodCode = "GREAT_CIRCLE", earthRadiusKm = 6371.0, unit = "km",
                actualFlownGpsDistance = false, coordinateSource = "AIRPORT",
                yearAttributionPolicy = "DEPARTURE_LOCAL", divertedRoutePolicy = "ACTUAL"
            )
        )
    }

    @Test
    fun `year A B A ignores obsolete success and denial and never starts obsolete dashboard`() = runTest {
        val s = setup()
        val oldA = CompletableDeferred<FlightStatisticsDto>()
        val oldB = CompletableDeferred<DashboardSummaryDto>()
        val dashboardYears = mutableListOf<Int?>()
        var aCalls = 0
        s.api.statsResponse = { year ->
            if (year == 2019 && ++aCalls == 1) oldA.await()
            else recapStatistics(requireNotNull(year), 3)
        }
        s.api.dashboardResponse = { year ->
            dashboardYears += year
            if (year == 2020) oldB.await() else recapSummary(requireNotNull(year), 3)
        }
        s.controller.selectRecapYear(2019)
        runCurrent()
        s.controller.selectRecapYear(2020)
        runCurrent()
        assertNull(s.controller.dashboard.value.summary)
        s.controller.selectRecapYear(2019)
        runCurrent()
        assertEquals(2019, s.controller.dashboard.value.summary?.referenceYear)
        assertEquals(2019, s.controller.flightStats.value.statistics?.referenceYear)
        assertEquals(3, s.controller.dashboard.value.summary?.totalFlights)
        assertEquals(3, s.controller.flightStats.value.statistics?.currentYear?.completedFlightCount)
        oldA.complete(recapStatistics(2019, 1))
        oldB.completeExceptionally(ApiCallException(403, "late denial"))
        runCurrent()
        assertEquals(listOf<Int?>(2020, 2019), dashboardYears.toList())
        assertEquals(3, s.controller.dashboard.value.summary?.totalFlights)
        assertEquals(3, s.controller.flightStats.value.statistics?.currentYear?.completedFlightCount)
        assertNull(s.controller.dashboard.value.errorMessage)
    }

    @Test
    fun `queued reads cannot start under a new account after controller closes and restart works`() = runTest {
        val s = setup()
        s.controller.launchLoads(listOf(AppLoad.DASHBOARD, AppLoad.STATISTICS, AppLoad.FLIGHTS))
        s.controller.selectRecapYear(2019)
        s.controller.close()
        runCurrent()
        assertTrue(s.api.calls.isEmpty(), "queued work must not capture the next account token")
        // A later explicit restart gets a fresh session; previously queued work stays cancelled.
        s.controller.start(offline = true)
        s.controller.launchLoads(listOf(AppLoad.DASHBOARD, AppLoad.STATISTICS))
        runCurrent()
        assertEquals(listOf("dashboardSummary", "flightStatistics"), s.api.calls)
    }

    @Test
    fun `closing after durable acknowledgement stops startup and reconnect sync before next send`() = runTest {
        for (reconnect in listOf(false, true)) {
            val delegate = MapSettings()
            lateinit var controller: AppSessionController
            var firstId: String? = null
            var secondId: String? = null
            var armed = false
            val settings = object : Settings by delegate {
                override fun putString(key: String, value: String) {
                    delegate.putString(key, value)
                    if (armed && key.startsWith("tripventory.offline.outbox.v1.") &&
                        secondId?.let { it in value } == true && firstId?.let { it !in value } == true) {
                        armed = false
                        controller.close() // first server acknowledgement has just been durably removed
                    }
                }
            }
            val sent = mutableListOf<String>()
            val s = setup(settings = settings, transport = MutationTransport {
                sent += it.clientMutationId
                MutationSendResult.Applied
            })
            controller = s.controller
            val first = s.outbox.enqueue("FLIGHT_SELECT", "{}", createdAtEpochMillis = 1L)
            val second = s.outbox.enqueue("FLIGHT_SELECT", "{}", createdAtEpochMillis = 2L)
            firstId = first.clientMutationId
            secondId = second.clientMutationId
            armed = true
            s.controller.start(offline = reconnect)
            if (reconnect) s.controller.resumeWhenOnline()
            advanceUntilIdle()
            assertFalse(armed, "first acknowledgement must have closed the controller")
            assertEquals(listOf(first.clientMutationId), sent)
            assertEquals(listOf(second.clientMutationId), s.outbox.pending().map { it.clientMutationId })
        }
    }

    @Test
    fun `old year dashboard success cannot overwrite newer selected year`() = runTest {
        val s = setup()
        val delayed = CompletableDeferred<DashboardSummaryDto>()
        s.api.statsResponse = { recapStatistics(requireNotNull(it), 2) }
        s.api.dashboardResponse = { year -> if (year == 2019) delayed.await() else recapSummary(requireNotNull(year), 2) }
        s.controller.selectRecapYear(2019)
        runCurrent()
        s.controller.selectRecapYear(2020)
        runCurrent()
        delayed.complete(recapSummary(2019, 1))
        runCurrent()
        assertEquals(2020, s.controller.dashboard.value.summary?.referenceYear)
        assertEquals(2, s.controller.dashboard.value.summary?.totalFlights)
    }

    @Test
    fun `offline start defers remote loads until resumeWhenOnline`() = runTest {
        val s = setup()
        s.controller.start(offline = true)
        advanceUntilIdle()
        assertEquals(emptyList(), s.api.calls)
        s.controller.resumeWhenOnline()
        advanceUntilIdle()
        assertEquals(listOf("myFlights"), s.api.calls)
    }

    @Test
    fun `reconnect flights survive navigation away while sync is held`() = runTest {
        val syncGate = CompletableDeferred<Unit>()
        val syncStarted = CompletableDeferred<Unit>()
        val s = setup(transport = MutationTransport {
            syncStarted.complete(Unit)
            syncGate.await()
            MutationSendResult.Conflict("synthetic held sync")
        })
        s.controller.start(offline = false)
        advanceUntilIdle()
        assertEquals(listOf("myFlights"), s.api.calls)
        s.outbox.enqueue("FLIGHT_SELECT", "{}", createdAtEpochMillis = 1L)
        val flightGate = CompletableDeferred<Unit>()
        s.api.flightsGate = flightGate
        s.api.flights = listOf(flight("fresh-after-reconnect"))
        s.controller.markDisconnected()

        // This mirrors the route effect: navigation may cancel it while sync and GET are held.
        val formerRoute = launch {
            s.controller.resumeWhenOnline()
            s.controller.loadForDestination(AppDestination.FLIGHTS)
        }
        runCurrent()
        assertTrue(syncStarted.isCompleted)
        assertEquals(listOf("myFlights", "myFlights"), s.api.calls)
        formerRoute.cancel()
        formerRoute.join()

        // Navigation cancels only the waiting effect. The account-owned history request survives.
        val nextRoute = launch { s.controller.loadForDestination(AppDestination.EXPLORE) }
        syncGate.complete(Unit)
        flightGate.complete(Unit)
        advanceUntilIdle()
        nextRoute.join()
        assertEquals(listOf("myFlights", "myFlights"), s.api.calls)
        assertEquals(listOf("fresh-after-reconnect"), s.controller.state.value.savedFlights.map { it.id })
        assertEquals(FlightHistoryAvailability.READY, s.controller.flightHistoryAvailability.value)
        s.controller.resumeWhenOnline()
        assertEquals(listOf("myFlights", "myFlights"), s.api.calls)
    }

    @Test
    fun `online to offline to online refreshes flights and pending sync once`() = runTest {
        val sent = mutableListOf<String>()
        val s = setup(transport = MutationTransport {
            sent += it.clientMutationId
            MutationSendResult.Applied
        })
        var started = false
        s.controller.start(offline = false, onStarted = { started = true })
        assertTrue(started)
        advanceUntilIdle()
        assertEquals(listOf("myFlights"), s.api.calls)

        // Staying online does not trigger a duplicate refresh.
        s.controller.resumeWhenOnline()
        advanceUntilIdle()
        assertEquals(listOf("myFlights"), s.api.calls)

        val queued = s.outbox.enqueue("FLIGHT_SELECT", "{}", createdAtEpochMillis = 1L)
        s.controller.markDisconnected()
        s.controller.resumeWhenOnline()
        advanceUntilIdle()
        // Reconnect refreshes flights once, and the applied mutation reloads flights, dashboard, and statistics.
        val expectedAfterReconnect = listOf("myFlights", "myFlights", "myFlights", "dashboardSummary", "flightStatistics")
        assertEquals(expectedAfterReconnect, s.api.calls)
        assertEquals(listOf(queued.clientMutationId), sent)

        // Subsequent online checks are no-ops until disconnected again.
        s.controller.resumeWhenOnline()
        advanceUntilIdle()
        assertEquals(expectedAfterReconnect, s.api.calls)
        assertEquals(listOf(queued.clientMutationId), sent)
    }
}
