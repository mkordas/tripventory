package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/** Availability status for an external AI assistant ecosystem. */
@Serializable
enum class ConnectProviderAvailabilityDto {
    AVAILABLE,
    REGIONAL_LIMITED,
    EXPERIMENTAL,
    UNSUPPORTED
}

/** Provider descriptor returned by `GET /api/v1/connect/assistants`. */
@Serializable
data class ConnectProviderInfoDto(
    val id: String,
    val displayName: String,
    val availability: ConnectProviderAvailabilityDto,
    val supportsInteractiveUi: Boolean = false,
    val supportsOAuthDcr: Boolean = true,
    val supportsOAuthCimd: Boolean = false,
    val eligibilityNote: String? = null,
    val setupSteps: List<String> = emptyList(),
    val examplePrompts: List<String> = emptyList(),
    val docsUrl: String? = null
)

/** Human-readable permission scope descriptor. */
@Serializable
data class ConnectScopeInfoDto(
    val id: String,
    val category: String,
    val isWrite: Boolean
)

/** Active or revoked user-authorized AI assistant connection. */
@Serializable
data class ConnectConnectionDto(
    val id: String,
    val providerId: String,
    val displayName: String,
    val grantedScopes: List<String>,
    val status: String,
    val createdAt: String,
    val lastUsedAt: String? = null
)

/** Overview payload powering `Settings -> Connected AI assistants`. */
@Serializable
data class ConnectOverviewDto(
    val enabled: Boolean,
    val mcpServerUrl: String,
    val protocolVersion: String,
    val providers: List<ConnectProviderInfoDto>,
    val connections: List<ConnectConnectionDto>,
    val availableScopes: List<ConnectScopeInfoDto> = emptyList()
)

/** Confirmation returned after revoking an AI assistant connection. */
@Serializable
data class RevokeConnectionResponseDto(
    val connectionId: String,
    val status: String,
    val revokedTokens: Int
)
