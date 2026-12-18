package io.tripventory.explore.api

import io.tripventory.explore.application.CandidatePreviewCatalogue
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.CandidatePreviewSnapshotDto
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.context.request.WebRequest

@RestController
class CandidatePreviewController(
    private val currentUser: CurrentUserProvider,
    private val catalogue: CandidatePreviewCatalogue,
) {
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
