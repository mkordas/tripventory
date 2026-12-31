package io.tripventory.deals

import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.deals.*
import kotlin.test.*
import io.tripventory.deals.infrastructure.forDisplay

class DealProfileTest {
    @Test fun springForward() {
        val leg = DealLeg("KRK", "GDN", "FR", "2027-03-28T00:30:00Z", "2027-03-28T01:30:00Z",
            "Europe/Warsaw", "Europe/Warsaw")
        val wire = leg.forDisplay()
        assertEquals("UTC+01:00", wire.fromZone)
        assertEquals("UTC+02:00", wire.toZone)
        assertEquals(leg.localStart, wire.localStart)
        assertEquals(leg.localEnd, wire.localEnd)
        assertEquals(60L, (wire.end - wire.start).inWholeMinutes)
    }

    @Test fun nearby() {
        fun airport(code: String, lat: Double, lon: Double, pax: Long?, status: String = "ACTIVE") =
            AirportSnapshotEntryDto(code,code,name=code,latitude=lat,longitude=lon,
                lifecycleStatus=status,annualPassengers=pax)
        val airports = listOf(airport("KTW",50.47,19.08,1000),airport("KRK",50.078,19.785,1000),
            airport("XYZ",50.09,19.88,null),airport("ABC",50.09,19.88,100,"CLOSED"))
        val result = nearbyBases(airports,50.09,19.88,50.0)
        assertEquals(listOf("KRK","KTW"),result.map { it.airport.iataCode })
        assertTrue(result.first().km in 6..8)
        assertTrue(nearbyBases(airports,50.09,19.88,Double.NaN).isEmpty())
    }

    @Test fun moneyAndGuards() {
        assertEquals("239,06 PLN",DealFx.PLN.format(23906,true))
        val eur = DealFx.from("EUR","0.25")!!
        assertEquals("51.07 EUR",eur.format(20428,false))
        assertEquals(22000L,eur.groszForBudget(55))
        val filter = DealFilter().withBudget(100, eur)
        assertEquals(40000L,filter.budget)
        assertEquals(33333L,filter.atRate(DealFx.from("EUR","0.30")!!).budget)
        assertEquals(0L,filter.atRate(DealFx.PLN).budget)
        assertFalse(DealPreferences(filter = DealFilter(origins=setOf("WAW"))).valid())
        assertFalse(DealPreferences(filter = DealFilter(direct=true,connectionsOnly=true)).valid())
        assertFalse(DealPreferences(hidden=listOf("private text")).valid())
    }
}
