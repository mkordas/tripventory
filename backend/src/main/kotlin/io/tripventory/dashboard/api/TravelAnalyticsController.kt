package io.tripventory.dashboard.api

import io.tripventory.dashboard.application.TravelAnalyticsReadService
import io.tripventory.dashboard.application.analyticsZone
import io.tripventory.dashboard.application.parseAnalyticsPeriod
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.common.NotFoundException
import org.springframework.web.bind.annotation.ModelAttribute
import jakarta.servlet.http.HttpServletRequest
import io.tripventory.shared.api.TravelAnalyticsItemsDto
import io.tripventory.shared.api.TravelAnalyticsPeriodRequest
import io.tripventory.shared.domain.analytics.AnalyticsItemKind
import io.tripventory.shared.domain.analytics.AnalyticsStatus
import tools.jackson.databind.ObjectMapper
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.security.MessageDigest

/** Authenticated period reads; the ETag hashes the exact JSON response bytes, not source timestamps. */
@RestController
@RequestMapping("/api/v1/dashboard/analytics")
class TravelAnalyticsController(private val reads: TravelAnalyticsReadService, private val currentUser: CurrentUserProvider,
    private val objectMapper: ObjectMapper) {
    /** Both reads have an implicit owner. Never silently accept a supplied record or owner ID. */
    @ModelAttribute
    fun checkScope(request: HttpServletRequest) {
        if (request.parameterMap.keys.any { it.endsWith("Id", ignoreCase = true) }) {
            throw NotFoundException("Analytics record not found")
        }
    }

    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun summary(
        @RequestParam(required = false) year: Int?, @RequestParam(required = false) month: Int?,
        @RequestParam(required = false) from: String?, @RequestParam(required = false) to: String?,
        @RequestParam(required = false) through: Int?, @RequestParam(defaultValue = "false") compare: Boolean,
        @RequestParam(required = false) timeZone: String?, @RequestHeader("If-None-Match", required = false) ifNoneMatch: String?,
    ): ResponseEntity<ByteArray> {
        val userId = currentUser.requireUserId()
        val period = parseAnalyticsPeriod(TravelAnalyticsPeriodRequest(year, month, from, to, through))
        val body = objectMapper.writeValueAsBytes(reads.summary(userId, period, compare, timeZone))
        val hash = MessageDigest.getInstance("SHA-256").digest(body).joinToString("") { "%02x".format(it) }
        val tag = "\"$hash\""
        val unchanged = ifNoneMatch?.split(',')?.any { val value = it.trim().removePrefix("W/"); value == tag || value == "*" } == true
        val response = ResponseEntity.status(if (unchanged) HttpStatus.NOT_MODIFIED else HttpStatus.OK)
            .eTag(tag).cacheControl(CacheControl.noCache().cachePrivate()).contentType(MediaType.APPLICATION_JSON)
        return if (unchanged) response.build() else response.body(body)
    }

    @GetMapping("/items")
    fun items(
        @RequestParam(required = false) year: Int?, @RequestParam(required = false) month: Int?,
        @RequestParam(required = false) from: String?, @RequestParam(required = false) to: String?,
        @RequestParam(required = false) through: Int?, @RequestParam(required = false) timeZone: String?,
        @RequestParam kind: AnalyticsItemKind, @RequestParam(defaultValue = "ALL") status: AnalyticsStatus,
        @RequestParam(required = false) cursor: String?, @RequestParam(defaultValue = "30") limit: Int,
        @RequestHeader("Accept-Language", required = false) language: String?,
    ): ResponseEntity<TravelAnalyticsItemsDto> {
        val userId = currentUser.requireUserId()
        analyticsZone(timeZone) // accepted consistently; it cannot change recorded dates or paging order.
        val period = parseAnalyticsPeriod(TravelAnalyticsPeriodRequest(year, month, from, to, through))
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(reads.items(userId, period, kind, status, cursor, limit, language))
    }
}
