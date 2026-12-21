package io.tripventory.visits.api

import io.tripventory.visits.application.AutoVisitConsentEpochCommand
import io.tripventory.visits.domain.GpsAutoVisitTrigger
import io.tripventory.visits.domain.GpsAutomaticReceipt
import io.tripventory.visits.domain.VisitSource
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class AutoVisitConsentEpochRequest(
    val epochId: UUID,
    val epochRevision: Long,
    val standingForeground: Boolean = false,
    val backgroundStartedAt: Instant? = null,
    val backgroundEndsAt: Instant? = null,
    val revokedAt: Instant? = null,
) {
    fun toCommand() = AutoVisitConsentEpochCommand(
        epochId, epochRevision, standingForeground, backgroundStartedAt, backgroundEndsAt, revokedAt
    )
}

data class GpsAutomaticReceiptRequest(
    val profileVersion: String,
    val consentEpochId: UUID,
    val consentEpochRevision: Long,
    val firstFixAt: Instant,
    val lastFixAt: Instant,
    val localDate: LocalDate,
    val zoneId: String,
    @field:Min(3) val independentFixCount: Int,
    @field:Min(1) @field:Max(200) val worstAccuracyM: Double,
    val trigger: GpsAutoVisitTrigger,
    val detectionId: UUID,
    val deviceCreatedAt: Instant,
) {
    fun toDomain() = GpsAutomaticReceipt(
        profileVersion, consentEpochId, consentEpochRevision, firstFixAt, lastFixAt,
        localDate, zoneId, independentFixCount, worstAccuracyM, trigger, detectionId, deviceCreatedAt
    )
}