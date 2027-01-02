package io.tripventory.shared.connect

import io.tripventory.shared.resources.Utf8Properties
import java.io.File
import kotlinx.datetime.LocalDate
import kotlin.test.*

class RoamingBundleTest {
    private val files = File("../composeApp/src/commonMain/composeResources/files")

    @Test fun canonicalCoverage() {
        val known = File("../backend/src/main/resources/catalogue/country-profile/essentials-core.tsv")
            .readLines().drop(1).map { it.substringBefore('\t') }.toSet()
        val raw = File(files, "country/roaming.tsv").readText()
        val rules = RoamingRules.parse(raw)
        val listed = raw.lines().filter(String::isNotBlank).flatMap { it.substringAfterLast('\t').split(' ') }
        assertTrue(known.containsAll(listed))
        val date = LocalDate(2027, 1, 1)
        fun verdict(key: String) = rules.decide(Visit(key, date, "POL"), date).verdict
        assertEquals(RegionalWarning.SAINT_MARTIN, RegionalWarning.forDestination("MAF"))
        assertEquals(RegionalWarning.SAINT_MARTIN, RegionalWarning.forDestination("SXM"))
        assertEquals(RegionalWarning.AEGEAN, RegionalWarning.forDestination("GRC"))
        assertEquals(RegionalWarning.CYPRUS, RegionalWarning.forDestination("CYP"))
        assertEquals(RegionalWarning.COMO, RegionalWarning.forDestination("ITA"))
        assertNull(RegionalWarning.forDestination("SABA"))
        listOf("UGA", "RWA", "USA", "JPN", "BGD", "TUR", "ARE", "MAR").forEach { key ->
            val trip = Visit(key, date, "POL", esim = true)
            assertEquals(Verdict.RISK, verdict(key), key)
            assertEquals(COVERAGE_SOURCE, rules.source(key))
            assertEquals(Verdict.UNKNOWN, rules.decide(trip.copy(line = "FRA"), date).verdict)
            assertEquals(Verdict.CHECK, rules.decide(trip.copy(alternativeTariff = true), date).verdict)
            assertEquals(Verdict.UNKNOWN, rules.decide(trip, LocalDate(2027, 4, 1)).verdict)
            val pack = Allowance("POL", setOf(key), date, date, 2000, date)
            assertFalse(rules.decide(trip.copy(allowance = pack), date).compareEsim)
        }
        assertEquals(Verdict.CHECK, verdict("ENGLAND"))
        assertEquals(Verdict.CHECK, verdict("NORTHERN_CYPRUS"))
        assertEquals(Verdict.INCLUDED, verdict("MAF"))
        assertEquals(Verdict.INCLUDED, verdict("NLD"))
        assertEquals(Verdict.UNKNOWN, verdict("BES"))
        listOf("SXM", "SABA", "BONAIRE", "SINT_EUSTATIUS", "ABW", "CUW", "BLM").forEach {
            assertEquals(Verdict.RISK, verdict(it), it)
        }
        assertEquals(mapOf(Verdict.INCLUDED to 37, Verdict.CHECK to 34, Verdict.RISK to 190, Verdict.UNKNOWN to 9),
            known.groupingBy { verdict(it) }.eachCount())
    }

    @Test fun completeTranslations() {
        fun keys(locale: String) = Utf8Properties.parseStrict(File(files, "i18n/$locale.properties").readText())
            .filter { it.key.startsWith("cp.net.") && it.value.isNotBlank() }.keys
        val english = keys("en")
        assertTrue("cp.net.title" in english)
        RegionalWarning.entries.forEach { assertTrue("cp.net." + it.label in english) }
        listOf("pl", "de", "es", "fr", "it", "pt").forEach { assertEquals(english, keys(it), it) }
    }
}
