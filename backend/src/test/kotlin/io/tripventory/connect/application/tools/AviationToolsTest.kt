package io.tripventory.connect.application.tools

import tools.jackson.databind.ObjectMapper
import io.tripventory.connect.domain.ConnectPrincipal
import io.tripventory.connect.domain.ConnectProperties
import io.tripventory.connect.domain.ConnectScope
import io.tripventory.geography.api.AirportDirectoryItemResponse
import io.tripventory.geography.api.AirportProfileResponse
import io.tripventory.geography.application.AirportIntelligenceService
import io.tripventory.geography.application.AirportKnowledgeService
import io.tripventory.shared.api.AirportFactDto
import io.tripventory.shared.api.AirportKnowledgeDto
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

class AviationToolsTest {
    private val fixedInstant = Instant.parse("2026-12-23T12:00:00Z")
    private val fixedDate = LocalDate.of(2026, 12, 23)
    private val clock = Clock.fixed(fixedInstant, ZoneOffset.UTC)
    private val principal = ConnectPrincipal(
        userId = UUID.randomUUID(),
        connectionId = UUID.randomUUID(),
        clientId = "test-client",
        providerId = "google",
        audience = "https://api.tripventory.app/mcp",
        scopes = setOf(ConnectScope.DISCOVERY_READ.value),
    )

    private fun airportProfile(id: UUID, lifecycleStatus: String, iata: String = "SIN"): AirportProfileResponse =
        AirportProfileResponse(
            airport = AirportDirectoryItemResponse(
                geoEntityId = id,
                sourceIdent = "WSSS",
                iataCode = iata,
                icaoCode = "WSSS",
                name = "Singapore Changi Airport",
                cityName = "Singapore",
                countryName = "Singapore",
                latitude = 1.3592,
                longitude = 103.9894,
                lifecycleStatus = lifecycleStatus,
                timeZoneId = "Asia/Singapore",
                websiteUrl = null,
                wikipediaUrl = null,
            ),
            mapUrl = null,
            weather = null,
            flightBoard = null,
        )

    @Test
    fun `forwards locale and includes knowledge facts when airportId matches ACTIVE airport`() {
        val id = UUID.randomUUID()
        val intelligence = mock(AirportIntelligenceService::class.java)
        val knowledge = mock(AirportKnowledgeService::class.java)
        val fact = AirportFactDto("CITY_RAIL_LINK", "YES", listOf("https://example.test/rail"), "2026-12-20", stale = false)
        `when`(intelligence.profile("SIN", "pl")).thenReturn(airportProfile(id, "ACTIVE"))
        `when`(knowledge.knowledge("SIN", fixedDate, "pl")).thenReturn(AirportKnowledgeDto(listOf(fact), id.toString()))

        val tool = GetAirportProfileTool(intelligence, knowledge, ConnectProperties(), ObjectMapper(), clock)
        val result = tool.execute(principal, mapOf("code" to "sin", "locale" to "pl"))

        @Suppress("UNCHECKED_CAST")
        val facts = (result.structuredContent as Map<*, *>)["knowledgeFacts"] as List<AirportFactDto>
        assertEquals(listOf(fact), facts)
    }

    @Test
    fun `suppresses knowledge facts when airportId does not match physical airport`() {
        val id = UUID.randomUUID()
        val otherId = UUID.randomUUID()
        val intelligence = mock(AirportIntelligenceService::class.java)
        val knowledge = mock(AirportKnowledgeService::class.java)
        val fact = AirportFactDto("CITY_RAIL_LINK", "YES", listOf("https://example.test/rail"), "2026-12-20", stale = false)
        `when`(intelligence.profile("SIN", "en")).thenReturn(airportProfile(id, "ACTIVE"))
        `when`(knowledge.knowledge("SIN", fixedDate, "en")).thenReturn(AirportKnowledgeDto(listOf(fact), otherId.toString()))

        val tool = GetAirportProfileTool(intelligence, knowledge, ConnectProperties(), ObjectMapper(), clock)
        val result = tool.execute(principal, mapOf("code" to "SIN"))

        @Suppress("UNCHECKED_CAST")
        val facts = (result.structuredContent as Map<*, *>)["knowledgeFacts"] as List<AirportFactDto>
        assertTrue(facts.isEmpty())
    }

    @Test
    fun `skips knowledge lookup for non-ACTIVE airports`() {
        val id = UUID.randomUUID()
        val intelligence = mock(AirportIntelligenceService::class.java)
        val knowledge = mock(AirportKnowledgeService::class.java)
        `when`(intelligence.profile("SIN", "en")).thenReturn(airportProfile(id, "CLOSED"))

        val tool = GetAirportProfileTool(intelligence, knowledge, ConnectProperties(), ObjectMapper(), clock)
        val result = tool.execute(principal, mapOf("code" to "SIN"))

        verifyNoInteractions(knowledge)
        @Suppress("UNCHECKED_CAST")
        val facts = (result.structuredContent as Map<*, *>)["knowledgeFacts"] as List<AirportFactDto>
        assertTrue(facts.isEmpty())
    }
}
