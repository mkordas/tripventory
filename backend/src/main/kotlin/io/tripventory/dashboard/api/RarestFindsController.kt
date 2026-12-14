package io.tripventory.dashboard.api

import io.tripventory.dashboard.application.RarestFindsService
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.RarestFindsDto
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/dashboard/rarest-finds")
class RarestFindsController(
    private val service: RarestFindsService,
    private val currentUser: CurrentUserProvider
) {
    @GetMapping
    fun read(@RequestHeader(name = "Accept-Language", required = false) language: String?): ResponseEntity<RarestFindsDto> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.read(currentUser.requireUserId(), language))
}
