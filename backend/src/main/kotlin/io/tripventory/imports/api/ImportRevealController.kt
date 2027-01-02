package io.tripventory.imports.api

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.imports.application.ImportRevealService
import io.tripventory.shared.api.ImportRevealDto
import org.springframework.http.HttpHeaders
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/**
 * Post-import World Reveal summary endpoint (`TV-255`).
 * Works uniformly for both CSV and `.ics` flight import batches.
 */
@RestController
@RequestMapping("/api/v1/imports/flights")
class ImportRevealController(
    private val revealService: ImportRevealService,
    private val currentUser: CurrentUserProvider
) {
    @GetMapping("/{batchId}/reveal")
    fun reveal(
        @PathVariable batchId: UUID,
        @RequestHeader(value = HttpHeaders.ACCEPT_LANGUAGE, required = false, defaultValue = "en") acceptLanguage: String
    ): ImportRevealDto = revealService.reveal(currentUser.requireUserId(), batchId, acceptLanguage)
}


/** Current-owner read only; all proof is recomputed on the authoritative server. */
@RestController
@RequestMapping("/api/v1/imports/flights/confirmed-change")
class ConfirmedChangeReviewController(
    private val capture: io.tripventory.imports.application.ConfirmedChangeCapture,
    private val currentUser: CurrentUserProvider,
) {
    @org.springframework.web.bind.annotation.PostMapping("/revalidate")
    fun revalidate(@org.springframework.web.bind.annotation.RequestBody request: io.tripventory.shared.api.ConfirmedChangeReviewRequest):
        io.tripventory.shared.api.ConfirmedChangeReviewDto = capture.revalidate(currentUser.requireUserId(), request.keys)
}
