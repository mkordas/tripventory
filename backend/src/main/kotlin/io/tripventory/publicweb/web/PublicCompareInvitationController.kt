package io.tripventory.publicweb.web

import io.tripventory.publicweb.compare.CreateCompareInvitationOutcome
import io.tripventory.publicweb.compare.PublicCompareInvitationService
import io.tripventory.publicweb.compare.RevokeInvitationOutcome
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

data class CreateCompareInviteRequest(
    val countryKeys: List<String> = emptyList(),
    val definition: String = "UN_193",
    val ttlDays: Long? = null,
    val clientOperationId: String? = null,
)

data class ResolveCompareInviteRequest(
    val shareToken: String = "",
)

data class RevokeCompareInviteRequest(
    val shareToken: String = "",
    val manageToken: String = "",
)

data class StatusCompareInvitesRequest(
    val shareTokens: List<String> = emptyList(),
)

/**
 * Anonymous, revocable Compare Our Worlds invitation API (A3/A4).
 *
 * All operations use POST JSON bodies so tokens never appear in URLs, query strings,
 * referrers, or access-log paths. Every response is strictly `no-store, private`,
 * `noindex, nofollow`, and `Referrer-Policy: no-referrer`.
 */
@RestController
@RequestMapping("/api/v1/public/compare-invitations")
class PublicCompareInvitationController(
    private val service: PublicCompareInvitationService,
) {
    @PostMapping(consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun create(@RequestBody req: CreateCompareInviteRequest): ResponseEntity<Map<String, Any?>> {
        if (req.countryKeys.isEmpty() || req.countryKeys.size > PublicCompareInvitationService.MAX_COUNTRIES) {
            return privateResponse(HttpStatus.BAD_REQUEST, mapOf("error" to "invalid_country_count"))
        }
        return try {
            when (val outcome = service.createWithIdempotency(req.countryKeys, req.definition, req.ttlDays, req.clientOperationId)) {
                is CreateCompareInvitationOutcome.Created -> {
                    val created = outcome.created
                    privateResponse(
                        HttpStatus.CREATED,
                        mapOf(
                            "duplicate" to false,
                            "shareToken" to created.shareToken,
                            "manageToken" to created.manageToken,
                            "definition" to created.definition,
                            "count" to created.count,
                            "expiresAt" to created.expiresAt.toString(),
                        ),
                    )
                }
                is CreateCompareInvitationOutcome.DuplicateReplay -> privateResponse(
                    HttpStatus.OK,
                    mapOf(
                        "duplicate" to true,
                        "shareToken" to null,
                        "manageToken" to null,
                        "definition" to outcome.definition,
                        "count" to outcome.count,
                        "expiresAt" to outcome.expiresAt.toString(),
                    ),
                )
                CreateCompareInvitationOutcome.PayloadConflict -> privateResponse(
                    HttpStatus.CONFLICT,
                    mapOf("error" to "operation_payload_conflict"),
                )
            }
        } catch (ex: IllegalArgumentException) {
            val code = if (ex.message == "invalid_operation_id") "invalid_operation_id" else "invalid_country_keys"
            privateResponse(HttpStatus.BAD_REQUEST, mapOf("error" to code))
        }
    }

    @PostMapping("/resolve", consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun resolve(@RequestBody req: ResolveCompareInviteRequest): ResponseEntity<Map<String, Any?>> {
        val resolved = service.resolve(req.shareToken)
            ?: return privateResponse(HttpStatus.NOT_FOUND, mapOf("error" to "invitation_unavailable"))
        return privateResponse(
            HttpStatus.OK,
            mapOf(
                "definition" to resolved.definition,
                "countryKeys" to resolved.countryKeys,
                "expiresAt" to resolved.expiresAt.toString(),
            )
        )
    }

    @PostMapping("/status", consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun status(@RequestBody req: StatusCompareInvitesRequest): ResponseEntity<Map<String, Any?>> {
        if (req.shareTokens.size > PublicCompareInvitationService.MAX_STATUS_BATCH) {
            return privateResponse(
                HttpStatus.BAD_REQUEST,
                mapOf(
                    "error" to "status_batch_limit_exceeded",
                    "maxBatchSize" to PublicCompareInvitationService.MAX_STATUS_BATCH,
                    "received" to req.shareTokens.size,
                ),
            )
        }
        val result = service.checkShareTokenStatuses(req.shareTokens)
        return privateResponse(
            HttpStatus.OK,
            mapOf(
                "maxBatchSize" to PublicCompareInvitationService.MAX_STATUS_BATCH,
                "checkedTokens" to result.checkedTokens,
                "activeTokens" to result.activeTokens,
                "inactiveTokens" to result.inactiveTokens,
            ),
        )
    }

    @PostMapping("/revoke", consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun revoke(@RequestBody req: RevokeCompareInviteRequest): ResponseEntity<Void> =
        when (service.revoke(req.shareToken, req.manageToken)) {
            RevokeInvitationOutcome.Revoked -> ResponseEntity.noContent()
                .cacheControl(CacheControl.noStore().cachePrivate())
                .header("Referrer-Policy", "no-referrer")
                .header("X-Robots-Tag", "noindex, nofollow")
                .build()
            RevokeInvitationOutcome.Forbidden -> ResponseEntity.status(HttpStatus.FORBIDDEN)
                .cacheControl(CacheControl.noStore().cachePrivate())
                .header("Referrer-Policy", "no-referrer")
                .header("X-Robots-Tag", "noindex, nofollow")
                .build()
            RevokeInvitationOutcome.NotFound -> ResponseEntity.status(HttpStatus.NOT_FOUND)
                .cacheControl(CacheControl.noStore().cachePrivate())
                .header("Referrer-Policy", "no-referrer")
                .header("X-Robots-Tag", "noindex, nofollow")
                .build()
        }

    private fun privateResponse(status: HttpStatus, body: Map<String, Any?>): ResponseEntity<Map<String, Any?>> =
        ResponseEntity.status(status)
            .cacheControl(CacheControl.noStore().cachePrivate())
            .header("Referrer-Policy", "no-referrer")
            .header("X-Robots-Tag", "noindex, nofollow")
            .body(body)
}
