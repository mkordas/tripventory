package io.tripventory.shared.deals

import kotlinx.datetime.*
import kotlin.test.*
import kotlin.time.Instant

class AvailabilityTest {
    private val zone = TimeZone.of("Europe/Warsaw")
    private val rule = TimeRule("2027-01-08",zone.id)
    private fun at(s: String) = LocalDateTime.parse("2027-$s").toInstant(zone)
    private val now = Instant.parse("2026-12-31T12:00:00Z")
    private fun trip(start: String, end: String?, base: String = "KRK"): Deal {
        val leg = DealLeg(base,"FNC","W6",at(start).toString(),(at(start) + kotlin.time.Duration.parse("2h")).toString(),zone.id,zone.id)
        return Deal("a",listOf(leg),end?.let { listOf(DealLeg("FNC",base,"W6",
            (at(it) - kotlin.time.Duration.parse("2h")).toString(),at(it).toString(),zone.id,zone.id)) }.orEmpty(),
            23906,20428,"CANARIES_MADEIRA","PT",now.toString(),"2027-01-02T00:00:00Z","TEST")
    }
    private fun index(profile: Availability) = AvailabilityIndex(profile,LocalDate(2027,1,1),LocalDate(2027,12,31))
    @Test fun fortnightAndDst() {
        fun dates(r: TimeRule) = r.occurrences(LocalDate(2027,1,1),LocalDate(2027,3,1)).take(3)
            .map { it.start.toLocalDateTime(zone).date.toString() }.toList()
        assertEquals(listOf("2027-01-08","2027-01-22","2027-02-05"),dates(rule))
        assertEquals("2027-02-05",dates(rule.copy(skip=setOf("2027-01-22")))[1])
        for ((anchor,hours) in listOf("2027-03-26" to 51L,"2027-10-29" to 53L)) {
            val b = rule.copy(anchor=anchor).occurrences(LocalDate.parse(anchor),LocalDate.parse(anchor)).single()
            assertEquals(hours,(b.end-b.start).inWholeHours)
        }
    }
    @Test fun repeatExceptionsStayValidAtTheirStorageLimit() {
        val first = LocalDate(2027,1,8)
        val skips = (0 until 499).map { first.plus(it, DateTimeUnit.DAY).toString() }.toSet()
        val full = rule.copy(repeat=Repeat.DAILY,skip=skips).withSkipped(first.plus(499,DateTimeUnit.DAY))!!
        assertEquals(500,full.skip.size)
        assertTrue(full.valid())
        val next = first.plus(500,DateTimeUnit.DAY)
        assertNull(full.withSkipped(next))
        assertEquals(full,full.withSkipped(first))
        assertEquals(next,full.occurrences(next,next).single().start.toLocalDateTime(zone).date)
    }

    @Test fun boundaries() {
        val i = index(Availability(listOf(rule)))
        fun blocked(d: Deal) = i.evaluate(d)!!.blocked
        assertTrue(blocked(trip("01-07T10:00","01-11T09:00")))
        assertFalse(blocked(trip("01-07T10:00","01-08T13:10")))
        assertTrue(blocked(trip("01-07T10:00","01-08T13:11")))
        assertFalse(blocked(trip("01-10T20:00",null)))
        assertTrue(blocked(trip("01-10T20:00",null,"KTW")))
        val ow = trip("01-07T13:00",null)
        assertFalse(blocked(ow))
        assertTrue(index(i.profile.copy(onwardHours=24)).evaluate(ow)!!.blocked)
        assertNull(i.evaluate(ow)!!.workMinutes)
    }
    @Test fun leaveAndConflict() {
        val d = trip("05-27T09:00","05-30T16:00")
        val s = Schedule(zone.id,off=setOf("2027-05-27"))
        val a = Availability(schedule=s)
        assertEquals(mapOf(LocalDate(2027,5,28) to 480),index(a).evaluate(d)!!.workMinutes)
        val free = a.copy(schedule=s.copy(off=s.off+"2027-05-28"))
        val f = DealFilter(leave=Leave.LONG_WEEKEND)
        assertEquals(1,f.select(listOf(d),now,availability=index(free)).size)
        val busy = free.copy(rules=listOf(rule.copy(anchor="2027-05-29",repeat=Repeat.ONCE)))
        assertTrue(f.select(listOf(d),now,availability=index(busy)).isEmpty())
    }
    @Test fun fareDatesAndIndependentSaves() {
        val d = trip("01-15T10:00","01-18T18:00")
        val h = DealHistory(wanted=setOf("FNC"),saved=setOf("a"))
        val f = DealFilter(segment=Segment.SAVED)
        assertEquals(listOf(d),f.select(listOf(d,d.copy(id="b")),now,h))
        val i = index(Availability(schedule=Schedule(zone.id,weekdays=(2..6).toSet())))
        assertEquals(2,i.evaluate(d)!!.workMinutes!!.size)
        assertTrue(f.copy(wholeTrip=true,endDate="2027-01-16").select(listOf(d),now,h,i).isEmpty())
        assertTrue(f.copy(budget=22000).select(listOf(d),now,h,i).isEmpty())
        assertEquals(1,f.copy(wdc=true,budget=22000).select(listOf(d),now,h,i).size)
    }

