package io.tripventory.identity.api

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.identity.application.UserProfileService
import io.tripventory.shared.api.ProfileDto
import io.tripventory.shared.api.UpdateProfileRequestDto
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** TV-378: the caller's own profile only; there is no user id in the path, so another user's profile is unreachable. */
@RestController
@RequestMapping("/api/v1/account/profile")
class ProfileController(
    private val currentUser: CurrentUserProvider,
    private val profiles: UserProfileService
) {
    @GetMapping
    fun get(): ResponseEntity<ProfileDto> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(profiles.get(currentUser.requireUserId()))

    @PutMapping
    fun put(@RequestBody request: UpdateProfileRequestDto): ResponseEntity<ProfileDto> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(profiles.update(currentUser.requireUserId(), request.firstName))
}
