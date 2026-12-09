package io.tripventory.activities.api

import io.tripventory.activities.application.ActivityTrashService
import io.tripventory.identity.CurrentUserProvider
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/v1/activities")
class ActivityTrashController(private val trash: ActivityTrashService, private val currentUser: CurrentUserProvider) {
    @GetMapping("/trash")
    fun list() = trash.list(currentUser.requireUserId())

    @PostMapping("/{id}/restore")
    fun restore(@PathVariable id: UUID) = trash.restore(currentUser.requireUserId(), id)
}
