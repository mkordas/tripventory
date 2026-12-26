package io.tripventory.privacy.api

import io.tripventory.backend.abuse.AbuseLimitFilter
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.privacy.application.LiveLinkService
import io.tripventory.shared.api.IssueLiveLinkRequestDto
import io.tripventory.shared.api.IssuedLiveLinkDto
import io.tripventory.shared.api.PublicLivePageDto
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
class LiveLinkController(
    private val currentUser: CurrentUserProvider,
    private val service: LiveLinkService,
) {
    @PostMapping("/api/v1/sharing/circles/{id}/links")
    fun issue(@PathVariable id: UUID, @RequestBody request: IssueLiveLinkRequestDto): ResponseEntity<IssuedLiveLinkDto> =
        secured(HttpStatus.CREATED).body(service.issue(currentUser.requireUserId(), id, request.expiresAt))

    @DeleteMapping("/api/v1/sharing/links/{id}")
    fun revoke(@PathVariable id: UUID): ResponseEntity<Void> {
        service.revoke(currentUser.requireUserId(), id)
        return secured(HttpStatus.NO_CONTENT).build()
    }

    @GetMapping(AbuseLimitFilter.LIVE_PATH)
    fun read(request: HttpServletRequest): ResponseEntity<PublicLivePageDto> {
        val token = request.getHeaders(AbuseLimitFilter.LIVE_HEADER).asSequence().singleOrNull().orEmpty()
        val page = service.read(
            token, request.getParameter("since"), request.getParameterValues("detail")?.singleOrNull() == "true",
            if (request.getHeader("Accept-Language") == null) "en" else request.locale.language,
        ) ?: return secured(HttpStatus.NOT_FOUND).build()
        return secured(HttpStatus.OK).body(page)
    }

    private fun secured(status: HttpStatus) = ResponseEntity.status(status).cacheControl(CacheControl.noStore())
        .header("X-Robots-Tag", "noindex")
        .header("Referrer-Policy", "no-referrer")
        .header("Content-Security-Policy", "default-src 'self'")
}
