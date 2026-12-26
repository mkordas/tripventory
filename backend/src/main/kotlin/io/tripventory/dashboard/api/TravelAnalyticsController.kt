package io.tripventory.dashboard.api

import io.tripventory.dashboard.application.TravelAnalyticsService
import io.tripventory.dashboard.application.digest
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.domain.analytics.AnalyticsItemKind
import io.tripventory.shared.domain.analytics.AnalyticsPeriod
import io.tripventory.shared.domain.analytics.AnalyticsStatus
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toKotlinLocalDate
import io.tripventory.common.NotFoundException
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*
import org.springframework.web.context.request.WebRequest
import tools.jackson.databind.ObjectMapper
import java.time.DateTimeException
import java.time.ZoneId

@RestController
@RequestMapping("/api/v1/dashboard/analytics")
class TravelAnalyticsController(
    private val currentUser: CurrentUserProvider,
    private val service: TravelAnalyticsService,
    private val mapper: ObjectMapper,
) {
    @GetMapping
    fun summary(request: WebRequest, @RequestParam params: Map<String, String>): ResponseEntity<ByteArray> {
        val user = currentUser.requireUserId()
        val period = period(params)
        val zone = try {
            ZoneId.of(params["timeZone"] ?: "UTC")
        } catch (_: DateTimeException) {
            throw IllegalArgumentException("Invalid time zone")
        }
        val compare = params["compare"]?.toBooleanStrict() ?: false
        return respond(request, service.summary(user, period, compare, java.time.LocalDate.now(zone).toKotlinLocalDate()))
    }

    @GetMapping("/items")
    fun items(
        request: WebRequest, @RequestParam params: Map<String, String>,
        @RequestHeader("Accept-Language", required = false) language: String?,
    ): ResponseEntity<ByteArray> {
        val user = currentUser.requireUserId()
        return respond(request, service.items(user, period(params),
            AnalyticsItemKind.valueOf(requireNotNull(params["kind"])),
            AnalyticsStatus.valueOf(params["status"] ?: "ALL"), params["cursor"],
            params["limit"]?.toInt() ?: 30, language))
    }

    private fun period(params: Map<String, String>): AnalyticsPeriod {
        if (params.keys.any { it.endsWith("Id", ignoreCase = true) }) throw NotFoundException("Analytics record not found")
        val year = params["year"]?.toInt()
        val month = params["month"]?.toInt()
        val through = params["through"]?.toInt()
        val from = params["from"]?.let { LocalDate.parse(it) }
        val to = params["to"]?.let { LocalDate.parse(it) }
        require(month == null || year != null)
        require((from == null) == (to == null))
        require(listOfNotNull(year, through, from?.year).size <= 1)
        return when {
            year != null && month != null -> AnalyticsPeriod.Month(year, month)
            year != null -> AnalyticsPeriod.Year(year)
            through != null -> AnalyticsPeriod.Through(through)
            from != null -> AnalyticsPeriod.Range(from, requireNotNull(to))
            else -> AnalyticsPeriod.Lifetime
        }.also { it.range() }
    }

    private fun respond(request: WebRequest, body: Any): ResponseEntity<ByteArray> {
        val bytes = mapper.writeValueAsBytes(body)
        val tag = "\"${digest(bytes)}\""
        val unchanged = request.checkNotModified(tag)
        val response = ResponseEntity.status(if (unchanged) 304 else 200)
            .header("Cache-Control", "private, no-cache").eTag(tag)
        return if (unchanged) response.build() else response.contentType(MediaType.APPLICATION_JSON).body(bytes)
    }
}
