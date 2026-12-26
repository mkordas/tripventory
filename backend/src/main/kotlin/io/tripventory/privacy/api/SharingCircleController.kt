package io.tripventory.privacy.api

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.privacy.application.SharingCircleService
import io.tripventory.shared.api.CircleConsentDto
import io.tripventory.shared.api.CreateSharingCircleRequestDto
import io.tripventory.shared.api.GrantCircleConsentRequestDto
import io.tripventory.shared.api.UpdateCircleConsentExpiryRequestDto
import io.tripventory.shared.api.SharingCircleDto
import io.tripventory.shared.api.SharingCirclesResponseDto
import io.tripventory.shared.livemoments.LiveConsentKind
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** Owner-only management of sharing circles and live-sharing consent (TV-1051). */
@RestController
@RequestMapping("/api/v1/sharing")
class SharingCircleController(
    private val currentUser: CurrentUserProvider,
    private val service: SharingCircleService,
) {
    @GetMapping("/circles")
    fun circles(): ResponseEntity<SharingCirclesResponseDto> = ok(service.circles(currentUser.requireUserId()))

    @PostMapping("/circles")
    fun create(@RequestBody request: CreateSharingCircleRequestDto): ResponseEntity<SharingCircleDto> =
        ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
            .body(service.createCircle(currentUser.requireUserId(), request.name))

    @DeleteMapping("/circles/{circleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@PathVariable circleId: UUID) = service.deleteCircle(currentUser.requireUserId(), circleId)

    @PutMapping("/circles/{circleId}/consents/{kind}")
    fun grant(
        @PathVariable circleId: UUID,
        @PathVariable kind: String,
        @RequestBody(required = false) request: GrantCircleConsentRequestDto?,
    ): ResponseEntity<CircleConsentDto> =
        ok(service.grantConsent(currentUser.requireUserId(), circleId, parseKind(kind), request?.expiresAt))

    @PutMapping("/circles/{circleId}/consent-expiry")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun updateActiveExpiry(@PathVariable circleId: UUID, @RequestBody request: UpdateCircleConsentExpiryRequestDto) =
        service.updateActiveExpiry(currentUser.requireUserId(), circleId, request.expiresAt, request.expectedActive)

    @DeleteMapping("/circles/{circleId}/consents/{kind}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun revoke(@PathVariable circleId: UUID, @PathVariable kind: String) =
        service.revokeConsent(currentUser.requireUserId(), circleId, parseKind(kind))

    @PostMapping("/revoke-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun revokeAll() = service.revokeAll(currentUser.requireUserId())

    private fun parseKind(kind: String): LiveConsentKind =
        LiveConsentKind.entries.firstOrNull { it.name == kind } ?: throw IllegalArgumentException("Unknown consent kind.")

    private fun <T : Any> ok(body: T): ResponseEntity<T> = ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body)
}
