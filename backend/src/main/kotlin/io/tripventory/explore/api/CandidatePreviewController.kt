package io.tripventory.explore.api

import io.tripventory.explore.application.CandidatePreviewCatalogue
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.CandidatePreviewSnapshotDto
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class CandidatePreviewController(
    private val currentUser: CurrentUserProvider,
    private val catalogue: CandidatePreviewCatalogue,
) {
    @GetMapping("/api/v1/explore/candidate-preview")
    fun preview(): ResponseEntity<CandidatePreviewSnapshotDto> {
        currentUser.requireUserId()
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(catalogue.snapshot)
    }
}
