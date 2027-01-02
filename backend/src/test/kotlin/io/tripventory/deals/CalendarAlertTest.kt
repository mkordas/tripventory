package io.tripventory.deals

import io.tripventory.deals.infrastructure.matchesAlert
import io.tripventory.shared.deals.*
import kotlin.test.*
import kotlin.time.Instant

class CalendarAlertTest {
    private val now = Instant.parse("2026-12-31T12:00:00Z")
    private val trip = Deal("TEST",listOf(
        DealLeg("KTW","FNC","W6","2027-02-01T08:00:00Z","2027-02-01T13:00:00Z","Europe/Warsaw","Atlantic/Madeira")),
        listOf(DealLeg("FNC","KTW","W6","2027-02-04T13:00:00Z","2027-02-04T18:00:00Z","Atlantic/Madeira","Europe/Warsaw")),
        23906,20428,"CANARIES_MADEIRA","PT",now.toString(),"2027-01-02T00:00:00Z","TEST")
    private val policy = RadarPolicy(1,mapOf(trip.region to Limit(14900,34900)),paused=false,observeOnly=false)
    private val member = DealPreferences(filter=DealFilter(budget=22000,wdc=true),alerts=true)
    private fun allows(profile: DealPreferences, status: CalendarStatus=CalendarStatus()) =
        matchesAlert(trip,profile,DealHistory(),policy,"Europe/Warsaw",now,status)

    @Test fun reevaluateImmediatelyBeforeDelivery() {
        val window = CalendarWindow("2027-01-01T00:00:00Z","2027-02-05T00:00:00Z",emptyList())
        val fresh = CalendarStatus(true,true,true,now.toString(),1,window)
        assertFalse(allows(member.copy(filter=DealFilter(budget=22000)),fresh))
        assertTrue(allows(member,fresh))
        val conflict = CalendarSpan("2027-02-02T08:00:00Z","2027-02-02T08:30:00Z",false)
        assertFalse(allows(member,fresh.copy(revision=2,window=window.copy(spans=listOf(conflict)))))
        assertFalse(allows(member,fresh.copy(window=window.copy(to="2027-02-04T19:00:00Z"))))
        assertFalse(allows(member,fresh.copy(fresh=false)))
        assertFalse(allows(member.copy(hidden=listOf("FNC")),fresh))
        assertTrue(allows(member))
        assertFalse(allows(member.copy(availability=Availability(
            rules=listOf(TimeRule("2027-02-02","Europe/Warsaw",repeat=Repeat.ONCE))))))
    }

    @Test fun allSelectableMarketsArePersistable() {
        val keys = javaClass.getResource("/workdays/markets.tsv")!!.readText().lines().filter(String::isNotBlank)
        assertTrue(keys.size >= 700)
        for (key in keys) {
            assertTrue(Schedule("Europe/Warsaw",market=key).valid(),key)
            assertNotNull(javaClass.getResource("/workdays/${key.take(2)}.tsv"),key)
        }
    }

    @Test fun workLimitIsSharedWithDeliveryAndRemoteWorkRequiresAFullShiftOnSite() {
        fun prefs(schedule: Schedule) = member.copy(availability=Availability(schedule=schedule))
        val strict = Schedule("Europe/Warsaw",maxLeaveDays=2)
        assertFalse(allows(prefs(strict)))
        assertTrue(allows(prefs(strict.copy(remoteWork=true))))
        assertFalse(allows(prefs(strict.copy(remoteWork=true,maxLeaveDays=1))))
        assertFalse(allows(prefs(strict.copy(remoteWork=true)).copy(
            filter=member.filter!!.copy(leave=Leave.FREE_WEEKEND))))
    }

    @Test fun regionalCalendarResources() {
        fun read(key: String) = javaClass.getResource("/workdays/$key.tsv")!!.readText()
        val official=read("official")
        val ten=Holidays.read("ES/CN/Tenerife",read("ES"),official)
        assertEquals(setOf("2027-02-02"),ten.official)
        assertEquals(setOf("2027-09-08"),Holidays.read("ES/CN/Gran_Canaria",read("ES"),official).official)
        val eng=Holidays.read("GB/ENG",read("GB"),official)
        assertTrue("2027-12-27" in eng.official && "2027-12-25" !in eng.projected)
    }
}
