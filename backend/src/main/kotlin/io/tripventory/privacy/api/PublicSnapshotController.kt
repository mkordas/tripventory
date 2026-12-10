package io.tripventory.privacy.api

import io.tripventory.common.NotFoundException
import io.tripventory.privacy.application.PrivacyService
import io.tripventory.shared.api.PublicRedactedSnapshotDto
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * Unauthenticated read-only endpoint for revocable, pre-aggregated redacted snapshot links (OD-07).
 * Always returns 404 for unknown, revoked, expired, or `ONLY_ME`-blocked tokens.
 */
@RestController
@RequestMapping("/api/v1/public/snapshots")
class PublicSnapshotController(
    private val service: PrivacyService
) {
    @GetMapping("/{token}")
    fun getPublicSnapshot(@PathVariable token: String): ResponseEntity<PublicRedactedSnapshotDto> {
        val payload = service.resolvePublicSnapshot(token)
            ?: throw NotFoundException("Shared snapshot is unavailable.")
        return ResponseEntity.ok()
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .header(HttpHeaders.PRAGMA, "no-cache")
            .header("X-Robots-Tag", "noindex, nofollow")
            .body(payload)
    }
}
