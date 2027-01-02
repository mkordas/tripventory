package io.tripventory.compose.overview

import io.tripventory.compose.UiLanguage
import io.tripventory.compose.GoogleAccount
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.records.MARGINALIA_SCOPE
import io.tripventory.compose.records.MarginaliaReader
import io.tripventory.compose.records.MarginaliaLoad
import io.ktor.http.HttpStatusCode
import io.tripventory.compose.GoogleAuthProvider
import io.tripventory.compose.GoogleLoginGeneration
import io.tripventory.compose.KtorFlightApi
import io.tripventory.compose.KtorTravelDataApi
import io.tripventory.compose.story.StoryScope
import io.tripventory.compose.invalidateRegionalAfterWrites
import io.tripventory.compose.overview.marginnote.marginNoteReads
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.compose.autovisit.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.assertIs
import io.tripventory.compose.UiStrings
import io.tripventory.compose.overview.marginnote.MarginNoteReads
import io.tripventory.compose.overview.marginnote.MarginNoteSlotIds
import io.tripventory.compose.overview.marginnote.liveMarginNoteProviders
import io.tripventory.compose.overview.marginnote.marginNotePoolIds
import io.tripventory.compose.overview.marginnote.soonestPlannedFlight
import io.tripventory.shared.api.AirportContactCountryDto
import io.tripventory.shared.api.AirportContactPageDto
import io.tripventory.shared.api.AirportContactUnresolvedDto
import io.tripventory.shared.api.FlightPotentialCountryDto
import io.tripventory.shared.api.FlightPotentialDto
import io.tripventory.shared.api.FlightPotentialVariantDto
import io.tripventory.shared.api.LastMemberDto
import io.tripventory.shared.api.LostToTimeContactDto
import io.tripventory.shared.api.LostToTimeShelfDto
import io.tripventory.shared.api.MarginFactDto
import io.tripventory.shared.api.MarginValueDto
import io.tripventory.shared.api.MarginValueKind
import io.tripventory.shared.api.MarginaliaAvailability
import io.tripventory.shared.api.MarginaliaCoverageDto
import io.tripventory.shared.api.MarginaliaSummaryDto
import io.tripventory.shared.api.OnThisDayEntryDto
import io.tripventory.shared.api.OnThisDayPageDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.marginalia.EvidenceKind
import io.tripventory.shared.marginalia.MarginEvidence
import io.tripventory.shared.marginalia.MarginGroup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

class MarginNoteProviderTest {
    private val day = LocalDate(2027, 1, 2)
    private val strings = UiStrings(UiLanguage("en", "en", "English"))
    private val templates = mapOf("marginalia.EARTH_LAPS" to "You flew {laps} times around the Earth.")

    private class FakeReads : MarginNoteReads {
        var onThisDayReads = 0
        var potentialReads = 0
        var marginaliaReads = 0
        var lastMemberReads = 0
        var contactReads = 0
        var requestedContact: String? = null
        var historicReads = 0
        var onThisDayPage = OnThisDayPageDto("2027-01-02")
        var potential: FlightPotentialDto? = null
        var summary: MarginaliaSummaryDto? = emptySummary()
        var members: List<LastMemberDto> = emptyList()
        var contacts = AirportContactPageDto(emptyList(), 0, 1, 0, AirportContactUnresolvedDto(0, emptyList()))
        var historic = LostToTimeShelfDto()

        override suspend fun onThisDay(date: String): OnThisDayPageDto {
            onThisDayReads++
            return onThisDayPage
        }
        override suspend fun flightPotential(flightId: String): FlightPotentialDto? {
            potentialReads++
            return potential
        }
        override suspend fun marginalia(): MarginaliaSummaryDto? {
            marginaliaReads++
            return summary
        }
        override suspend fun lastMembers(): List<LastMemberDto> {
            lastMemberReads++
            return members
        }
        override suspend fun airportContacts(candidateId: String?): AirportContactPageDto {
            contactReads++
            requestedContact = candidateId
            return if (candidateId == null) contacts else contacts.copy(items = contacts.items.sortedBy { it.unitId != candidateId }.take(1))
        }
        override suspend fun lostToTime(): LostToTimeShelfDto {
            historicReads++
            return historic
        }
        val totalReads get() = onThisDayReads + potentialReads + marginaliaReads + lastMemberReads + contactReads + historicReads
    }