    @Test fun projectedDatesNeverGuaranteeTimeOff() {
        val forecast = Holidays.read("PL","PL\t2027\tprojected\t0527p,1224p","")
        val d = trip("05-27T09:00","05-30T16:00")
        val profile = Availability(schedule=Schedule(zone.id,off=setOf("2027-05-28"),market="PL"))
        val i = availabilityFor(listOf(d),profile,forecast)!!
        assertTrue(i.evaluate(d)!!.possibleFree)
        assertTrue(DealFilter(leave=Leave.NONE).select(listOf(d),now,availability=i).isEmpty())
        val overrides = "GB/ENG\t2027\treplace\t1227,1228\tGOV.UK"
        val uk = Holidays.read("GB/ENG","GB/ENG\t2027\tprojected\t1225p,1226p",overrides)
        assertTrue(uk.projected.isEmpty())
        assertEquals(setOf("2027-12-27","2027-12-28"),uk.official)
    }

    @Test fun weeklyWorkingPatternsAndMidnight() {
        val f = trip("01-15T10:00","01-18T18:00")
        val week = Schedule(zone.id,weekdays=(2..4).toSet())
        assertTrue(index(Availability(schedule=week)).evaluate(f)!!.longWeekend)
        val night = trip("01-16T10:00","01-18T08:30")
        assertEquals(20,index(Availability(schedule=Schedule(zone.id))).evaluate(night)!!.workMinutes!!.values.single())
        val monthly=rule.copy(anchor="2027-01-31",repeat=Repeat.MONTHLY)
        assertEquals(2,monthly.occurrences(LocalDate(2027,1,1),LocalDate(2027,3,31)).count())
    }

    @Test fun matchingChangesOnlyForTheAffectedUser() {
        val d = trip("01-07T10:00","01-11T09:00")
        val prefs = Availability(schedule=Schedule(zone.id,weekdays=emptySet()))
        val window = CalendarWindow("2027-01-01T00:00:00Z","2027-02-01T00:00:00Z",emptyList())
        val calm = CalendarStatus(true,true,true,now.toString(),1,window)
        val busy = calm.copy(window=window.copy(spans=listOf(CalendarSpan(
            "2027-01-08T12:00:00Z","2027-01-08T13:00:00Z",false))))
        val filter = DealFilter(leave=Leave.NONE,wdc=true,budget=22000)
        fun select(s: CalendarStatus) = filter.select(listOf(d),now,
            availability=availabilityFor(listOf(d),prefs,calendar=s,now=now))
        assertEquals(listOf(d),select(calm))
        assertTrue(select(busy).isEmpty())
        assertTrue(select(calm.copy(fresh=false)).isEmpty())
        assertFalse(calm.current(Instant.fromEpochSeconds(now.epochSeconds+3600)))
    }

    @Test fun priceReferenceAndHiddenLimits() {
        val cheap = trip("01-15T10:00","01-18T18:00").copy(regular=10000,club=null)
        val wanted = cheap.copy(id="b",regular=29000,placeId="FNC")
        val history = DealHistory(wanted=setOf("FNC"))
        val rows = listOf(cheap,wanted)
        assertEquals(cheap,DealFilter().select(rows,now,history,limits=mapOf(cheap.region to Limit(14900,34900))).first())
        assertEquals(cheap,DealFilter(budget=31000).select(rows,now,history).first())
        assertTrue(DealFilter(segment=Segment.SAVED).select(rows,now,history).isEmpty())
        val hidden = List(500) { it.toString().padStart(36,'0') }
        assertTrue(DealPreferences(hidden=hidden).valid())
        assertFalse(DealPreferences(hidden=hidden+"FNC").valid())
    }

    @Test fun ambiguousAndMissingLocalTimes() {
        val warsaw = DealZone(zone.id)
        val missing = LocalDateTime.parse("2027-03-28T02:30")
        assertEquals(Instant.parse("2027-03-28T01:30:00Z"),warsaw.resolve(missing,false))
        val repeated = LocalDateTime.parse("2027-10-31T02:30")
        assertEquals(Instant.parse("2027-10-31T00:30:00Z"),warsaw.resolve(repeated,false))
        assertEquals(Instant.parse("2027-10-31T01:30:00Z"),warsaw.resolve(repeated,true))
        assertFalse(TimeRule("2027-01-08","SYSTEM").valid())
    }

    @Test fun wholeTripUsesNamedZoneAcrossSpringTransition() {
        val d = trip("03-26T14:00","03-28T23:40")
        val wire = d.copy(originZoneId=zone.id,outbound=d.outbound.map { it.copy(fromZone="UTC+01:00") })
        val filter = DealFilter(wholeTrip=true,endDate="2027-03-28")
        val i = index(Availability())
        assertEquals(Instant.parse("2027-03-28T22:30:00Z"),i.evaluate(wire)!!.trip.end)
        assertTrue(filter.select(listOf(wire),now,availability=i).isEmpty())
        assertEquals(1,filter.copy(endDate="2027-03-29").select(listOf(wire),now,availability=i).size)
    }

