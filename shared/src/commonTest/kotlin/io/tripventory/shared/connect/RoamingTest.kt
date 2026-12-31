package io.tripventory.shared.connect

import kotlin.test.*
import kotlinx.datetime.LocalDate

class RoamingTest {
    private val rules = RoamingRules.parse("EU\tPOL ITA NLD\nEEA\tISL\nEXTENSION\tMDA UKR\nCHECK\tCHE GBR\nOCT\tSABA BONAIRE")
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
}
