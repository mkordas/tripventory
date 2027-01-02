package io.tripventory.briefing

import io.tripventory.shared.api.AirportBriefingDto
import io.tripventory.shared.api.BriefingEvidenceDto
import io.tripventory.shared.api.BriefingClaimDto
import io.tripventory.shared.api.SecurityRuleDto
import io.tripventory.shared.api.WifiNetworkDto
import io.tripventory.shared.api.LoungeProfileDto
import io.tripventory.shared.api.TerminalTransferDto
import io.tripventory.geography.domain.ourAirportsEntityId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.util.UUID

class AirportBriefingFreshnessTest {
    private val today = LocalDate.parse("2027-01-02")
    private val fresh = BriefingEvidenceDto("fresh", "https://example.test/airport", "Airport authority", "security", verifiedOn = "2026-12-31", reviewDue = "2027-01-02")

    @Test
    fun `only current valid attributable practical records are advertised`() {
        val guide = AirportBriefingDto(airportId = "fixture-airport", iata = "TST", evidence = listOf(
            fresh, fresh.copy(id = "expired", reviewDue = "2027-01-01"), fresh.copy(id = "future", verifiedOn = "2027-01-03"),
            fresh.copy(id = "malformed", validFrom = "tomorrow"), fresh.copy(id = "missing-date", reviewDue = null),
            fresh.copy(id = "unsafe", url = "https://username@example.test/airport"), fresh.copy(id = "duplicate"), fresh.copy(id = "duplicate"),
        ), claims = listOf(
            BriefingClaimDto("service", fields = listOf("category"), evidenceIds = listOf("fresh")),
            BriefingClaimDto("service", fields = listOf("placeId"), evidenceIds = listOf("expired")),
            BriefingClaimDto("service", fields = listOf("hours"), evidenceIds = listOf("fresh"), reviewDue = "2027-01-01"),
            BriefingClaimDto("service", fields = listOf("operator"), evidenceIds = listOf("fresh"), validFrom = "2027-01-03"),
            BriefingClaimDto("service", fields = listOf("eligibility"), evidenceIds = listOf("fresh"), reviewDue = "bad"),
        ), securityRules = listOf(
            SecurityRuleDto("current", validFrom = "2027-01-02", validTo = "2027-01-02", evidenceIds = listOf("fresh")),
            SecurityRuleDto("future-rule", validFrom = "2027-01-03", evidenceIds = listOf("fresh")),
            SecurityRuleDto("expired-rule", validTo = "2027-01-01", evidenceIds = listOf("fresh")),
        ) + listOf("expired", "future", "malformed", "missing-date", "unsafe", "duplicate", "absent").map { id -> SecurityRuleDto(id, evidenceIds = listOf(id)) },
            wifiNetworks = listOf(WifiNetworkDto("current", evidenceIds = listOf("fresh")), WifiNetworkDto("unsupported")),
            loungeProfiles = listOf(LoungeProfileDto("current", terminal = "t1", name = "Fixture", evidenceIds = listOf("fresh")),
                LoungeProfileDto("partly-stale", terminal = "t1", name = "Fixture", evidenceIds = listOf("fresh", "expired"))),
            terminalTransfers = listOf(TerminalTransferDto("t1", "t2", evidenceIds = listOf("future"))),
        )
        val actual = guide.currentVerifiedDetails(today)
        assertEquals(listOf("current"), actual.securityRules.map { it.id })
        assertEquals(listOf("current"), actual.wifiNetworks.map { it.networkId })
        assertEquals(listOf("current"), actual.loungeProfiles.map { it.branchId })
        assertTrue(actual.terminalTransfers.isEmpty())
        assertEquals(setOf("category"), actual.verifiedClaimFields("service"))
        assertEquals(listOf("fresh"), actual.verifiedClaimSources("service", setOf("category", "hours")))
        assertTrue(actual.verifiedClaimSources("service", setOf("hours")).isEmpty())
        assertEquals(guide.evidence, actual.evidence, "The underlying source references remain available for audit")
        assertTrue(guide.currentVerifiedDetails(today.plusDays(1)).securityRules.isEmpty())
    }

    @Test
    fun `public scored airport identity is the same physical ourairports UUID and current source retains verified MXP details`() {
        val id = ourAirportsEntityId("LIMC")
        assertEquals(UUID.fromString("14337afc-cfad-38b9-a3c0-7682d3ec111a"), id)
        val guide = requireNotNull(AirportBriefingCatalogueSource().briefingFor("MXP", id)).currentVerifiedDetails(today)
        assertTrue(guide.securityRules.any { it.terminal == "t1" && it.containerLimitMl == 2000 })
        assertTrue(guide.securityRules.any { it.terminal == "t2" && it.containerLimitMl == 100 })
        assertTrue(guide.loungeProfiles.any { it.branchId == "mxp-t1-pergolesi-classic" && it.borderZone == "NON_SCHENGEN" })
    }
}
