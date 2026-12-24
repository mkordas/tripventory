package io.tripventory.achievements.infrastructure

import io.tripventory.countries.application.CountryMemberFact
import io.tripventory.sets.application.WorldSetCatalog
import io.tripventory.sets.application.WorldSetEntry
import io.tripventory.shared.domain.footprint.Because
import io.tripventory.shared.domain.footprint.BecauseKind
import io.tripventory.shared.domain.footprint.FootprintResult
import kotlinx.datetime.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class CountryDepthMembershipTest {
    private val country = UUID(0, 100)
    private val other = UUID(0, 101)
    private val members = listOf(CountryMemberFact(country, listOf("UN_MEMBER_STATE"), null, "POL"))
    private val catalog = WorldSetCatalog(listOf(WorldSetEntry("POL", "Capital", 10)),
        listOf(WorldSetEntry("POL", "Second", 11), WorldSetEntry("POL", "Third", 12)), emptyList(), emptyMap())
    private val identities = mapOf("capital" to setOf(10L), "second" to setOf(11L), "third" to setOf(12L))
    private fun because(id: String, date: LocalDate? = null) = Because(BecauseKind.DIRECT_VISIT, id, listOf(id), date)
    private fun footprint(countrySources: List<Because>) = FootprintResult(emptyMap(), emptyMap(),
        mapOf("capital" to listOf(because("c")), "second" to listOf(because("s")), "third" to listOf(because("t"))),
        mapOf(country.toString() to countrySources, other.toString() to listOf(because("n"))), setOf(country.toString()), emptyList(),
        mapOf("culture" to listOf(because("u")), "nature" to listOf(because("n")), "repeat" to (1..4).map { q ->
            because("repeat$q", LocalDate(2025, q * 3, 1))
        }))
    private val sights = mapOf("UNESCO_CULTURAL" to setOf("culture"), "UNESCO_NATURAL" to setOf("nature"), "WORLD_ICONS_250" to setOf("repeat"))

    @Test
    fun `country portrait requires explicit country-side provenance and independent cultural and natural property`() {
        val countryFacts = listOf("c", "s", "t", "u").map { because(it) }
        val before = CountryDepthMembership.evaluateDepth(members, footprint(countryFacts), sights, identities, catalog)
        assertEquals(setOf(country.toString()), before.getValue(CountryDepthMembership.BEYOND_CAPITAL))
        assertTrue(before.getValue(CountryDepthMembership.COUNTRY_PORTRAIT).isEmpty())
        val after = CountryDepthMembership.evaluateDepth(members, footprint(countryFacts + because("n")), sights, identities, catalog)
        assertEquals(setOf(country.toString()), after.getValue(CountryDepthMembership.COUNTRY_PORTRAIT))
        assertEquals(setOf("repeat"), after.getValue(CountryDepthMembership.FOUR_CHAPTERS))
        val unavailable = CountryDepthMembership.evaluateDepth(members, footprint(countryFacts), emptyMap(), identities, catalog)
        assertFalse(CountryDepthMembership.COUNTRY_PORTRAIT in unavailable)
        val unknownCity = CountryDepthMembership.evaluateDepth(members, footprint(countryFacts), sights, identities - "third", catalog)
        assertTrue(unknownCity.getValue(CountryDepthMembership.BEYOND_CAPITAL).isEmpty())
    }
    @Test
    fun `year-only and parent credit do not prove physical quarter visits`() {
        val original = footprint(emptyList())
        val four = original.places.getValue("repeat")
        val noQuarter = original.copy(places = mapOf("repeat" to four.drop(1) + four.first().copy(quarterKnown = false)))
        val parentCredit = original.copy(places = mapOf("repeat" to four.drop(1) + four.first().copy(kind = BecauseKind.ATTRACTION_ACHIEVEMENT)))
        for (candidate in listOf(noQuarter, parentCredit)) {
            assertTrue(CountryDepthMembership.evaluateDepth(members, candidate, sights, identities, catalog)
                .getValue(CountryDepthMembership.FOUR_CHAPTERS).isEmpty())
        }
    }

}