    @Test
    fun poolInterleavesStableSlotsAndRotatesByDay() {
        val pool = marginNotePoolIds(listOf("A", "B", "C", "D", "E", "F"))
        assertEquals(
            listOf(
                "marginalia:A", "marginalia:B", MarginNoteSlotIds.WITHIN_REACH,
                "marginalia:C", "marginalia:D", MarginNoteSlotIds.AIRPORT_ONLY,
                "marginalia:E", "marginalia:F", MarginNoteSlotIds.HISTORIC,
            ),
            pool,
        )
        val providers = liveMarginNoteProviders(FakeReads(), emptyList(), strings, { day }, templates)
        assertEquals(MarginNoteSlotIds.ON_THIS_DAY, providers[0].id)
        assertEquals(MarginNoteSlotIds.SCENARIO, providers[1].id)
        assertTrue(providers.drop(2).all { it.rotates })
        val rotated = MarginNoteSelector.order(providers, 1).drop(2).map { it.id }
        assertEquals(providers.drop(2).drop(1).map { it.id } + providers[2].id, rotated)
    }

    @Test
    fun onThisDayBeatsScenarioAndShowsProducerTitle() = runTest {
        val reads = FakeReads().apply {
            onThisDayPage = OnThisDayPageDto(
                "2027-01-02",
                highlights = listOf(OnThisDayEntryDto("act-1", "FLIGHT", "2020-01-02", 7, "WAW → KRK")),
            )
            potential = scenarioPotential()
        }
        val providers = liveMarginNoteProviders(reads, listOf(plannedFlight()), strings, { day }, templates)
        val note = MarginNoteSelector.select(providers, day, null)
        assertEquals(MarginNoteSlotIds.ON_THIS_DAY, note?.providerId)
        assertEquals("WAW → KRK", note?.sentence)
        assertEquals(AppRoute.Logbook, note?.action?.route)
        assertEquals(1, reads.onThisDayReads)
        assertEquals(0, reads.potentialReads)
        assertEquals(0, reads.marginaliaReads)
    }

    @Test
    fun scenarioUsesSoonestPlannedFlightAndSkipsWhenNone() = runTest {
        val reads = FakeReads().apply { potential = scenarioPotential() }
        val providers = liveMarginNoteProviders(reads, listOf(plannedFlight()), strings, { day }, templates)
        val note = MarginNoteSelector.select(providers, day, null)
        assertEquals(MarginNoteSlotIds.SCENARIO, note?.providerId)
        assertEquals("If this flight is flown, the number of collected countries would increase by 1", note?.sentence)
        assertEquals(AppRoute.FlightDetail("plan-1"), note?.action?.route)
        assertEquals(1, reads.potentialReads)

        val empty = FakeReads()
        val skipped = liveMarginNoteProviders(empty, emptyList(), strings, { day }, templates)
        assertNull(MarginNoteSelector.select(skipped.take(2), day, null))
        assertEquals(0, empty.potentialReads)
        assertNull(soonestPlannedFlight(listOf(plannedFlight(date = "2027-04-01")), day))
    }

    @Test
    fun disagreeingScenarioVariantsStayHidden() = runTest {
        val reads = FakeReads().apply {
            potential = FlightPotentialDto(
                "plan-1", 1,
                listOf(
                    FlightPotentialVariantDto("TRANSIT_ASSUMED", countries = listOf(FlightPotentialCountryDto("c1", false, false))),
                    FlightPotentialVariantDto("STAY_ASSUMED", countries = listOf(FlightPotentialCountryDto("c1", false, true))),
                ),
            )
        }
        val providers = liveMarginNoteProviders(reads, listOf(plannedFlight()), strings, { day }, templates)
        assertNull(MarginNoteSelector.select(providers.take(2), day, null))
    }

