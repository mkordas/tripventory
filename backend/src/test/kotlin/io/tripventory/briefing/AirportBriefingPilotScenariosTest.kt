package io.tripventory.briefing

import io.tripventory.shared.domain.briefing.AirportBriefingResolver
import io.tripventory.shared.domain.briefing.BriefingContextKind
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

/**
 * Verifies the deterministically packaged Airport Briefing shards and runs all 15 TV-1041
 * pilot scenarios (HKG, LHR, SIN, DXB, ATL) through [AirportBriefingResolver.selectForContext].
 */
class AirportBriefingPilotScenariosTest {
    private val source = AirportBriefingCatalogueSource()
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `packaged shards load 226 active airports, include WMI and MXP, exclude withheld KBP, and guard UUID`() {
        val codes = source.allIataCodes()
        assertTrue(codes.size >= 226, "Expected at least 226 packaged airports, got ${codes.size}")
        assertTrue("MXP" in codes)
        assertTrue("KRK" in codes)
        assertTrue("WMI" in codes)
        assertFalse("KBP" in codes, "Withheld identity KBP must not be packaged for runtime")

        val mxp = source.briefingFor("MXP")
        assertNotNull(mxp)
        assertTrue(mxp!!.securityRules.any { it.terminal == "t1" && it.containerLimitMl == 2000 })
        assertTrue(mxp.securityRules.any { it.terminal == "t2" && it.containerLimitMl == 100 })
        assertTrue(mxp.loungeProfiles.any { it.branchId == "mxp-t1-pergolesi-classic" && it.borderZone == "NON_SCHENGEN" })
        assertTrue(mxp.terminalTransfers.any { it.fromTerminal == "t1" && it.toTerminal == "t2" && it.freeOfCharge == true })

        val krk = source.briefingFor("KRK")
        assertNotNull(krk)
        assertTrue(krk!!.loungeProfiles.any { it.branchId == "krk-t1-business-lounge" && it.walkupPriceAmount == "260.00" })

        // Mismatched physical airport UUID must return null instead of attaching another airport's briefing.
        assertNull(source.briefingFor("MXP", UUID.fromString("00000000-0000-0000-0000-000000000001")))
    }

    @Test
    fun `all 15 TV-1041 pilot scenarios execute against packaged shards with zero regressions`() {
        val scenariosPath = Path.of("../docs/research/airport-knowledge/v1/top-001-050/pilot-scenarios.json")
            .takeIf { Files.exists(it) }
            ?: Path.of("docs/research/airport-knowledge/v1/top-001-050/pilot-scenarios.json")
        val root = json.parseToJsonElement(Files.readString(scenariosPath)).jsonObject
        val scenarios = root["scenarios"]!!.jsonArray
        assertEquals(15, scenarios.size, "Expected exactly 15 TV-1041 pilot scenarios")

        val seenIds = mutableSetOf<String>()
        val asOf = LocalDate.parse("2026-12-24")

        for (elem in scenarios) {
            val sc = elem.jsonObject
            val id = sc["id"]!!.jsonPrimitive.content
            assertTrue(seenIds.add(id), "Duplicate pilot scenario id: $id")
            val iata = sc["iata"]!!.jsonPrimitive.content
            val ctx = BriefingContextKind.valueOf(sc["context"]!!.jsonPrimitive.content)
            val terminal = sc["terminal"]?.jsonPrimitive?.contentOrNull
            val expectedIds = sc["expectedIds"]!!.jsonArray.map { it.jsonPrimitive.content }
            val excludedIds = sc["excludedIds"]!!.jsonArray.map { it.jsonPrimitive.content }

            val briefing = source.briefingFor(iata)
            assertNotNull(briefing, "Missing packaged briefing for $iata ($id)")
            val result = AirportBriefingResolver.selectForContext(briefing!!, ctx, terminal, asOf)

            for (exp in expectedIds) {
                assertTrue(
                    exp in result.includedIds,
                    "Scenario $id ($iata $ctx/$terminal): expected '$exp' in includedIds=${result.includedIds}",
                )
            }
            for (exc in excludedIds) {
                assertFalse(
                    exc in result.includedIds,
                    "Scenario $id ($iata $ctx/$terminal): excluded '$exc' leaked into includedIds=${result.includedIds}",
                )
            }
        }
    }
}
