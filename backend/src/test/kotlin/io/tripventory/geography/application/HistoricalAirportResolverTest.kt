package io.tripventory.geography.application

import io.tripventory.common.NotFoundException
import io.tripventory.geography.domain.Airport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.util.UUID

class HistoricalAirportResolverTest {
    private fun id(code: String) = UUID.nameUUIDFromBytes(code.toByteArray())
    private fun airport(icao: String, iata: String?, name: String, status: String = "ACTIVE") =
        Airport(id(icao), iata, icao, name, null, null, null, null, status, "UTC")

    private val kaiTak = airport("VHHX", null, "Kai Tak Airport", "CLOSED")
    private val chekLapKok = airport("VHHH", "HKG", "Hong Kong International Airport")
    private val krk = airport("EPKK", "KRK", "Krakow")
    private val all = listOf(kaiTak, chekLapKok, krk)

    private val holdings = listOf(
        IataHolding(kaiTak.geoEntityId, "HKG", "VHHX", kaiTak.name, null, LocalDate.parse("1998-07-06"), "wikipedia:Kai_Tak_Airport"),
        IataHolding(chekLapKok.geoEntityId, "HKG", "VHHH", chekLapKok.name, LocalDate.parse("1998-07-06"), null, "wikipedia:Hong_Kong_International_Airport")
    )

    private val lineage = object : AirportCodeLineage {
        override fun holdings(iata: String) = holdings.filter { it.iata == iata }
        override fun closure(airportId: UUID) =
            ConfirmedClosure(LocalDate.parse("1998-07-06"), "wikipedia:Kai_Tak_Airport").takeIf { airportId == kaiTak.geoEntityId }
        override fun iataOn(airportId: UUID, date: LocalDate): String? =
            holdings.firstOrNull { it.airportId == airportId && it.covers(date) }?.iata ?: all.first { it.geoEntityId == airportId }.iataCode
    }

    private val catalog = object : AirportCatalog {
        override fun findByIataCode(iataCode: String) = all.firstOrNull { it.iataCode == iataCode }
        override fun findByIdentifier(identifier: String, languageTag: String) = all.firstOrNull { it.icaoCode == identifier }
        override fun search(query: String, limit: Int, languageTag: String) = emptyList<Airport>()
    }

    private val resolver = HistoricalAirportResolver(AirportCatalogService(catalog), lineage)
    private fun resolve(code: String, date: String) = resolver.resolve(code, LocalDate.parse(date), "Origin")

    @Test
    fun `Basel aliases resolve to one active physical identity while preserving typed code`() {
        val basel = airport("LFSB", "BSL", "EuroAirport")
        val baselCatalog = object : AirportCatalog by catalog {
            override fun findByIataCode(iataCode: String) = basel.takeIf { iataCode == "BSL" }
            override fun findByIdentifier(identifier: String, languageTag: String) = basel.takeIf { identifier == "LFSB" }
        }
        val service = AirportCatalogService(baselCatalog)
        val aliasResolver = HistoricalAirportResolver(service, object : AirportCodeLineage by lineage {
            override fun closure(airportId: UUID) = null
            override fun iataOn(airportId: UUID, date: LocalDate) = "BSL"
        })
        for (alias in listOf("MLH", "EAP")) {
            assertEquals(basel, service.requireByIataCode(alias))
            assertEquals(basel, service.requireByIdentifier(alias))
            assertEquals(listOf(basel), service.searchIataAirports(alias))
            assertEquals(listOf(basel), service.search(alias))
            val resolved = aliasResolver.resolve(alias, LocalDate.parse("2025-01-01"), "Origin")
            assertEquals(basel.geoEntityId, resolved.airport.geoEntityId)
            assertEquals(alias, resolved.iata)
        }
        val conflicting = AirportCatalogService(object : AirportCatalog by baselCatalog {
            override fun findByIataCode(iataCode: String) = airport("TEST", "MLH", "Conflicting holder").takeIf { iataCode == "MLH" }
        })
        assertThrows<NotFoundException> { conflicting.requireByIataCode("MLH") }
        val wrongIdentity = AirportCatalogService(object : AirportCatalog by baselCatalog {
            override fun findByIdentifier(identifier: String, languageTag: String) = basel.copy(icaoCode = "TEST")
        })
        assertThrows<NotFoundException> { wrongIdentity.requireByIdentifier("EAP") }
    }

