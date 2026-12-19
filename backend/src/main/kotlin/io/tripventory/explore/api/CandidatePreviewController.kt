package io.tripventory.explore.api

import io.tripventory.explore.application.EditorialCandidateScores
import io.tripventory.explore.application.CandidatePreviewCatalogue
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.CandidatePreviewSnapshotDto
import io.tripventory.shared.api.EditorialSightDto
import io.tripventory.shared.api.SightScore
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.context.request.WebRequest
import java.util.UUID

@RestController
class CandidatePreviewController(
    private val currentUser: CurrentUserProvider,
    private val catalogue: CandidatePreviewCatalogue,
    private val editorialScores: EditorialCandidateScores,
    @Value("\${tripventory.explore.pilot-owner-user-id:}") ownerUserId: String = "",
) {
    private val pilotOwner = ownerUserId.trim().takeIf { it.isNotEmpty() }?.let {
        runCatching { UUID.fromString(it) }.getOrNull()?.takeIf { id -> id.toString().equals(it, ignoreCase = true) }
    }

    /** Access to the optional local personal TSV is opt-in and tied to the authenticated internal account. */
    @GetMapping("/api/v1/explore/candidate-preview/pilot-access")
    fun pilotAccess(): ResponseEntity<Boolean> {
        val userId = currentUser.requireUserId()
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(userId == pilotOwner)
    }

    /** Approved catalogue scores are visible to signed-in accounts, including unbound candidates. */
    @GetMapping("/api/v1/explore/candidate-preview/approved-scores")
    fun approvedScores(): ResponseEntity<Map<String, SightScore>> {
        currentUser.requireUserId()
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(editorialScores.current())
    }

    @GetMapping("/api/v1/explore/editorial-sights")
    fun officialSights(): ResponseEntity<List<EditorialSightDto>> {
        currentUser.requireUserId()
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(editorialScores.official(catalogue.snapshot))
    }

    @GetMapping("/api/v1/explore/candidate-preview")
    fun preview(request: WebRequest): ResponseEntity<CandidatePreviewSnapshotDto> {
        currentUser.requireUserId()
        val snapshot = catalogue.snapshot
        val etag = "\"${snapshot.revision}\""
        val cache = CacheControl.noStore()
        return if (request.checkNotModified(etag)) {
            ResponseEntity.status(304).eTag(etag).cacheControl(cache).build()
        } else {
            ResponseEntity.ok().eTag(etag).cacheControl(cache).body(snapshot)
        }
    }
}
