package io.tripventory.compose

import com.russhwolf.settings.Settings
import io.tripventory.shared.api.AirportDto
import io.tripventory.shared.api.DashboardSummaryDto
import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.FlightCandidateDto
import io.tripventory.shared.api.FlightCorrectionRequestDto
import io.tripventory.shared.api.FlightNumberSearchRequest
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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
        var flightsGate: CompletableDeferred<Unit>? = null
        val airportGates = mutableMapOf<String, CompletableDeferred<List<AirportDto>>>()

        fun airportGate(query: String) = airportGates.getOrPut(query) { CompletableDeferred() }

        override suspend fun searchAirports(query: String): List<AirportDto> {
            calls += "searchAirports:$query"
            return airportGate(query).await()
        }
        override suspend fun searchFlights(request: FlightSearchRequest): List<FlightCandidateDto> { calls += "searchFlights"; return emptyList() }
        override suspend fun searchFlightsByNumber(request: FlightNumberSearchRequest): List<FlightCandidateDto> { calls += "searchFlightsByNumber"; return emptyList() }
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
            if (timedFailure) error("offline")
            return flights
        }
        override suspend fun myDateOnlyFlights(): List<DateOnlyFlightDto> {
            dateOnlyError?.let { throw it }
            if (dateOnlyFailure) error("offline")
            return dateOnlyFlights
        }
        override suspend fun flightTimeline(page: Int, size: Int, year: Int?, timeZoneId: String?, airline: String?, airport: String?, status: String?): FlightTimelinePageDto =
            error("not used")
        override suspend fun flightStatistics(timeZoneId: String?, year: Int?): FlightStatisticsDto {
            calls += "flightStatistics"; error("offline")
        }
        override suspend fun dashboardSummary(timeZoneId: String?, year: Int?): DashboardSummaryDto {
            calls += "dashboardSummary"; error("offline")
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
        val outbox: OfflineOutbox
    )

    private fun TestScope.setup(
        api: FakeFlightApi = FakeFlightApi(),
        settings: Settings = MapSettings(),
        storage: OfflineCacheStorage = MapStorage(),
        namespace: String = "acct-a",
        transport: MutationTransport = MutationTransport { MutationSendResult.Applied },
        fallback: suspend (String) -> List<AirportOption> = { emptyList() }
    ): Setup {
        val outbox = OfflineOutbox(settings, namespace)
        val cache = OfflineReadCache(storage, namespace)
        val controller = AppSessionController(api, outbox, cache, OfflineSyncEngine(outbox, transport), this, { strings }, fallback)
        return Setup(controller, api, outbox)
    }

    private suspend fun OfflineOutbox.enqueueOne() {
        enqueue("FLIGHT_SELECT", "{}", createdAtEpochMillis = 1L)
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
    fun `date-only 403 denies access, clears cached date-only rows, and lifts only when both sources succeed`() = runTest {
        val storage = MapStorage()
        val cache = OfflineReadCache(storage, "acct-a")
        val dateDto = DateOnlyFlightDto(
            id = "date-cached", originIata = "KRK", destinationIata = "FRA",
            departureDate = "2024-03-01", arrivalDate = "2024-03-01",
        )
        cache.save(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()), listOf(flight("timed-cached")))
        cache.save(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer()), listOf(dateDto))
        val s = setup(storage = storage)
        s.api.flights = listOf(flight("timed-live"))
        s.api.dateOnlyError = ApiCallException(403, "forbidden")

        s.controller.loadMyFlights()

        assertFalse(s.controller.briefingAccessAllowed.value)
        assertEquals(true, cache.load(OfflineReadCache.KEY_FLIGHT_BRIEFING_DENIED, Boolean.serializer()))
        assertNull(cache.load(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer())))
        assertEquals(listOf("timed-live"), s.controller.state.value.savedFlights.map { it.id })
        assertEquals(FlightHistoryAvailability.PARTIAL, s.controller.flightHistoryAvailability.value)

        // A transient failure on date-only must not lift the prior denial even when timed succeeds.
        s.api.dateOnlyError = null
        s.api.dateOnlyFailure = true
        s.controller.loadMyFlights()
        assertFalse(s.controller.briefingAccessAllowed.value)
        assertEquals(true, cache.load(OfflineReadCache.KEY_FLIGHT_BRIEFING_DENIED, Boolean.serializer()))
        assertEquals(FlightHistoryAvailability.PARTIAL, s.controller.flightHistoryAvailability.value)

        // Denial lifts only once both sources succeed.
        s.api.dateOnlyFailure = false
        s.api.dateOnlyFlights = listOf(dateDto.copy(id = "date-live"))
        launch { s.controller.start() }
        advanceUntilIdle()
        assertTrue(s.controller.briefingAccessAllowed.value)
        assertNull(cache.load(OfflineReadCache.KEY_FLIGHT_BRIEFING_DENIED, Boolean.serializer()))
        assertEquals(setOf("timed-live", "date-live"), s.controller.state.value.savedFlights.map { it.id }.toSet())
        assertEquals(FlightHistoryAvailability.READY, s.controller.flightHistoryAvailability.value)
    }

    @Test
    fun `timed 403 denies access and clears cached timed rows even when date-only succeeds`() = runTest {
        val storage = MapStorage()
        val cache = OfflineReadCache(storage, "acct-a")
        val dateDto = DateOnlyFlightDto(
            id = "date-live", originIata = "KRK", destinationIata = "FRA",
            departureDate = "2024-03-01", arrivalDate = "2024-03-01",
        )
        cache.save(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()), listOf(flight("timed-cached")))
        val s = setup(storage = storage)
        s.api.timedError = ApiCallException(403, "forbidden")
        s.api.dateOnlyFlights = listOf(dateDto)

        s.controller.loadMyFlights()

        assertFalse(s.controller.briefingAccessAllowed.value)
        assertEquals(true, cache.load(OfflineReadCache.KEY_FLIGHT_BRIEFING_DENIED, Boolean.serializer()))
        assertNull(cache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer())))
        assertEquals(listOf("date-live"), s.controller.state.value.savedFlights.map { it.id })
        assertEquals(FlightHistoryAvailability.PARTIAL, s.controller.flightHistoryAvailability.value)
    }

    @Test
    fun `both sources 403 clear all cached rows and stay unavailable`() = runTest {
        val storage = MapStorage()
        val cache = OfflineReadCache(storage, "acct-a")
        val dateDto = DateOnlyFlightDto(
            id = "date-cached", originIata = "KRK", destinationIata = "FRA",
            departureDate = "2024-03-01", arrivalDate = "2024-03-01",
        )
        cache.save(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()), listOf(flight("timed-cached")))
        cache.save(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer()), listOf(dateDto))
        val s = setup(storage = storage)
        s.api.timedError = ApiCallException(403, "forbidden")
        s.api.dateOnlyError = ApiCallException(403, "forbidden")

        s.controller.loadMyFlights()

        assertFalse(s.controller.briefingAccessAllowed.value)
        assertTrue(s.controller.state.value.savedFlights.isEmpty())
        assertEquals(FlightHistoryAvailability.UNAVAILABLE, s.controller.flightHistoryAvailability.value)
    }

    @Test
    fun `denial clears cache and in-memory rows before persistence awaits and survives cancellation`() = runTest {
        val persistGate = CompletableDeferred<Unit>()
        val storage = object : OfflineCacheStorage by MapStorage() {
            override suspend fun awaitPersistence() { persistGate.await() }
        }
        val cache = OfflineReadCache(storage, "acct-a")
        val dateDto = DateOnlyFlightDto(
            id = "date-cached", originIata = "KRK", destinationIata = "FRA",
            departureDate = "2024-03-01", arrivalDate = "2024-03-01",
        )
        cache.save(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()), listOf(flight("timed-cached")))
        cache.save(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer()), listOf(dateDto))
        val s = setup(storage = storage)
        s.api.flights = listOf(flight("timed-live"))
        s.api.dateOnlyError = ApiCallException(403, "forbidden")

        val job = launch { s.controller.loadMyFlights() }
        runCurrent()
        // Before awaitPersistence() resumes, denied date-only cache & state must already be cleared.
        assertFalse(s.controller.briefingAccessAllowed.value)
        assertEquals(true, cache.load(OfflineReadCache.KEY_FLIGHT_BRIEFING_DENIED, Boolean.serializer()))
        assertNull(cache.load(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer())))
        assertEquals(listOf("timed-cached"), s.controller.state.value.savedFlights.map { it.id })
        job.cancel()
        advanceUntilIdle()
        assertNull(cache.load(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer())))
        assertEquals(listOf("timed-cached"), s.controller.state.value.savedFlights.map { it.id })
    }

    @Test
    fun `timed 403 clears timed rows and known-total availability before awaiting slow date-only call`() = runTest {
        val storage = MapStorage()
        val cache = OfflineReadCache(storage, "acct-a")
        val dateDto = DateOnlyFlightDto(
            id = "date-cached", originIata = "KRK", destinationIata = "FRA",
            departureDate = "2024-03-01", arrivalDate = "2024-03-01",
        )
        cache.save(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()), listOf(flight("timed-cached")))
        cache.save(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer()), listOf(dateDto))
        val dateGate = CompletableDeferred<Unit>()
        val api = object : FlightApi by FakeFlightApi() {
            override suspend fun myFlights(): List<FlightActivityDto> = throw ApiCallException(403, "forbidden")
            override suspend fun myDateOnlyFlights(): List<DateOnlyFlightDto> {
                dateGate.await()
                return listOf(dateDto)
            }
        }
        val s = setup(api = FakeFlightApi(), storage = storage)
        val controller = AppSessionController(
            api, s.outbox, cache,
            OfflineSyncEngine(s.outbox, MutationTransport { MutationSendResult.Applied }),
            this, { strings }, { emptyList() },
        )
        val job = launch { controller.loadMyFlights() }
        runCurrent()
        assertFalse(controller.briefingAccessAllowed.value)
        assertNull(cache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer())))
        assertEquals(listOf("date-cached"), controller.state.value.savedFlights.map { it.id })
        assertFalse(controller.flightHistoryAvailability.value.hasKnownTotal)
        job.cancel()
        advanceUntilIdle()
        assertEquals(listOf("date-cached"), controller.state.value.savedFlights.map { it.id })
    }
}