    @Test
    fun `a reused code resolves to the airport that held it on the flight date`() {
        assertEquals(kaiTak.geoEntityId, resolve("hkg", "1990-05-01").airport.geoEntityId)
        assertEquals(chekLapKok.geoEntityId, resolve("HKG", "2012-05-01").airport.geoEntityId)
        assertEquals("HKG", resolve("HKG", "1998-07-05").iata)
    }

    @Test
    fun `coarse month and year spanning an IATA transfer require a physical airport choice`() {
        val julyStart = LocalDate.parse("1998-07-01")
        val julyEnd = LocalDate.parse("1998-07-31")
        val error = assertThrows<IllegalArgumentException> { resolver.resolveCoarse("HKG", julyStart, julyEnd, "Origin") }
        assertTrue("VHHX" in error.message!! && "VHHH" in error.message!!)
        assertThrows<IllegalArgumentException> {
            resolver.resolveCoarse("HKG", LocalDate.parse("1998-01-01"), LocalDate.parse("1998-12-31"), "Origin")
        }
        assertEquals(kaiTak.geoEntityId, resolver.resolveCoarse("VHHX", julyStart, julyEnd, "Origin").airport.geoEntityId)
        assertEquals(chekLapKok.geoEntityId, resolver.resolveCoarse("HKG", LocalDate.parse("1998-08-01"), LocalDate.parse("1998-08-31"), "Origin").airport.geoEntityId)
        assertEquals(krk.geoEntityId, resolver.resolveCoarse("KRK", julyStart, julyEnd, "Origin").airport.geoEntityId)
    }

    @Test
    fun `the cutover day is ambiguous and the ICAO code disambiguates it`() {
        val error = assertThrows<IllegalArgumentException> { resolve("HKG", "1998-07-06") }
        assertTrue("VHHX" in error.message!! && "VHHH" in error.message!! && "ICAO" in error.message!!)
        assertEquals(chekLapKok.geoEntityId, resolve("VHHH", "1998-07-06").airport.geoEntityId)
        assertEquals("HKG", resolve("VHHH", "1998-07-06").iata)
    }

    @Test
    fun `an airport with a confirmed closure date and source rejects later flights with the source`() {
        assertEquals("HKG", resolve("VHHX", "1998-07-06").iata) // the closure day itself is allowed
        val error = assertThrows<IllegalArgumentException> { resolve("VHHX", "1999-01-01") }
        assertTrue("1998-07-06" in error.message!! && "wikipedia:Kai_Tak_Airport" in error.message!!)
    }

    @Test
    fun `codes without lineage use the current catalogue and unknown codes stay not found`() {
        assertEquals(krk.geoEntityId, resolve("KRK", "2020-01-01").airport.geoEntityId)
        assertThrows<NotFoundException> { resolve("ZZZ", "2020-01-01") }
    }

