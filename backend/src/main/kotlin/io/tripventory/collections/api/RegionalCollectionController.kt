package io.tripventory.collections.api

import io.tripventory.collections.application.RegionalCollectionService
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.RegionalCollectionDto
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

@RestController
class RegionalCollectionController(
    private val collections: RegionalCollectionService,
    private val currentUser: CurrentUserProvider,
) {
    @GetMapping("/api/v1/collections/regional/{code:[a-zA-Z0-9_-]{1,64}}")
    fun read(@PathVariable code: String): ResponseEntity<RegionalCollectionDto> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(collections.read(currentUser.requireUserId(), code))
}
