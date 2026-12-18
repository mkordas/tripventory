package io.tripventory.aviation.api

import io.tripventory.aviation.application.LostToTimeService
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.LostToTimeShelfDto
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** TV-347: the signed-in user's own pre-closure contacts with vaulted airports; never another user's flights. */
@RestController
@RequestMapping("/api/v1/airports/lost-to-time")
class LostToTimeController(private val service: LostToTimeService, private val currentUser: CurrentUserProvider) {
    @GetMapping
    fun shelf(): LostToTimeShelfDto = service.shelf(currentUser.requireUserId())
}
