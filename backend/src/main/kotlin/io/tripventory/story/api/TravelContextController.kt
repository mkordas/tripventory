package io.tripventory.story.api

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.DismissInferredBaseRequestDto
import io.tripventory.shared.api.TravelBaseDto
import io.tripventory.shared.api.TravelContextDto
import io.tripventory.shared.api.UpdateTravelContextRequestDto
import io.tripventory.story.application.TravelContextService
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** Private Travel Context (OD-60); caller's own account only, never cached. */
@RestController
@RequestMapping("/api/v1/account/travel-context")
class TravelContextController(
    private val service: TravelContextService,
    private val currentUser: CurrentUserProvider
) {
    @GetMapping
    fun get(): ResponseEntity<TravelContextDto> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.get(currentUser.requireUserId()))

    @PutMapping("/birth")
    fun updateBirth(@RequestBody request: UpdateTravelContextRequestDto): ResponseEntity<TravelContextDto> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.updateBirth(currentUser.requireUserId(), request))

    @PostMapping("/bases")
    fun saveBase(@RequestBody request: TravelBaseDto): ResponseEntity<TravelContextDto> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.upsertBase(currentUser.requireUserId(), request))

    @DeleteMapping("/bases/{id}")
    fun deleteBase(@PathVariable id: UUID): ResponseEntity<TravelContextDto> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.deleteBase(currentUser.requireUserId(), id))

    @PostMapping("/suggested-bases/dismiss")
    fun dismissSuggestedBase(@RequestBody request: DismissInferredBaseRequestDto): ResponseEntity<TravelContextDto> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.dismissInferredBase(currentUser.requireUserId(), request))
}
