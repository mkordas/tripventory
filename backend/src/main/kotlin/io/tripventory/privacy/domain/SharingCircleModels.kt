package io.tripventory.privacy.domain

import io.tripventory.shared.livemoments.LiveConsentKind
import java.time.Instant
import java.util.UUID

data class SharingCircleRecord(
    val id: UUID,
    val userId: UUID,
    val name: String,
    val createdAt: Instant,
)

data class CircleConsentRecord(
    val id: UUID,
    val circleId: UUID,
    val kind: LiveConsentKind,
    val grantedAt: Instant,
    val expiresAt: Instant,
)
