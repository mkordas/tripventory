package io.tripventory.compose.briefing

import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.shared.api.AirportBriefingDto
import io.tripventory.shared.api.AirportKnowledgeDto
import io.tripventory.shared.api.BaggageCheckAggregateDto
import io.tripventory.shared.api.BriefingClaimDto
import io.tripventory.shared.api.BriefingPlaceDto
import io.tripventory.shared.api.BriefingServiceDto
import io.tripventory.shared.api.SecurityRuleDto
import io.tripventory.shared.api.WifiNetworkDto
import io.tripventory.shared.domain.SavedFlightOption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BriefingQuickFactsTest {
    private val strings=UiStrings(UiLanguages.fromTag("en"))
    private val flight=SavedFlightOption("f","FR100","ALC → MXP","PLANNED",departureZone="Europe/Madrid",arrivalZone="Europe/Rome",carrierCode="FR",operatingCarrierCode="FR")
    private val base=AirportBriefingDto(airportId="physical",iata="ALC",securityRules=listOf(SecurityRuleDto("r",containerLimitMl=2000)),
        wifiNetworks=listOf(WifiNetworkDto("w",terminal="all",zone="MIXED",isFree=true)))
    private val agg=BaggageCheckAggregateDto("ALC","FR",90,uniquePersons=5,publishable=true,dimensionRate=0.4,weightRate=null)
    private fun k(guide:AirportBriefingDto=base,identity:String="physical")=AirportKnowledgeDto(airportId=identity,briefing=guide,baggageAggregates=listOf(agg))
    @Test fun airportWideUnconditionalFactsAndActualOperatorOnly() {
        val state=assertNotNull(briefingQuickFacts(k(),"physical","ALC",flight,strings))
        assertEquals("2 L",state.liquidsValue);assertEquals("40%",state.sizerValue);assertEquals("?",state.scaleValue)
        assertEquals("?",state.loungeCountOrSymbol)
        val unknown=assertNotNull(briefingQuickFacts(k(),"physical","ALC",flight.copy(operatingCarrierCode=null),strings))
        assertEquals("?",unknown.sizerValue) // marketing code is not actual operator
        assertNull(briefingQuickFacts(k(identity="old-physical"),"physical","ALC",flight,strings))
        val conditional=base.copy(securityRules=listOf(SecurityRuleDto("r","t1",containerLimitMl=2000,notesEn="One container only")),wifiNetworks=emptyList())
        assertEquals("?",assertNotNull(briefingQuickFacts(k(conditional),"physical","ALC",flight,strings)).liquidsValue)
        val compound=base.copy(securityRules=listOf(SecurityRuleDto("compound",containerLimitMl=100,
            additionalContainerLimitMl=2000,additionalContainerCount=1)))
        assertEquals("?",assertNotNull(briefingQuickFacts(k(compound),"physical","ALC",flight,strings)).liquidsValue)
        val restricted=base.copy(securityRules=listOf(SecurityRuleDto("fast",queue="FAST_TRACK",containerLimitMl=2000)),
            wifiNetworks=listOf(WifiNetworkDto("lounge-only",terminal="all",zone="MIXED",isFree=true,loungeBranchId="lounge")))
        val result=assertNotNull(briefingQuickFacts(k(restricted),"physical","ALC",flight,strings))
        assertEquals("?",result.liquidsValue);assertEquals("?",result.wifiValue)
    }
    @Test fun waterNeedsCurrentCategoryClaimNotOnlyAnUnverifiedRecord() {
        val water=BriefingServiceDto("water",category="WATER_REFILL")
        assertEquals(emptyList(),verifiedWaterServices(base.copy(services=listOf(water))))
        assertEquals(listOf(water),verifiedWaterServices(base.copy(services=listOf(water),claims=listOf(BriefingClaimDto("water",listOf("category"),listOf("source"))))))
    }
    @Test fun departureWaterRequiresVerifiedFlowAndCorrectPhysicalTerminal() {
        val water = BriefingServiceDto("water", "p", "WATER_REFILL")
        val place = BriefingPlaceDto("p", airportId = "physical", terminal = "t1", flow = "DEPARTURES")
        val serviceClaim = BriefingClaimDto("water", listOf("category", "placeId"), listOf("source"))
        val placeClaim = BriefingClaimDto("p", listOf("flow", "terminal"), listOf("source"))
        val guide = base.copy(services = listOf(water), places = listOf(place), claims = listOf(serviceClaim, placeClaim))
        assertEquals(1, waterRefillDetails(guide, departureOnly = true).size)
        assertEquals(1, waterRefillDetails(guide, departureOnly = true, selectedTerminal = "t1").size)
        assertEquals(emptyList(), waterRefillDetails(guide, departureOnly = true, selectedTerminal = "t2"))
        for (flow in listOf("ARRIVALS", "TRANSIT", "MIXED", "UNKNOWN")) {
            val other = guide.copy(places = listOf(place.copy(flow = flow)))
            assertEquals(1, waterRefillDetails(other).size)
            assertEquals(emptyList(), waterRefillDetails(other, departureOnly = true))
        }
        assertEquals(emptyList(), waterRefillDetails(guide.copy(claims = listOf(serviceClaim, placeClaim.copy(evidenceIds = emptyList()))), departureOnly = true))
        assertEquals(emptyList(), waterRefillDetails(guide.copy(places = listOf(place.copy(airportId = "other"))), departureOnly = true))
    }
}
