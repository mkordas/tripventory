package io.tripventory.shared.api

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConnectApiModelsTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `ConnectOverviewDto round-trips cleanly across providers and connections`() {
        val original = ConnectOverviewDto(
            enabled = true,
            mcpServerUrl = "https://api.tripventory.app/mcp",
            protocolVersion = "2025-11-25",
            providers = listOf(
                ConnectProviderInfoDto(
                    id = "chatgpt",
                    displayName = "ChatGPT",
                    availability = ConnectProviderAvailabilityDto.AVAILABLE,
                    supportsInteractiveUi = true,
                    supportsOAuthDcr = true,
                    supportsOAuthCimd = true,
                    setupSteps = listOf("Paste URL", "Approve OAuth"),
                    examplePrompts = listOf("Which countries have I not visited yet?")
                ),
                ConnectProviderInfoDto(
                    id = "gemini",
                    displayName = "Google Gemini",
                    availability = ConnectProviderAvailabilityDto.REGIONAL_LIMITED,
                    eligibilityNote = "US, 18+, personal account"
                )
            ),
            connections = listOf(
                ConnectConnectionDto(
                    id = "conn-1",
                    providerId = "claude",
                    displayName = "Claude",
                    grantedScopes = listOf("profile:read", "travel:read"),
                    status = "ACTIVE",
                    createdAt = "2026-12-22T10:00:00Z",
                    lastUsedAt = "2026-12-22T10:05:00Z"
                )
            )
        )
        val encoded = json.encodeToString(ConnectOverviewDto.serializer(), original)
        val decoded = json.decodeFromString(ConnectOverviewDto.serializer(), encoded)
        assertEquals(original, decoded)
        assertTrue(encoded.contains("REGIONAL_LIMITED"))
    }
}
