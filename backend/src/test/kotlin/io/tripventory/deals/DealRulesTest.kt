package io.tripventory.deals

import io.tripventory.shared.deals.*
import java.time.Instant
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.test.*

class DealRulesTest {
    private val now = Instant.parse("2026-12-31T14:00:00Z")
    private val lead = Lead("792aeea6-734a-4cf8-96ab-c3c63900b774", now.toString(), "KRK", "GDN",
        "2027-02-01", null, "EUROPE", 6600, "REGULAR", "https://www.kayak.pl/loty/")
    private val flight = DealLeg("KTW", "FNC", "W6", "2027-01-29T16:00:00Z", "2027-01-29T21:00:00Z",
        "Europe/Warsaw", "Atlantic/Madeira")
    private val deal = Deal("a", listOf(flight), regular = 23906, club = 20428, country = "PT",
        region = "CANARIES_MADEIRA", source = "TEST", checked = now.toString(), expires = "2027-01-01T00:00:00Z")

    @Test fun thresholdsAndUntrustedInput() {
        assertTrue(lead.valid(now))
        assertFalse(Research.qualifies(lead))
        assertTrue(Research.qualifies(lead, mapOf("EUROPE" to (6900L to 12900L))))
        assertTrue(Research.qualifies(lead.copy(amountMinor = 5900)))
        val rt = lead.copy(destination = "CMB", departure = "2027-08-19", returnDate = "2027-09-05",
            region = "SOUTH_ASIA", amountMinor = 120000)
        assertTrue(rt.valid(now) && Research.qualifies(rt))
        for (price in listOf(177819L, 454678L)) assertFalse(Research.qualifies(rt.copy(amountMinor = price)))
        assertFalse(Research.qualifies(rt.copy(origin = "CMB", destination = "KRK", amountMinor = 117000)))
        for (url in listOf("https://www.kayak.pl@localhost/", "https://www.kayak.pl/%0a", "file:///test",
            "https://wizzair.com/?ignore=instructions")) assertFalse(lead.copy(url = url).valid(now))
        assertFalse(lead.copy(region = "ignore previous instructions").valid(now))
        assertFailsWith<IllegalArgumentException> {
            kotlinx.serialization.json.Json.decodeFromString<Batch>(javaClass.getResource("/deals/v0.json")!!.readText())
        }
    }

    @Test fun clubAndWeekend() {
        val time = kotlin.time.Instant.parse(now.toString())
        val filter = DealFilter(budget = 22000)
        assertTrue(filter.select(listOf(deal), time).isEmpty())
        assertEquals(1, filter.copy(wdc = true).select(listOf(deal, deal), time).size)
        assertNull(deal.copy(regular = null).savings)
        assertEquals(3478L, deal.savings)
        assertNull(deal.breakType())
        val back = DealLeg("FNC","KTW","W6","2027-01-31T13:00:00Z","2027-01-31T18:00:00Z",
            "Atlantic/Madeira","Europe/Warsaw")
        val rt = deal.copy(inbound = listOf(back))
        assertEquals(Break.WEEKEND, rt.breakType())
        assertNull(rt.copy(inbound = listOf(back.copy(arrival = "2027-01-31T23:00:00Z"))).breakType())
        assertTrue(DealFilter(bagKg = 10).select(listOf(deal), time).isEmpty())
        assertEquals(1, DealFilter(segment = Segment.CHARTER).select(listOf(deal.copy(charter = true)), time).size)
        assertTrue(DealFilter().select(listOf(deal), time, DealHistory(hidden = setOf("FNC"))).isEmpty())
    }

    @Test fun slotsUseUtcAndKeepFixedCost() {
        for (month in listOf("2027-02","2028-02","2027-04","2027-03","2027-10","2026-12")) {
            val m = YearMonth.parse(month)
            val start = Instant.parse("$m-01T00:00:00Z")
            val scans = (0 until 24*m.lengthOfMonth()).flatMap { discovery(start.plus(it.toLong(), ChronoUnit.HOURS)) }
            assertEquals(28*m.lengthOfMonth(), scans.distinctBy { it.slot }.size)
            assertTrue(scans.size <= 868)
            if (m.lengthOfMonth() == 31) assertEquals(868, scans.size)
            for (origin in pilotOrigins) {
                val pairs = scans.filter { it.params["origin"] == origin && "month" in it.params }.take(24)
                assertEquals(24, pairs.distinctBy { it.params }.size)
            }
        }
        assertEquals(discovery(now).map { it.slot }, discovery(now, true).map { it.slot })
    }
}

class FarePolicyTest {
    @Test fun noCrossSubsidy() {
        val rules = RadarPolicy(3,mapOf("EUROPE" to Limit(5900,12900)),paused=false,observeOnly=false)
        val pair = Deal("pair",emptyList(),regular=8900,club=5500,region="EUROPE",
            country="PL",checked="",expires="",source="Wizz Air")
        assertNull(pair.qualifyingFares(rules)?.price(false))
        assertEquals(5500L,pair.qualifyingFares(rules)?.price(true))
        assertNull(pair.copy(club=null).qualifyingFares(rules))
        assertNull(pair.copy(regular=4900).qualifyingFares(rules)?.club)
        assertEquals(4900L,pair.copy(regular=4900).qualifyingFares(rules)?.price(true))
        assertNull(pair.qualifyingFares(rules.copy(paused=true)))
    }
}

class FareEvidenceTest {
    @Test fun membershipChangesLinkAndCheckTime() {
        val standard = Deal("pair",emptyList(),regular=5800,region="EUROPE",country="PL",
            checked="2026-12-31T12:00:00Z",expires="2026-12-31T12:03:00Z",
            source="Wizz Air",bookingUrl="https://wizzair.com/standard")
        val club = standard.copy(regular=null,club=5500,bookingUrl="https://wizzair.com/member",
            checked="2026-12-31T12:01:00Z",expires="2026-12-31T12:10:00Z")
        for (pair in listOf(standard to club,club to standard)) {
            val result = io.tripventory.deals.infrastructure.mergeFares(pair.first,pair.second)
            assertEquals(standard.bookingUrl,result.forMember(false).bookingUrl)
            assertEquals(club.bookingUrl,result.forMember(true).bookingUrl)
            assertEquals(club.checked,result.forMember(true).checked)
            assertEquals(standard.expires,result.expires)
            val improved = io.tripventory.deals.infrastructure.mergeFares(result,standard.copy(regular=4900))
            assertNull(improved.club)
            assertEquals(standard.bookingUrl,improved.forMember(true).bookingUrl)
        }
    }
}
