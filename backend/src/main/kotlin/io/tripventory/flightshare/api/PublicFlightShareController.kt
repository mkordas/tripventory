package io.tripventory.flightshare.api

import io.tripventory.flightshare.application.GuestFlightShareHtmlRenderer
import io.tripventory.flightshare.application.GuestFlightShareService
import io.tripventory.shared.api.GuestJoinRequestDto
import io.tripventory.shared.api.GuestJoinResponseDto
import io.tripventory.shared.api.PublicFlightShareDto
import jakarta.servlet.http.HttpServletRequest
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.CacheControl
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController

/**
 * Unauthenticated guest web and public API endpoints for Fly Together.
 * Always emits `Cache-Control: no-store`, `X-Robots-Tag: noindex, nofollow`, `Referrer-Policy: no-referrer`.
 */
@RestController
class PublicFlightShareController(
    private val service: GuestFlightShareService,
    private val htmlRenderer: GuestFlightShareHtmlRenderer,
    @Value("\${tripventory.web-base-url:}") private val webBaseUrl: String = "",
) {
    /** Mobile-first standalone HTML guest page (`/f/{token}`). Safe for crawlers (zero side effects). */
    @GetMapping("/f/{token}", produces = [MediaType.TEXT_HTML_VALUE])
    fun guestPage(
        @PathVariable token: String,
        @RequestHeader(name = HttpHeaders.ACCEPT_LANGUAGE, required = false) acceptLanguage: String?,
        request: HttpServletRequest,
    ): ResponseEntity<String> {
        val guest = request.getHeader("Tripventory-Guest-Token")
        val current = service.getPublicShare(token, guest)
        val share = when {
            guest == null -> current
            current.guestRole == null -> PublicFlightShareDto(false, "UNAVAILABLE")
            else -> current.copy(legs = current.legs.filter { it.legId in current.acceptedLegIds })
        }
        val cardOnly = request.getHeader("Tripventory-Card") == "1"
        // A live subscription ending normally has no further content. Direct navigation still gets 404.
        if (cardOnly && !share.available) return secured(HttpStatus.NO_CONTENT).build()
        val status = if (share.available) HttpStatus.OK else HttpStatus.NOT_FOUND
        val base = webBaseUrl.ifBlank { "${request.scheme}://${request.serverName}${if (request.serverPort in setOf(80, 443)) "" else ":${request.serverPort}"}" }
        val html = htmlRenderer.render(
            token, share, acceptLanguage, base,
            cardOnly = cardOnly,
        )
        return secured(status)
            .contentType(MediaType.parseMediaType("text/html;charset=UTF-8"))
            .header("Content-Security-Policy", "default-src 'self'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src 'self' data:")
            .body(html)
    }

    /** Public JSON payload for guest page or deep-linked app preview. Zero side effects. */
    @GetMapping("/api/v1/public/flights/{token}")
    fun publicJson(
        @PathVariable token: String,
        @RequestHeader(name = "Tripventory-Guest-Token", required = false) guestToken: String?,
    ): ResponseEntity<PublicFlightShareDto> {
        val share = service.getPublicShare(token, guestToken)
        return secured(if (share.available) HttpStatus.OK else HttpStatus.NOT_FOUND).body(share)
    }

    /** Explicit guest follow or lightweight guest join (`verified = false`). */
    @PostMapping("/api/v1/public/flights/{token}/guest-join")
    fun guestJoin(
        @PathVariable token: String,
        @RequestBody request: GuestJoinRequestDto,
        @RequestHeader(name = "Tripventory-Guest-Token", required = false) guestToken: String? = null,
    ): ResponseEntity<GuestJoinResponseDto> =
        secured(HttpStatus.CREATED).body(service.guestJoin(token, request, guestToken))

    /** Explicit guest leave. */
    @DeleteMapping("/api/v1/public/flights/{token}/guest-join")
    fun guestLeave(
        @PathVariable token: String,
        @RequestHeader(name = "Tripventory-Guest-Token", required = false) guestToken: String?,
    ): ResponseEntity<Void> {
        service.guestLeave(token, guestToken)
        return secured(HttpStatus.NO_CONTENT).build()
    }

    /** Booking-free RFC 5545 `.ics` export for guests and observers. */
    @GetMapping("/api/v1/public/flights/{token}/calendar.ics", produces = ["text/calendar"])
    fun guestCalendar(
        @PathVariable token: String,
        @RequestHeader(name = "Tripventory-Guest-Token", required = false) guestToken: String? = null,
        @org.springframework.web.bind.annotation.RequestParam(name = "legIds", required = false) legIds: String? = null,
    ): ResponseEntity<String> {
        val requested = legIds?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        val ics = service.buildPublicCalendarIcs(token, guestToken, requested) ?: return secured(HttpStatus.NOT_FOUND).build()
        return secured(HttpStatus.OK)
            .contentType(MediaType.parseMediaType("text/calendar;charset=UTF-8"))
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("tripventory-flight.ics").build().toString())
            .body(ics)
    }

    private fun secured(status: HttpStatus) = ResponseEntity.status(status)
        .cacheControl(CacheControl.noStore())
        .header("X-Robots-Tag", "noindex, nofollow")
        .header("Referrer-Policy", "no-referrer")
}
