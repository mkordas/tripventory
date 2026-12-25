package io.tripventory.compose.autovisit

import io.ktor.http.fromHttpToGmtDate
import io.tripventory.shared.explore.autovisit.VisitReceipt
import io.tripventory.shared.offline.AUTO_VISIT_CONSENT_MUTATION
import io.tripventory.shared.offline.PendingMutation
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Instant

@Serializable
internal data class ConsentEnvelope(val autoVisitConsent: ConsentPayload)

@Serializable
internal data class ConsentPayload(
    val epochId: String,
    val epochRevision: Long,
    val standingForeground: Boolean,
    val backgroundStartedAt: String? = null,
    val backgroundEndsAt: String? = null,
    val revokedAt: String? = null,
)

@Serializable
internal data class AutomaticVisitEnvelope(val visit: AutomaticVisitPayload)

@Serializable
internal data class AutomaticVisitPayload(
    val geoEntityId: String,
    val precision: String,
    val startsOn: String,
    val endsOn: String,
    val source: String,
    val autoVisitReceipt: ReceiptPayload,
)

/** `docs/api/AUTO_VISITS.md`. Deliberately has no field that could carry a coordinate. */
@Serializable
internal data class ReceiptPayload(
    val profileVersion: String,
    val consentEpochId: String,
    val consentEpochRevision: Long,
    val firstFixAt: String,
    val lastFixAt: String,
    val localDate: String,
    val zoneId: String,
    val independentFixCount: Int,
    val worstAccuracyM: Double,
    val trigger: AutoVisitTrigger,
    val detectionId: String,
    val deviceCreatedAt: String,
)

@Serializable
internal data class AppliedVisitResponse(
    val id: String? = null,
    val activityId: String? = null,
    val geoEntityId: String? = null,
    val startsOn: String? = null,
)

/**
 * True when a receipt was sealed by a device clock that runs ahead of the server's [serverDate] (HTTP `Date`, whole
 * seconds). The server refuses such times, but the same receipt becomes valid once its clock catches up.
 */
internal fun isAheadOfServer(mutation: PendingMutation, serverDate: String?): Boolean {
    val receipt = AutoVisitMutations.receiptOf(mutation)?.autoVisitReceipt ?: return false
    val serverMs = serverDate?.let { runCatching { it.fromHttpToGmtDate().timestamp }.getOrNull() } ?: return false
    val latest = listOf(receipt.deviceCreatedAt, receipt.lastFixAt)
        .mapNotNull { runCatching { Instant.parse(it).toEpochMilliseconds() }.getOrNull() }.maxOrNull() ?: return false
    return latest >= serverMs
}

internal object AutoVisitMutations {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

    private fun iso(epochMs: Long): String = Instant.fromEpochMilliseconds(epochMs).toString()

    fun consent(id: String, consent: AutoVisitConsent, nowMs: Long, revoked: Boolean = false): PendingMutation {
        val payload = ConsentPayload(
            epochId = consent.epochId,
            epochRevision = consent.revision,
            standingForeground = consent.foreground,
            backgroundStartedAt = consent.backgroundStartedAtMs?.let(::iso),
            backgroundEndsAt = consent.backgroundEndsAtMs?.let(::iso),
            revokedAt = if (revoked) iso(nowMs) else null,
        )
        return PendingMutation(
            clientMutationId = id,
            mutationType = AUTO_VISIT_CONSENT_MUTATION,
            payloadJson = json.encodeToString(ConsentEnvelope.serializer(), ConsentEnvelope(payload)),
            createdAtEpochMillis = nowMs,
        )
    }

    /** The detection ID doubles as the mutation ID, so any retry is recognised by both idempotency checks. */
    fun visit(
        detectionId: String,
        receipt: VisitReceipt,
        profileBundleVersion: String,
        consent: AutoVisitConsent,
        trigger: AutoVisitTrigger,
        zone: TimeZone,
        nowMs: Long,
    ): PendingMutation {
        val day = Instant.fromEpochMilliseconds(receipt.startedAtEpochMs).toLocalDateTime(zone).date.toString()
        val payload = AutomaticVisitPayload(
            geoEntityId = receipt.placeId,
            precision = "EXACT_DAY",
            startsOn = day,
            endsOn = day,
            source = "GPS_AUTOMATIC",
            autoVisitReceipt = ReceiptPayload(
                profileVersion = profileBundleVersion,
                consentEpochId = consent.epochId,
                consentEpochRevision = consent.revision,
                firstFixAt = iso(receipt.startedAtEpochMs),
                lastFixAt = iso(receipt.completedAtEpochMs),
                localDate = day,
                zoneId = zone.id,
                independentFixCount = receipt.insideFixCount,
                // The API accepts one metre or more; rounding up never claims better evidence than observed.
                worstAccuracyM = receipt.worstAccuracyM.coerceAtLeast(1.0),
                trigger = trigger,
                detectionId = detectionId,
                deviceCreatedAt = iso(nowMs),
            ),
        )
        return PendingMutation(
            clientMutationId = detectionId,
            mutationType = VISIT_CREATE,
            payloadJson = json.encodeToString(AutomaticVisitEnvelope.serializer(), AutomaticVisitEnvelope(payload)),
            createdAtEpochMillis = nowMs,
        )
    }

    fun receiptOf(mutation: PendingMutation): AutomaticVisitPayload? =
        if (mutation.mutationType != VISIT_CREATE) null
        else runCatching { json.decodeFromString(AutomaticVisitEnvelope.serializer(), mutation.payloadJson).visit }.getOrNull()
            ?.takeIf { it.source == "GPS_AUTOMATIC" }

    fun consentOf(mutation: PendingMutation): ConsentPayload? =
        if (mutation.mutationType != AUTO_VISIT_CONSENT_MUTATION) null
        else runCatching { json.decodeFromString(ConsentEnvelope.serializer(), mutation.payloadJson).autoVisitConsent }.getOrNull()

    fun applied(body: String): AppliedVisitResponse? =
        runCatching { json.decodeFromString(AppliedVisitResponse.serializer(), body) }.getOrNull()

    private const val VISIT_CREATE = "VISIT_CREATE"
}
