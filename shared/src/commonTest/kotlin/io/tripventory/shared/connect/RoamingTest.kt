package io.tripventory.shared.connect

import kotlin.test.*
import kotlinx.datetime.LocalDate

class RoamingTest {
    private val rules = RoamingRules.parse("EU\t2027-03-31\tPOL ITA NLD\nEEA\t2027-03-31\tISL\nEXTENSION\t2027-03-31\tMDA UKR\nCHECK\t2027-03-31\tCHE GBR\nOCT\t2027-03-31\tSABA BONAIRE")
    private val day = LocalDate(2026, 1, 1)
    private val before = LocalDate(2025, 12, 31)
    private val visit = Visit("ITA", day, "POL", esim = true)
    private fun advice(v: Visit) = rules.decide(v, day)

    @Test fun territoryAndLine() {
        assertEquals(Verdict.INCLUDED, advice(visit).verdict)
        assertFalse(advice(visit).compareEsim)
        assertEquals(Verdict.UNKNOWN, advice(visit.copy(line = "GBR", savedLine = "POL")).verdict)
        assertEquals(Verdict.UNKNOWN, advice(visit.copy(line = null)).verdict)
        assertEquals(Verdict.RISK, advice(visit.copy(network = Network.ONBOARD)).verdict)
        assertFalse(advice(visit.copy(network = Network.ONBOARD)).compareEsim)
        for (key in listOf("MDA", "UKR")) {
            assertEquals(Verdict.CHECK, advice(visit.copy(destination = key, day = before)).verdict)
            assertEquals(Verdict.INCLUDED, advice(visit.copy(destination = key)).verdict)
        }
        val island = visit.copy(destination = "SABA")
        assertEquals(Verdict.RISK, advice(island).verdict)
        assertFalse(advice(island.copy(alreadyConnected = true)).compareEsim)
        assertFalse(advice(island.copy(esim = null)).compareEsim)
        assertEquals(Verdict.UNKNOWN, rules.decide(visit, LocalDate(2027, 4, 1)).verdict)
    }

    @Test fun allowanceIsScoped() {
        val ch = visit.copy(destination = "CHE", plannedMb = 500)
        val pack = Allowance("POL", setOf("CHE"), day, day, 600, day)
        assertEquals(Verdict.CHECK, advice(ch).verdict)
        assertEquals(Verdict.INCLUDED, advice(ch.copy(allowance = pack)).verdict)
        assertEquals(Verdict.CHECK, advice(ch.copy(allowance = pack.copy(remainingMb = 0, measured = before))).verdict)
        assertTrue(advice(ch.copy(allowance = pack, plannedMb = 700)).shortage)
        assertEquals(Verdict.CHECK, advice(ch.copy(allowance = pack, day = LocalDate(2026, 1, 2))).verdict)
        assertEquals(Verdict.RISK, advice(ch.copy(destination = "SABA", allowance = pack)).verdict)
    }

    @Test fun coverageMustSpanTheStay() {
        val last = visit.copy(day = LocalDate(2027, 3, 31))
        assertEquals(Verdict.INCLUDED, rules.forStay(last, day, 1).verdict)
        assertTrue(rules.forStay(last, day, 2).stale)
        assertEquals(Verdict.CHECK, rules.forStay(last, day, 2).verdict)
        val pack = Allowance("POL", setOf("SABA"), day, LocalDate(2026, 1, 3), 1000, day)
        val trip = visit.copy(destination = "SABA", plannedMb = 1000, allowance = pack)
        assertEquals(Verdict.INCLUDED, rules.forStay(trip, day, 3).verdict)
        assertFalse(rules.forStay(trip, day, 3).compareEsim)
        assertEquals(Verdict.CHECK, rules.forStay(trip, day, 4).verdict)
        assertEquals(Verdict.CHECK, rules.forStay(trip.copy(allowance = pack.copy(remainingMb = null)), day, 1).verdict)
        assertTrue(rules.forStay(trip.copy(plannedMb = 1001), day, 4).shortage)
    }
}
