package io.tripventory.geography.application

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.nio.charset.StandardCharsets

class AirportPassengerRecentSourcesTest {
    @Test
    fun fiveAdditionalCalendar2025ObservationsRemainTraceable() {
        val text = javaClass.getResourceAsStream("/catalogue/airport-passengers.tsv")!!.readBytes().toString(StandardCharsets.UTF_8)
        val rows = AirportPassengerCatalog.parse(text).associateBy { it.iataCode }
        val expected = listOf(
            Triple("SJO", 6_403_220L, "https://www.sjoairport.com/aeropuerto-juan-santamaria-2025-fue-un-ano-historico-en-la-ejecucion-de-obras-estrategicas-para-fortalecer-su-capacidad-operativa-y-de-trafico-aereo/"),
            Triple("PRN", 4_600_484L, "https://caa.rks-gov.net/wp-content/uploads/2026/01/Statistikat-e-perpunuara-2025-GB.pdf#page=2"),
            Triple("TUS", 3_873_280L, "https://flytucson.com/Documents/Taa/Governance%20And%20Public%20Info/Media%20Center/Monthly%20Activity%20Overview/Aviation%20Activity%20Overview%20-%20December%202025.pdf?t=202602231229180#page=1"),
            Triple("BZE", 1_201_000L, "https://www.pgiabelize.com/about-us/"),
            Triple("SXM", 1_800_000L, "https://www.worldbank.org/en/news/feature/2026/03/09/restoring-the-princess-a-case-study-of-an-airport-s-infrastructure-reinvention")
        )
        expected.forEach { (code, passengers, source) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals(source, row.source, code)
        }
        assertEquals(3_919_007L - 1_058_960L + 1_013_233L, rows.getValue("TUS").passengers)
        assertEquals(
            listOf(343_799L, 307_418L, 320_183L, 399_348L, 381_850L, 392_505L, 458_348L, 513_708L, 375_577L, 386_957L, 336_964L, 383_827L).sum(),
            rows.getValue("PRN").passengers
        )
    }

    @Test
    fun beirutAndThreeUsAirportCalendar2025ObservationsRemainTraceable() {
        val text = javaClass.getResourceAsStream("/catalogue/airport-passengers.tsv")!!.readBytes().toString(StandardCharsets.UTF_8)
        val rows = AirportPassengerCatalog.parse(text).associateBy { it.iataCode }
        val expected = listOf(
            Triple("BEY", 7_011_129L, "https://www.banqueduliban.gov.lb/economicandfinancialdatasub.php?code=1&docId=9&filecode=100"),
            Triple("BZN", 2_809_419L, "https://bozemanairport.com/blog@p=47/yearend2025"),
            Triple("PIE", 2_794_235L, "https://fly2pie.com/wp-content/uploads/2026/10/PIEPassengerHistory.pdf#page=1"),
            Triple("ROC", 2_797_112L, "https://www.rocairport.com/files/mcaa/2025/annual/MCAA%202025%20Annual%20Public%20Authorities%20Report.pdf#page=3")
        )
        expected.forEach { (code, passengers, source) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals(source, row.source, code)
        }
        assertEquals(3_591_356L + 3_417_030L + 2_743L, rows.getValue("BEY").passengers)
        assertEquals(
            listOf(174_038L, 194_876L, 291_976L, 240_468L, 242_492L, 300_278L, 320_746L, 231_379L, 154_028L, 216_782L, 197_012L, 230_160L).sum(),
            rows.getValue("PIE").passengers
        )
    }

    @Test
    fun seventeenFurtherUsAirportCalendar2025ObservationsRemainTraceable() {
        val text = javaClass.getResourceAsStream("/catalogue/airport-passengers.tsv")!!.readBytes().toString(StandardCharsets.UTF_8)
        val rows = AirportPassengerCatalog.parse(text).associateBy { it.iataCode }
        val expected = listOf(
            Triple("FLG", 166_492L, "https://tourism.az.gov/wp-content/uploads/2026/03/Airports-December-2025.pdf#page=1"),
            Triple("PGA", 20_612L, "https://tourism.az.gov/wp-content/uploads/2026/03/Airports-December-2025.pdf#page=1"),
            Triple("AZA", 2_036_218L, "https://tourism.az.gov/wp-content/uploads/2026/03/Airports-December-2025.pdf#page=1"),
            Triple("PRC", 56_764L, "https://tourism.az.gov/wp-content/uploads/2026/03/Airports-December-2025.pdf#page=1"),
            Triple("SOW", 20_443L, "https://tourism.az.gov/wp-content/uploads/2026/03/Airports-December-2025.pdf#page=1"),
            Triple("YUM", 166_142L, "https://tourism.az.gov/wp-content/uploads/2026/03/Airports-December-2025.pdf#page=1"),
            Triple("IFP", 150_839L, "https://tourism.az.gov/wp-content/uploads/2026/03/Airports-December-2025.pdf#page=1"),
            Triple("XNA", 2_524_256L, "https://www.flyxna.com/airport-traffic-stats"),
            Triple("PGD", 2_282_002L, "https://www.flypgd.com/2025-passengers/"),
            Triple("PWM", 2_593_067L, "https://portlandjetport.org/news/jetport-sets-all-time-record-for-passenger-traffic-in-2025"),
            Triple("ECP", 1_937_224L, "https://www.iflybeaches.com/documents/northwest-florida-beaches-international-airport-continues-record-breaking-growth-trajectory"),
            Triple("DRO", 563_009L, "https://www.flydurango.com/m/newsflash/home/detail/4495"),
            Triple("GJT", 639_762L, "https://gjairport.com/wp-content/uploads/2026/07/July-21-2026-Board-Packet.pdf#page=117"),
            Triple("MRY", 659_867L, "https://www.montereyairport.com/press-release/monterey-regional-airport-celebrates-new-passenger-record-and-favorable-rating"),
            Triple("SBA", 1_481_605L, "https://flysba.santabarbaraca.gov/2025review"),
            Triple("CYS", 52_647L, "https://cheyenne.granicus.com/MetaViewer.php?event_id=1411&meta_id=147668&view_id=5#page=5"),
            Triple("SFB", 3_166_417L, "https://flysfb.com/business/saa/statistics/")
        )
        expected.forEach { (code, passengers, source) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals(source, row.source, code)
        }
        assertEquals(2_035_505L + 713L, rows.getValue("AZA").passengers)
        assertEquals(145_871L + 4_968L, rows.getValue("IFP").passengers)
        assertEquals(1_263_634L + 1_260_622L, rows.getValue("XNA").passengers)
        assertEquals(318_106L + 321_656L, rows.getValue("GJT").passengers)
        assertEquals(27_076L + 25_571L, rows.getValue("CYS").passengers)
        assertEquals(1_572_769L + 1_582_053L + 4_445L + 4_935L + 2_215L, rows.getValue("SFB").passengers)
    }
}
