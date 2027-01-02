package io.tripventory.dashboard.api

import io.tripventory.dashboard.application.TravelFingerprintService
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.TravelFingerprintDto
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** The signed-in traveller's own countries only; there is no owner parameter to pass. */
@RestController
@RequestMapping("/api/v1/dashboard/travel-fingerprint")
class TravelFingerprintController(
    private val service: TravelFingerprintService,
    private val currentUser: CurrentUserProvider,
) {
    @GetMapping
    fun read(@RequestHeader(name = "Accept-Language", required = false) language: String?): ResponseEntity<TravelFingerprintDto> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.read(currentUser.requireUserId(), language))
}