    @Test
    fun `a gap in a code's lineage is reported instead of guessed`() {
        val gapped = HistoricalAirportResolver(AirportCatalogService(catalog), object : AirportCodeLineage by lineage {
            override fun holdings(iata: String) = holdings.filter { it.iata == iata && it.airportId == chekLapKok.geoEntityId }
        })
        // Predecessor not in the catalogue: a flight before the only recorded holder falls back to the current lookup.
        assertEquals(chekLapKok.geoEntityId, gapped.resolve("HKG", LocalDate.parse("1990-01-01"), "Origin").airport.geoEntityId)
        // A genuine gap between dated holders is still reported.
        val split = HistoricalAirportResolver(AirportCatalogService(catalog), object : AirportCodeLineage by lineage {
            override fun holdings(iata: String) = listOf(
                IataHolding(kaiTak.geoEntityId, "HKG", "VHHX", kaiTak.name, LocalDate.parse("1980-01-01"), LocalDate.parse("1990-01-01"), "s"),
                IataHolding(chekLapKok.geoEntityId, "HKG", "VHHH", chekLapKok.name, LocalDate.parse("1998-07-06"), null, "s")
            )
        })
        val error = assertThrows<IllegalArgumentException> { split.resolve("HKG", LocalDate.parse("1995-01-01"), "Origin") }
        assertTrue("HKG" in error.message!!)
    }

    @Test
    fun `shipped lineage manifest parses and its closed rows match the vault closure dates`() {
        fun resource(name: String) = javaClass.getResourceAsStream("/catalogue/$name")!!.readBytes().toString(StandardCharsets.UTF_8)
        val rows = HistoricalIataCodeCatalog.parse(resource("airport-historical-codes.tsv"))
        assertEquals(
            setOf(
                "HKG", "IST", "TXL", "THF", "DEN", "OSL", "MUC", "ATH", "BKK", "VDA", "ETH", "REP", "SVD", "MNI",
                "ILO", "BCD", "TAO", "DUR", "TAG", "YNT", "SXF", "HYD", "CAN", "KMG"
            ),
            rows.map { it.iata }.toSet()
        )
        val vault = AirportVaultCatalog.parse(resource("airport-historic-vault.tsv")).associateBy { it.ident }
        val bramble = rows.single { it.iata == "MNI" && it.ident == "MS-0001" }
        assertEquals(bramble.validTo, vault.getValue("MS-0001").closedOn)
        assertEquals("CLOSED", bramble.lifecycle)
        rows.filter { it.lifecycle == "CLOSED" && it.ident in vault }.forEach {
            assertTrue(it.validTo != null && !it.validTo.isAfter(vault.getValue(it.ident!!).closedOn), "closure date of ${it.name}")
        }
        // At most one open-ended holder per code: the airport that carries it today (TXL and THF were retired).
        rows.groupBy { it.iata }.forEach { (iata, codeRows) -> assertTrue(codeRows.count { it.validTo == null } <= 1, iata) }
    }

    @Test
    fun `a retired code without a successor (Ovda) is rejected after its last day with the source`() {
        val ovda = airport("LLOV", null, "Ovda Airport")
        val ovdaLineage = object : AirportCodeLineage by lineage {
            override fun holdings(iata: String) = listOf(IataHolding(ovda.geoEntityId, "VDA", "LLOV", ovda.name, null, LocalDate.parse("2019-03-31"), "wikipedia:Ovda_Airport"))
            override fun iataOn(airportId: UUID, date: LocalDate): String? = "VDA"
        }
        val ovdaCatalog = object : AirportCatalog by catalog {
            override fun findByIdentifier(identifier: String, languageTag: String) = ovda.takeIf { identifier == "LLOV" }
        }
        val ovdaResolver = HistoricalAirportResolver(AirportCatalogService(ovdaCatalog), ovdaLineage)
        assertEquals(ovda.geoEntityId, ovdaResolver.resolve("VDA", LocalDate.parse("2019-03-31"), "Origin").airport.geoEntityId)
        val error = assertThrows<IllegalArgumentException> { ovdaResolver.resolve("VDA", LocalDate.parse("2019-04-02"), "Origin") }
        assertTrue("wikipedia:Ovda_Airport" in error.message!!)
    }

    @Test
    fun `manifest rejects overlapping IATA windows`() {
        val header = "iata\tident\tname\tlifecycle\tvalid_from\tvalid_to\tsource\n"
        val old = "SVD\tTVSV\tOld\tCLOSED\t-\t2017-02-14\ts\n"
        val next = "SVD\tTVSA\tNew\tACTIVE\t2017-02-14\t-\ts\n"
        assertThrows<IllegalArgumentException> { HistoricalIataCodeCatalog.parse(header + old + next) }
        assertEquals(2, HistoricalIataCodeCatalog.parse(header + old.replace("2017-02-14", "2017-02-13") + next).size)
    }

