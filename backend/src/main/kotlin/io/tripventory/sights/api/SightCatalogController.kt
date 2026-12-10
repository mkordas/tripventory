package io.tripventory.sights.api

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.api.TopSightsProgressDto
import io.tripventory.sights.application.SightCatalogService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/sights")
class SightCatalogController(
    private val service: SightCatalogService,
    private val currentUser: CurrentUserProvider
) {
    @GetMapping("/top-1000/progress")
    fun top1000Progress(): TopSightsProgressDto =
        service.topSightsProgress(currentUser.requireUserId())

    @GetMapping("/top-1000")
    fun top1000(
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?
    ): List<SightCatalogItemDto> =
        service.top1000(currentUser.requireUserId(), acceptLanguage)

    /** The UNESCO World Heritage set with the caller's collected state, ranked by UNESCO id (TV-294). */
    @GetMapping("/unesco")
    fun unesco(
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?
    ): List<SightCatalogItemDto> =
        service.unescoSet(currentUser.requireUserId(), acceptLanguage)
}
