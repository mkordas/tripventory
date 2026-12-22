package io.tripventory.connect.api

import io.tripventory.connect.application.ConnectOAuthService
import io.tripventory.connect.domain.ConnectProperties
import io.tripventory.connect.domain.ConnectScope
import io.tripventory.connect.domain.MCP_PROTOCOL_VERSION
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.ConnectConnectionDto
import io.tripventory.shared.api.ConnectOverviewDto
import io.tripventory.shared.api.ConnectProviderAvailabilityDto
import io.tripventory.shared.api.ConnectProviderInfoDto
import io.tripventory.shared.api.ConnectScopeInfoDto
import io.tripventory.shared.api.RevokeConnectionResponseDto
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** First-party management endpoints powering `Settings -> Connected AI assistants`. */
@RestController
@RequestMapping("/api/v1/connect")
class ConnectManagementController(
    private val oauthService: ConnectOAuthService,
    private val properties: ConnectProperties,
    private val currentUser: CurrentUserProvider
) {
    @GetMapping("/assistants")
    fun overview(): ConnectOverviewDto {
        val userId = currentUser.requireUserId()
        val connections = oauthService.listConnections(userId).map {
            ConnectConnectionDto(
                id = it.id.toString(),
                providerId = it.providerId,
                displayName = it.displayName,
                grantedScopes = it.grantedScopes,
                status = it.status,
                createdAt = it.createdAt.toString(),
                lastUsedAt = it.lastUsedAt?.toString()
            )
        }
        return ConnectOverviewDto(
            enabled = properties.enabled,
            mcpServerUrl = properties.normalizedResource(),
            protocolVersion = MCP_PROTOCOL_VERSION,
            providers = providerCatalog(),
            connections = connections,
            availableScopes = ConnectScope.entries
                .filterNot { it == ConnectScope.OPENID || it == ConnectScope.EMAIL }
                .map { ConnectScopeInfoDto(id = it.value, category = it.category, isWrite = it.isWrite) }
        )
    }

    @DeleteMapping("/assistants/{connectionId}")
    fun revoke(@PathVariable connectionId: UUID): RevokeConnectionResponseDto {
        val userId = currentUser.requireUserId()
        val revokedTokens = oauthService.revokeConnection(userId, connectionId)
        return RevokeConnectionResponseDto(
            connectionId = connectionId.toString(),
            status = "REVOKED",
            revokedTokens = revokedTokens
        )
    }

    private fun providerCatalog(): List<ConnectProviderInfoDto> = listOf(
        ConnectProviderInfoDto(
            id = "chatgpt",
            displayName = "ChatGPT",
            availability = ConnectProviderAvailabilityDto.EXPERIMENTAL,
            supportsInteractiveUi = true,
            supportsOAuthDcr = true,
            supportsOAuthCimd = false,
            eligibilityNote = "Read-only integration preview. Browser sign-in and consent are not verified.",
            setupSteps = listOf(
                "Open ChatGPT settings and add a custom MCP server or plugin.",
                "Paste the Tripventory Connect server URL below.",
                "Sign in with your Tripventory account and approve the permissions you want to share."
            ),
            examplePrompts = listOf(
                "Which countries have I not visited yet?",
                "Analyze my Boeing 747 flight history.",
                "Find unvisited places with a Tripventory score above 9."
            ),
            docsUrl = "https://developers.openai.com/plugins/build/auth"
        ),
        ConnectProviderInfoDto(
            id = "claude",
            displayName = "Claude",
            availability = ConnectProviderAvailabilityDto.EXPERIMENTAL,
            supportsInteractiveUi = true,
            supportsOAuthDcr = true,
            supportsOAuthCimd = false,
            eligibilityNote = "Read-only integration preview. Browser sign-in and consent are not verified.",
            setupSteps = listOf(
                "Open Claude → Plugins / Connectors → Add custom connector.",
                "Paste the Tripventory Connect server URL and keep OAuth automatic registration enabled.",
                "Sign in and select which scopes to grant."
            ),
            examplePrompts = listOf(
                "Compare my travel statistics from the last three years.",
                "Which aviation achievements am I closest to completing?",
                "Create a draft itinerary maximizing new countries without rushed connections."
            ),
            docsUrl = "https://claude.com/resources/articles/interactive-tools-in-claude"
        ),
        ConnectProviderInfoDto(
            id = "gemini",
            displayName = "Google Gemini",
            availability = ConnectProviderAvailabilityDto.EXPERIMENTAL,
            supportsInteractiveUi = false,
            supportsOAuthDcr = true,
            supportsOAuthCimd = false,
            eligibilityNote = "Consumer Custom Apps require 18+, US region, a personal Google Account, and Gemini Apps Activity turned on. Gemini CLI and Enterprise work globally.",
            setupSteps = listOf(
                "On gemini.google.com, open Settings → Personal Intelligence → Connected Apps.",
                "Under Custom apps, choose Add a custom app and paste the server URL below.",
                "Click Next, review permissions, and approve access."
            ),
            examplePrompts = listOf(
                "Recommend five spectacular destinations for a long weekend.",
                "Summarize my upcoming flights.",
                "Build my annual Travel Wrapped summary from real Tripventory stats."
            ),
            docsUrl = "https://support.google.com/gemini/answer/17209137"
        )
    )
}