    @Test
    fun `manifest parsing rejects malformed rows`() {
        val header = "iata\tident\tname\tlifecycle\tvalid_from\tvalid_to\tsource\n"
        listOf(
            "HK\tVHHX\tKai Tak\tCLOSED\t-\t1998-07-06\ts",
            "HKG\tVHHX\tKai Tak\tOPEN\t-\t1998-07-06\ts",
            "HKG\tVHHX\tKai Tak\tCLOSED\t1999-01-01\t1998-07-06\ts",
            "HKG\tVHHX\tKai Tak\tCLOSED\tsoon\t-\ts"
        ).forEach { row -> assertThrows<IllegalArgumentException>(row) { HistoricalIataCodeCatalog.parse(header + row + "\n") } }
        assertEquals(1, HistoricalIataCodeCatalog.parse(header + "hkg\t-\tMunich-Riem\tCLOSED\t-\t1992-05-16\ts\n").size)
    }

    @Test
    fun `Caribbean historical code windows preserve gaps and cutover ambiguity`() {
        val rows = HistoricalIataCodeCatalog.parse(
            javaClass.getResourceAsStream("/catalogue/airport-historical-codes.tsv")!!.readBytes().toString(StandardCharsets.UTF_8)
        )
        fun holders(code: String, date: String) = rows.filter { it.iata == code && it.covers(LocalDate.parse(date)) }.map { it.ident }.toSet()
        assertEquals(setOf("MS-0001"), holders("MNI", "1996-01-01"))
        assertTrue(holders("MNI", "2000-01-01").isEmpty())
        assertEquals(setOf("TRPG"), holders("MNI", "2006-01-01"))
        assertEquals(setOf("VC-0001"), holders("SVD", "2017-02-13"))
        assertEquals(setOf("TVSA"), holders("SVD", "2017-02-14"))
        assertEquals(setOf("TVSA"), holders("SVD", "2017-02-15"))
    }
    @Test
    fun `lineage rejects overlapping inclusive dates but accepts a clean cutover`() {
        val header = "iata\tident\tname\tlifecycle\tvalid_from\tvalid_to\tsource\n"
        val previous = "SVD\tTVSV\tE. T. Joshua Airport\tCLOSED\t-\t2017-02-13\ts\n"
        val next = "SVD\tTVSA\tArgyle International Airport\tACTIVE\t2017-02-14\t-\ts\n"
        assertEquals(2, HistoricalIataCodeCatalog.parse(header + next + previous).size)
        val error = assertThrows<IllegalArgumentException> {
            HistoricalIataCodeCatalog.parse(header + previous.replace("2017-02-13", "2017-02-14") + next)
        }
        assertTrue("overlapping IATA holdings for SVD" in error.message.orEmpty())
    }

    @Test
    fun `Asian airport transfers select one physical holder at the date boundary`() {
        val rows = HistoricalIataCodeCatalog.parse(
            javaClass.getResourceAsStream("/catalogue/airport-historical-codes.tsv")!!.bufferedReader().use { it.readText() }
        )
        fun holder(code: String, date: String) = rows.single { it.iata == code && it.covers(LocalDate.parse(date)) }.ident
        assertEquals("VOHY", holder("HYD", "2008-03-22"))
        assertEquals("VOHS", holder("HYD", "2008-03-23"))
        assertEquals("CN-0001", holder("CAN", "2004-08-04"))
        assertEquals("ZGGG", holder("CAN", "2004-08-05"))
        assertEquals("CN-0032", holder("KMG", "2012-06-27"))
        assertEquals("ZPPP", holder("KMG", "2012-06-28"))
    }

}