    @Test fun freeWindowsOnlyIncludeMatchingReturnFaresInsideCoverage() {
        val fares = listOf("03","11","18","25").map { day ->
            trip("01-${day}T08:00","01-${day}T22:00").copy(id=day)
        }
        val blocks = listOf("08","15","22").map { Busy(at("01-${it}T08:00"),at("01-${it}T18:00")) }
        val profile = Availability(schedule=Schedule(zone.id))
        val i = AvailabilityIndex(profile,LocalDate(2027,1,1),LocalDate(2027,1,31),blocks)
        val windows = i.windows(fares.reversed()+trip("01-05T10:00",null)+trip("01-07T10:00","01-09T14:00"),now)
        assertEquals(listOf("03","11","18"),windows.map { it.best.deal.id })
        val later = i.windows(fares,at("01-01T17:00")).first()
        assertEquals(windows.first().gap,later.gap)
        assertEquals(at("01-01T17:00"),later.availableFrom)
        assertTrue(i.windows(fares,at("01-02T17:00")).isEmpty()) // Expired fares cannot keep a window alive.
        assertEquals(blocks[0].start,windows.first().gap.end)
        assertEquals(600L,windows.first().best.stayMinutes)
        assertEquals(setOf("03"),windows.first().ids)
        assertEquals(blocks[0].start,i.evaluate(fares.first())!!.nextBlock)
        val calendar = CalendarStatus(true,true,true,now.toString(),1,
            CalendarWindow(at("01-10T00:00").toString(),at("01-15T00:00").toString(),emptyList()))
        assertEquals(setOf("11"),availabilityFor(fares,profile,calendar=calendar,now=now)!!.windows(fares,now).single().ids)
        val stale = availabilityFor(fares,profile,calendar=calendar.copy(fresh=false),now=now)!!
        assertTrue(stale.windows(fares,now).isEmpty())
        assertFalse(stale.evaluate(fares.first())!!.confirmed)
        val cheap = DealFilter(wdc=true,budget=22000)
        assertTrue(i.windows(cheap.copy(wdc=false).select(fares,now,availability=i),now).isEmpty())
        assertEquals(3,i.windows(cheap.select(fares,now,availability=i),now).size)
    }

    @Test fun remoteWorkDoesNotCancelAirportTimeOrPersonalBlocks() {
        val fare = trip("01-11T12:00","01-13T15:00")
        val schedule = Schedule(zone.id,remoteWork=true,maxLeaveDays=2)
        val profile = Availability(schedule=schedule)
        val fit = index(profile).evaluate(fare)!!
        assertEquals(480,fit.remoteMinutes)
        assertEquals(listOf(420,410),fit.workMinutes!!.values.toList())
        assertEquals(1,DealFilter().select(listOf(fare),now,availability=index(profile)).size)
        assertTrue(DealFilter().select(listOf(fare),now,availability=index(profile.copy(
            schedule=schedule.copy(remoteWork=false)))).isEmpty())
        assertTrue(index(profile.copy(rules=listOf(rule.copy(anchor="2027-01-12")))).evaluate(fare)!!.blocked)
        assertFalse(schedule.copy(maxLeaveDays=-1).valid())
    }

    @Test fun personalWeekendAndBridgeRespectRealShiftHours() {
        val fare = trip("01-08T11:00","01-11T14:00")
        val schedule = Schedule(zone.id,off=setOf("2027-01-08","2027-01-11"))
        val filter = DealFilter(leave=Leave.FREE_WEEKEND)
        assertEquals(1,filter.select(listOf(fare),now,availability=index(Availability(schedule=schedule))).size)
        assertNull(fare.breakType())
        val saturday = index(Availability(schedule=schedule.copy(weekdays=(2..6).toSet())))
        assertEquals(mapOf(LocalDate(2027,1,9) to 480),saturday.evaluate(fare)!!.workMinutes)
        assertTrue(filter.select(listOf(fare),now,availability=saturday).isEmpty())
        assertEquals(1,filter.copy(leave=Leave.ONE).select(listOf(fare),now,availability=saturday).size)
    }

    @Test fun regionalKeysIncludeLocalizedNamesButNeverPathTraversal() {
        for (key in listOf("AU/NSW Western","BR/São Paulo Capital","CH/Stadt Zurich","FR/Zone A",
            "FR/Zone B","FR/Zone C","NZ/South Canterbury","ES/CN/La_Palma")) {
            assertTrue(Schedule(zone.id,market=key).valid())
        }
        for (key in listOf("PL/..","PL//", "PL/ ", "PL/A/B/C","../../")) {
            assertFalse(Schedule(zone.id,market=key).valid())
        }
    }
}
