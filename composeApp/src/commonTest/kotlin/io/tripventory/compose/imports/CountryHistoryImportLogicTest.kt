package io.tripventory.compose.imports

import io.tripventory.compose.explore.WhenPick
import io.tripventory.compose.countryprofile.parseTravellerDirectory
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import io.tripventory.shared.api.CountryHistoryEntryDto
import io.tripventory.shared.domain.AppRoutes
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.offline.MutationStream
import io.tripventory.shared.offline.streamOf
import kotlinx.serialization.json.Json
import kotlin.test.assertEquals

class CountryHistoryImportLogicTest {
    @Test
    fun `country memories have their own explore route`() {
        val route = AppRoute.Explore("country-memories")
        assertEquals("#/explore/country-memories", AppRoutes.toHash(route))
        assertEquals(route, AppRoutes.parse(AppRoutes.toHash(route)))
    }

    @Test
    fun `offline staging preserves dates and uses public keys without making up server IDs`() {
        val directory = parseTravellerDirectory(
            "POL\tPL\tPLN\tEurope/Warsaw\t230\t230\tC,E\tPoland\tPoland\tPolska\tPolen\tPolonia\tPologne\tPolonia\tPolônia", "pl")
        val entry = CountryHistoryEntryDto(name = "Pologne", precision = "YEAR", startsOn = "2021-01-01", endsOn = "2021-12-31")
        val result = stageLocalMemories(listOf(entry, entry.copy(name = "PL"), entry.copy(name = "PLN")),
            directory.countries, null, emptyList()) { "one" }
        assertEquals(listOf("STAGED", "DUPLICATE", "UNMATCHED"), result.response.results.map { it.status })
        val row = result.pending.single()
        assertEquals("Polska", row.country.name)
        assertEquals(ReviewedMemory(null, null, "POL", MemoryDate("YEAR", "2021-01-01", "2021-12-31")), row.reviewed())
        val payload = MemoryPayload(MemoryAction("CONFIRM", listOf(row.reviewed())))
        val item = PendingMutation("00000000-0000-0000-0000-000000000001", MEMORY, Json.encodeToString(payload), createdAtEpochMillis = 1)
        assertEquals(MutationStream.PREFS, streamOf(item))
        assertEquals(listOf(payload), listOf(item).memoryPayloads())
        assertEquals(result.pending, mergeMemories(emptyList(), result.pending, emptyList()))
        val remote = row.copy(id = "server", country = row.country.copy(id = "canonical"))
        val edited = remote.copy(precision = "UNKNOWN", startsOn = null, endsOn = null)
        val edit = MemoryPayload(MemoryAction("EDIT", listOf(remote.reviewed()), edited.reviewed().date))
        val confirm = MemoryPayload(MemoryAction("CONFIRM", listOf(edited.reviewed())))
        assertEquals(listOf(edited), mergeMemories(listOf(remote), emptyList(), listOf(edit)))
        assertEquals(emptyList(), mergeMemories(listOf(remote), emptyList(), listOf(edit, confirm)))
        assertEquals(listOf(remote), mergeMemories(listOf(remote), emptyList(), listOf(confirm)))
    }

    @Test
    fun `local hints match translations and codes without using travel metadata or guessing ambiguous names`() {
        val raw = "POL\tPL\tPLN\tEurope/Warsaw\t230\t230\tC,E\tPoland\tPoland\tPolska\tPolen\tPolonia\tPologne\tPolonia\tPolônia"
        val poland = parseTravellerDirectory(raw, "en").countries.single()
        assertEquals("Polska", parseTravellerDirectory(raw, "pl").countries.single().name)
        val hints = CountryHints(listOf(poland))
        assertEquals(poland, hints.matches("  pOLska "))
        assertEquals(poland, hints.matches("pl"))
        assertEquals(null, hints.matches("PLN"))
        assertEquals(emptyList(), hints.suggest("Europe"))
        assertEquals(listOf(poland), hints.suggest("pola"))
        assertEquals(null, CountryHints(listOf(poland, poland.copy(key = "OTHER"))).matches("Poland"))
    }

    @Test
    fun `completion replaces only the active line and moves to the next one`() {
        val input = TextFieldValue("Japan\nPola\nItaly", TextRange(10))
        assertEquals(TextFieldValue("Japan\nPoland\nItaly", TextRange(13)), completeCountryLine(input, "Poland"))
        assertEquals(TextFieldValue("Poland\n", TextRange(7)), completeCountryLine(TextFieldValue("Pola"), "Poland"))
    }

    @Test
    fun `country history confirmation selection cannot exceed the API limit`() {
        val full = (1..250).map(Int::toString).toSet()
        assertEquals(full, toggleCountryHistorySelection(full, "251", true))
        val smaller = toggleCountryHistorySelection(full, "1", false)
        assertEquals(249, smaller.size)
        assertEquals(full - "1" + "251", toggleCountryHistorySelection(smaller, "251", true))
    }

    @Test
    fun `country lines preserve blanks duplicates and commas without inventing names`() {
        assertEquals(
            listOf("Poland", "Republic of the Congo", "Poland", "Atlantis"),
            parseCountryNames(" Poland \n\nRepublic of the Congo\nPoland\n   Atlantis   ")
        )
    }

    @Test
    fun `step picker maps only the precision the user selected`() {
        assertEquals(CountryWhen("EXACT_DAY", "2024-02-29", "2024-02-29"),
            countryWhen(WhenPick(today = true), LocalDate(2024, 2, 29)))
        assertEquals(CountryWhen("UNKNOWN", null, null), countryWhen(WhenPick()))
        assertEquals(CountryWhen("YEAR", "2019-01-01", "2019-12-31"), countryWhen(WhenPick(year = 2019)))
        assertEquals(CountryWhen("MONTH", "2019-06-01", "2019-06-30"), countryWhen(WhenPick(year = 2019, month = 6)))
        assertEquals(
            CountryWhen("EXACT_DAY", "2019-06-01", "2019-06-01"),
            countryWhen(WhenPick(year = 2019, month = 6, day = 1))
        )
        assertEquals(CountryWhen("MONTH", "2020-02-01", "2020-02-29"), countryWhen(WhenPick(year = 2020, month = 2)))
        assertEquals(
            CountryWhen("DATE_RANGE", "2019-06-01", "2019-06-08"),
            countryWhen(WhenPick(year = 2019, month = 6, day = 1, endDay = LocalDate(2019, 6, 8)))
        )
    }
}