    @Test
    fun poolShowsOnlyProducerFactsAndMemoizesMarginalia() = runTest {
        val reads = FakeReads().apply {
            summary = MarginaliaSummaryDto(
                MarginaliaAvailability.AVAILABLE, "2027-01-02T00:00:00Z",
                MarginaliaCoverageDto(1, 1, 1, 2, 2, 0, 0),
                listOf(
                    MarginFactDto(
                        "EARTH_LAPS", MarginGroup.DISTANCE,
                        mapOf("laps" to MarginValueDto(MarginValueKind.NUMBER, 2.0)),
                        listOf(MarginEvidence(EvidenceKind.FLIGHT, "flight-1")),
                    ),
                ),
            )
            members = listOf(LastMemberDto("place-1", "ATTRACTION", "Wawel", 2))
        }
        val providers = liveMarginNoteProviders(reads, emptyList(), strings, { day }, templates)
        val firstFact = providers.first { it.id == MarginNoteSlotIds.marginalia("EARTH_LAPS") }
        val otherFact = providers.first { it.id == MarginNoteSlotIds.marginalia("MOON_WAY") }
        val within = providers.first { it.id == MarginNoteSlotIds.WITHIN_REACH }
        assertEquals("You flew 2 times around the Earth.", firstFact.load()?.sentence)
        assertNull(otherFact.load())
        assertEquals(1, reads.marginaliaReads)
        assertEquals("Wawel", within.load()?.sentence)
        assertEquals("Collections to complete: 2", within.load()?.evidence)
    }

    @Test
    fun atMostThreeLiveReadsAndAllEmptyHides() = runTest {
        val reads = FakeReads()
        val providers = liveMarginNoteProviders(reads, emptyList(), strings, { day }, templates)
        assertNull(MarginNoteSelector.resolve(true, providers, day, MarginNoteDayState()).note)
        assertTrue(reads.totalReads <= 3)
        assertEquals(1, reads.onThisDayReads)
        assertEquals(0, reads.potentialReads)
    }

    @Test
    fun stickyWinnerRevalidatesAndDateChangeResets() = runTest {
        val reads = FakeReads().apply {
            members = listOf(LastMemberDto("place-1", "ATTRACTION", "Wawel", 1))
        }
        var current = day
        val providers = liveMarginNoteProviders(reads, emptyList(), strings, { current }, templates)
        val first = MarginNoteSelector.resolve(true, providers, day, MarginNoteDayState())
        val sticky = MarginNoteDayState(date = day.toString(), providerId = first.note?.providerId)
        reads.members = emptyList()
        reads.onThisDayPage = OnThisDayPageDto(
            "2027-01-02",
            highlights = listOf(OnThisDayEntryDto("act-1", "VISIT", "2019-01-02", 8, "Wawel")),
        )
        val revalidated = MarginNoteSelector.resolve(true, providers, day, sticky)
        assertEquals(MarginNoteSlotIds.ON_THIS_DAY, revalidated.note?.providerId)
        val nextDay = LocalDate(2027, 1, 3)
        current = nextDay
        reads.onThisDayPage = OnThisDayPageDto(
            "2027-01-03",
            highlights = listOf(OnThisDayEntryDto("act-2", "VISIT", "2018-01-03", 9, "Next day")),
        )
        val rolled = MarginNoteSelector.resolve(true, providers, nextDay, sticky)
        assertEquals(nextDay.toString(), rolled.state.date)
        assertEquals("Next day", rolled.note?.sentence)
    }

    @Test
    fun newLoadRevalidatesMarginaliaAfterUnavailableAndPinsCurrentDayCandidate() = runTest {
        val reads = FakeReads().apply { summary = null }
        val slot = MarginNoteSlotIds.marginalia("EARTH_LAPS")
        fun providers() = liveMarginNoteProviders(reads, emptyList(), strings, { day }, templates)
        assertNull(providers().first { it.id == slot }.load())
        reads.summary = MarginaliaSummaryDto(
            MarginaliaAvailability.AVAILABLE, "2027-01-02T00:00:00Z",
            MarginaliaCoverageDto(1, 1, 1, 2, 2, 0, 0),
            listOf(MarginFactDto("EARTH_LAPS", MarginGroup.DISTANCE,
                mapOf("laps" to MarginValueDto(MarginValueKind.NUMBER, 2.0)),
                listOf(MarginEvidence(EvidenceKind.FLIGHT, "flight-1")))),
        )
        assertEquals("You flew 2 times around the Earth.", providers().first { it.id == slot }.load()?.sentence)
        assertEquals(2, reads.marginaliaReads)
        val old = OnThisDayEntryDto("old", "FLIGHT", "2020-01-02", 7, "KRK → FRA")
        val other = OnThisDayEntryDto("new", "FLIGHT", "2021-01-02", 6, "FRA → KRK")
        reads.onThisDayPage = OnThisDayPageDto(day.toString(), highlights = listOf(other, old))
        val sticky = MarginNoteDayState(day.toString(), MarginNoteSlotIds.ON_THIS_DAY, candidateId = "old")
        assertEquals("old", MarginNoteSelector.resolve(true, providers(), day, sticky).state.candidateId)
        reads.onThisDayPage = OnThisDayPageDto(day.toString(), highlights = listOf(other))
        assertEquals("new", MarginNoteSelector.resolve(true, providers(), day, sticky).state.candidateId)
    }

