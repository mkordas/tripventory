package io.tripventory.privacy.api

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.privacy.application.PrivacyService
import io.tripventory.shared.api.CreateRedactedSnapshotRequestDto
import io.tripventory.shared.api.CreatedRedactedSnapshotDto
import io.tripventory.shared.api.PrivacyScopeDto
import io.tripventory.shared.api.PrivacySettingsResponseDto
import io.tripventory.shared.api.UpdatePrivacyScopeRequestDto
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/v1/privacy")
class PrivacyController(
    private val currentUser: CurrentUserProvider,
    private val service: PrivacyService
) {
    @GetMapping
    fun getSettings(): ResponseEntity<PrivacySettingsResponseDto> {
        val userId = currentUser.requireUserId()
        return ResponseEntity.ok()
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .body(service.getSettings(userId))
    }

    @PutMapping("/scopes/{scope}")
    fun updateScope(
        @PathVariable scope: String,
        @RequestBody request: UpdatePrivacyScopeRequestDto
    ): ResponseEntity<PrivacySettingsResponseDto> {
        val userId = currentUser.requireUserId()
        val parsedScope = runCatching { PrivacyScopeDto.valueOf(scope.trim().uppercase()) }
            .getOrElse { throw IllegalArgumentException("Unknown privacy scope '$scope'.") }
        return ResponseEntity.ok()
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .body(service.updateScope(userId, parsedScope, request.visibility))
    }

    @PostMapping("/snapshots")
    fun createSnapshot(
        @RequestBody request: CreateRedactedSnapshotRequestDto,
        @RequestParam(name = "timeZone", required = false) timeZone: String?,
        @RequestHeader(name = HttpHeaders.ACCEPT_LANGUAGE, required = false) acceptLanguage: String?
    ): ResponseEntity<CreatedRedactedSnapshotDto> {
        val userId = currentUser.requireUserId()
        val created = service.createRedactedSnapshot(
            userId = userId,
            request = request,
            timeZoneId = timeZone,
            acceptLanguage = acceptLanguage
        )
        return ResponseEntity.status(HttpStatus.CREATED)
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .header(HttpHeaders.PRAGMA, "no-cache")
            .body(created)
    }

    /** Studio cannot use the legacy endpoint that intentionally opts in from Settings. */
    @PostMapping("/snapshots/wrapped-studio")
    fun createWrappedStudioSnapshot(
        @RequestBody request: CreateRedactedSnapshotRequestDto,
        @RequestParam(name = "timeZone", required = false) timeZone: String?,
        @RequestHeader(name = HttpHeaders.ACCEPT_LANGUAGE, required = false) acceptLanguage: String?
    ): ResponseEntity<CreatedRedactedSnapshotDto> {
        require(request.scope == PrivacyScopeDto.WRAPPED_SUMMARY) { "Wrapped Studio can share only its summary." }
        val created = service.createRedactedSnapshot(
            currentUser.requireUserId(), request, timeZone, acceptLanguage, requireExistingConsent = true
        )
        return ResponseEntity.status(HttpStatus.CREATED)
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .header(HttpHeaders.PRAGMA, "no-cache")
            .body(created)
    }

    @DeleteMapping("/snapshots/{snapshotId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun revokeSnapshot(@PathVariable snapshotId: UUID) {
        val userId = currentUser.requireUserId()
        service.revokeSnapshot(userId, snapshotId)
    }
}
