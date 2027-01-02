package io.tripventory.compose.overview

import io.tripventory.compose.UiLanguage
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
        override suspend fun airportContacts(): AirportContactPageDto {
            contactReads++
            return contacts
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
        assertEquals("New countries: 1", note?.sentence)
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
