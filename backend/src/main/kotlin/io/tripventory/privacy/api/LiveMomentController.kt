package io.tripventory.privacy.api

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.privacy.application.LiveMomentRecorder
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** Owner-only Undo endpoint for live moments (TV-1061). */
@RestController
@RequestMapping("/api/v1/live/moments")
class LiveMomentController(
    private val currentUser: CurrentUserProvider,
    private val recorder: LiveMomentRecorder,
) {
    @DeleteMapping("/{id}")
    fun delete(@PathVariable id: UUID): ResponseEntity<Void> {
        recorder.undo(currentUser.requireUserId(), id)
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build()
    }
}
