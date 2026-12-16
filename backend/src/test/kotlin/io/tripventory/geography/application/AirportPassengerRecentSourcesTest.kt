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
}