    @Test
    fun earlierRecordedFlightWinsRegardlessOfIdAndTruncatedPotentialStaysHidden() = runTest {
        val first = plannedFlight().copy(id = "z", scheduledDepartureInstant = "2027-01-20T07:00:00Z")
        val second = plannedFlight().copy(id = "a", scheduledDepartureInstant = "2027-01-20T19:00:00Z",
            scheduledDepartureLocal = "2027-01-20T20:00:00")
        assertEquals("z", soonestPlannedFlight(listOf(second, first), day)?.id)
        val reads = FakeReads().apply {
            potential = scenarioPotential().let { it.copy(variants = it.variants.map { v -> v.copy(truncated = true) }) }
        }
        assertNull(MarginNoteSelector.select(
            liveMarginNoteProviders(reads, listOf(plannedFlight()), strings, { day }, templates).take(2), day, null))
    }

    @Test
    fun heldSameSubjectLoginCannotUseOldResponseOrSendWithFreshTokenThroughWrappedFlightApi() = runTest {
        val provider = object : GoogleAuthProvider {
            override val loginGeneration = MutableStateFlow<GoogleLoginGeneration?>(GoogleLoginGeneration("synthetic"))
            override fun currentAccountOrNull() = loginGeneration.value?.let { GoogleAccount(it.subject, null, null) }
            override suspend fun restoreSession() = currentAccountOrNull()
            override suspend fun signIn(languageTag: String): GoogleAccount {
                loginGeneration.value = GoogleLoginGeneration("synthetic")
                return requireNotNull(currentAccountOrNull())
            }
            override suspend fun signOut() { loginGeneration.value = null }
            var token: String = "test-old"
            var beforeToken: suspend () -> Unit = {}
            override suspend fun accessTokenOrNull(): String? { beforeToken(); return token }
        }
        val requests = mutableListOf<String?>()
        var heldResponse: CompletableDeferred<Unit>? = CompletableDeferred()
        val entered = CompletableDeferred<Unit>()
        val http = HttpClient(MockEngine { request ->
            requests += request.headers[HttpHeaders.Authorization]
            assertEquals("/api/v1/flights/plan-1/potential", request.url.encodedPath)
            entered.complete(Unit)
            heldResponse?.await()
            respond("""{"flightId":"plan-1","version":0,"variants":[]}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { expectSuccess = true; install(ContentNegotiation) { json() } }
        try {
            val rootFlight = KtorFlightApi(http, "https://api.example.test", provider)
                .invalidateRegionalAfterWrites(OfflineReadCache(MapSettings(), "synthetic"))
            val rootTravel = KtorTravelDataApi(http, "https://api.example.test", provider)
            fun scope() = StoryScope(provider, provider.loginGeneration.value, "synthetic")
            fun reads(owner: StoryScope) = marginNoteReads(null, rootFlight, requireNotNull(owner.reviewApi(rootTravel)), null, owner, owner::current)
            val old = scope()
            val oldReads = reads(old)
            val response = async { runCatching { oldReads.flightPotential("plan-1") } }
            entered.await()
            provider.signIn(); provider.token = "test-fresh"
            heldResponse?.complete(Unit); heldResponse = null
            assertIs<CancellationException>(response.await().exceptionOrNull())
            val current = scope()
            val tokenEntered = CompletableDeferred<Unit>()
            val releaseToken = CompletableDeferred<Unit>()
            provider.beforeToken = { tokenEntered.complete(Unit); releaseToken.await() }
            val delayed = async { runCatching { reads(current).flightPotential("plan-1") } }
            tokenEntered.await()
            provider.signIn(); provider.token = "test-latest"
            releaseToken.complete(Unit)
            assertIs<CancellationException>(delayed.await().exceptionOrNull())
            provider.beforeToken = {}
            assertEquals("plan-1", reads(scope()).flightPotential("plan-1")?.flightId)
            assertEquals(listOf<String?>("Bearer test-old", "Bearer test-latest"), requests)
        } finally { http.close() }
    }

    @Test
    fun retiringCardDuringBoundTravelTokenLookupNeverDispatchesThenFreshLoadWorks() = runTest {
        var tokenEntered = CompletableDeferred<Unit>()
        var releaseToken = CompletableDeferred<Unit>()
        var hold = true
        val provider = object : GoogleAuthProvider {
            override val loginGeneration = MutableStateFlow<GoogleLoginGeneration?>(GoogleLoginGeneration("synthetic"))
            override fun currentAccountOrNull() = GoogleAccount("synthetic", null, null)
            override suspend fun restoreSession() = currentAccountOrNull()
            override suspend fun signIn(languageTag: String) = currentAccountOrNull()
            override suspend fun signOut() { loginGeneration.value = null }
            override suspend fun accessTokenOrNull(): String? {
                if (hold) { tokenEntered.complete(Unit); releaseToken.await() }
                return "test-token"
            }
        }
        var requests = 0
        val http = HttpClient(MockEngine { request ->
            requests++
            assertEquals("/api/v1/collections/last-members", request.url.encodedPath)
            assertEquals("Bearer test-token", request.headers[HttpHeaders.Authorization])
            respond("[]", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { expectSuccess = true; install(ContentNegotiation) { json() } }
        try {
            val owner = StoryScope(provider, provider.loginGeneration.value, "synthetic")
            val cache = OfflineReadCache(MapSettings(), "synthetic")
            val rootTravel = KtorTravelDataApi(http, "https://api.example.test", provider)
                .invalidateRegionalAfterWrites(cache)
            val travel = requireNotNull(owner.reviewApi(rootTravel))
            val oldDisconnected = OfflineMode.disconnected.value
            val oldUnreachable = OfflineMode.unreachable.value
            try {
                OfflineMode.disconnected.value = false
                OfflineMode.unreachable.value = false
                var currentDay = day
                for (retirement in listOf("day", "offline", "revocation")) {
                    val capturedDay = currentDay
                    val stamp = cache.privateReadRevocations.value
                    tokenEntered = CompletableDeferred()
                    releaseToken = CompletableDeferred()
                    hold = true
                    val retired = marginNoteReads(null, null, travel, null, owner, {
                        currentDay == capturedDay && marginNoteNetworkCurrent() && cache.privateReadRevocations.value == stamp
                    })
                    val result = async { runCatching { retired.lastMembers() } }
                    tokenEntered.await()
                    when (retirement) {
                        "day" -> currentDay = LocalDate(2027, 1, 3)
                        "offline" -> OfflineMode.unreachable.value = true
                        "revocation" -> {
                            val key = OfflineReadCache.KEY_VISITS
                            assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false))
                        }
                    }
                    releaseToken.complete(Unit)
                    assertIs<CancellationException>(result.await().exceptionOrNull())
                    assertEquals(0, requests, retirement)
                    OfflineMode.unreachable.value = false
                }
                hold = false
                val fresh = marginNoteReads(null, null, travel, null, owner, { true })
                assertEquals(emptyList(), fresh.lastMembers())
                assertEquals(1, requests)
            } finally {
                OfflineMode.disconnected.value = oldDisconnected
                OfflineMode.unreachable.value = oldUnreachable
            }
        } finally { http.close() }
    }

    @Test
    fun observedMarginaliaRefusalPersistsAfterCardRetirementAndBlocksImplicitReread() = runTest {
        val provider = object : GoogleAuthProvider {
            override val loginGeneration = MutableStateFlow<GoogleLoginGeneration?>(GoogleLoginGeneration("synthetic"))
            override fun currentAccountOrNull() = GoogleAccount("synthetic", null, null)
            override suspend fun restoreSession() = currentAccountOrNull()
            override suspend fun signIn(languageTag: String) = currentAccountOrNull()
            override suspend fun signOut() { loginGeneration.value = null }
            override suspend fun accessTokenOrNull(): String? = "test-token"
        }
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var requests = 0
        val http = HttpClient(MockEngine { request ->
            requests++
            assertEquals("/api/v1/achievements/marginalia", request.url.encodedPath)
            assertEquals("Bearer test-token", request.headers[HttpHeaders.Authorization])
            entered.complete(Unit)
            release.await()
            respond("""{"status":403}""", HttpStatusCode.Forbidden, headersOf(HttpHeaders.ContentType, "application/problem+json"))
        }) { expectSuccess = true; install(ContentNegotiation) { json() } }
        val settings = MapSettings()
        val cache = OfflineReadCache(settings, "synthetic")
        val owner = StoryScope(provider, provider.loginGeneration.value, "synthetic")
        val oldDisconnected = OfflineMode.disconnected.value
        OfflineMode.disconnected.value = false
        try {
            val reader = MarginaliaReader(cache, backgroundScope)
            val root = KtorTravelDataApi(http, "https://api.example.test", provider)
            val travel = requireNotNull(owner.reviewApi(root))
            fun reads(current: () -> Boolean): MarginNoteReads {
                val stamp = cache.privateReadRevocations.value
                val presentation = Any()
                return marginNoteReads(null, null, travel, null, owner, current) { bound ->
                    (reader.read(presentation, null, stamp, owner::current, current) { bound.marginalia() }
                        as? MarginaliaLoad.Ready)?.summary
                }
            }
            var live = true
            val retired = reads { live }
            val response = async { runCatching { retired.marginalia() } }
            entered.await()
            live = false
            release.complete(Unit)
            assertIs<CancellationException>(response.await().exceptionOrNull())
            assertTrue(cache.privateReadDenied(MARGINALIA_SCOPE))
            assertTrue(OfflineReadCache(settings, "synthetic").privateReadDenied(MARGINALIA_SCOPE))
            assertNull(reads { true }.marginalia())
            assertEquals(1, requests)
        } finally {
            OfflineMode.disconnected.value = oldDisconnected
            http.close()
        }
    }

    @Test
    fun stickyScenarioAndAirportUseExactPriorCanonicalIdentityWithOneRead() = runTest {
        val reads = FakeReads().apply {
            potential = scenarioPotential()
            contacts = AirportContactPageDto(listOf(
                AirportContactCountryDto("other", "Other", departures = 1, transitLandings = 0, stayLandings = 0,
                    earliestOn = "2020-01-01", latestOn = "2020-01-01", airports = emptyList(), links = emptyList()),
                AirportContactCountryDto("prior", "Prior", departures = 1, transitLandings = 0, stayLandings = 0,
                    earliestOn = "2020-01-01", latestOn = "2020-01-01", airports = emptyList(), links = emptyList()),
            ), 0, 2, 2, AirportContactUnresolvedDto(0, emptyList()))
        }
        val providers = liveMarginNoteProviders(reads, listOf(plannedFlight("2027-01-03").copy(id = "new"), plannedFlight()), strings, { day }, templates)
        val scenario = providers.first { it.id == MarginNoteSlotIds.SCENARIO }
        assertEquals("plan-1", scenario.loadFor("plan-1")?.candidateId)
        assertEquals(1, reads.potentialReads)
        val airport = providers.first { it.id == MarginNoteSlotIds.AIRPORT_ONLY }
        assertEquals("prior", airport.loadFor("prior")?.candidateId)
        assertEquals("prior", reads.requestedContact)
        assertEquals(1, reads.contactReads)
        assertEquals("other", airport.loadFor("absent")?.candidateId)
        assertEquals(2, reads.contactReads)
    }

    private fun plannedFlight(date: String = "2027-01-20") = SavedFlightOption(
        id = "plan-1", flightNumber = "LO1", routeLabel = "WAW → KRK", status = "PLANNED",
        departureZone = "Europe/Warsaw", arrivalZone = "Europe/Warsaw",
        scheduledDepartureLocal = "${date}T08:00:00", originIata = "WAW", destinationIata = "KRK",
    )

    private fun scenarioPotential() = FlightPotentialDto(
        "plan-1", 0,
        listOf(
            FlightPotentialVariantDto(
                "CALCULATED",
                countries = listOf(FlightPotentialCountryDto("country-1", beforeCounted = false, afterCounted = true)),
            ),
        ),
    )

    companion object {
        private fun emptySummary() = MarginaliaSummaryDto(
            MarginaliaAvailability.EMPTY, "2027-01-02T00:00:00Z",
            MarginaliaCoverageDto(0, 0, 0, 0, 0, 0, 0), emptyList(),
        )
    }
}
