package io.tripventory.timeline.api

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.timeline.application.LogbookPage
import io.tripventory.timeline.application.LogbookService
import io.tripventory.shared.api.LogbookEntryDto
import io.tripventory.shared.api.LogbookEraDto
import io.tripventory.shared.api.LogbookPageDto
import io.tripventory.shared.api.LogbookRelationDto
import io.tripventory.shared.api.OnThisDayEchoDto
import io.tripventory.shared.api.OnThisDayEntryDto
import io.tripventory.shared.api.OnThisDayPageDto
import io.tripventory.timeline.application.OnThisDayPage
import io.tripventory.timeline.application.OnThisDayService
import org.springframework.format.annotation.DateTimeFormat
import java.time.LocalDate
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** Life Logbook: flights, trips and visits in one newest-first stream. `cursor` comes from the previous page's `nextCursor`. */
@RestController
@RequestMapping("/api/v1/logbook")
class LogbookController(
    private val logbook: LogbookService,
    private val onThisDay: OnThisDayService,
    private val currentUser: CurrentUserProvider
) {
    @GetMapping
    fun page(
        @RequestParam(name = "limit", defaultValue = "30") limit: Int,
        @RequestParam(name = "cursor", required = false) cursor: String?,
        @RequestParam(name = "year", required = false) year: Int?
    ): LogbookPageDto = logbook.page(currentUser.requireUserId(), limit, cursor, year).toDto()

    /** `date` is the device's local calendar date (ISO), so near-midnight events and the viewer agree on "today". */
    @GetMapping("/on-this-day")
    fun onThisDay(
        @RequestParam(name = "date") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) date: LocalDate,
        @RequestParam(name = "limit", defaultValue = "30") limit: Int,
        @RequestParam(name = "cursor", required = false) cursor: String?
    ): OnThisDayPageDto = onThisDay.page(currentUser.requireUserId(), date, limit, cursor).toDto()
}

// Keep the wire contract identical to the KMP client: ISO dates and string IDs,
// independent of Jackson's date/time modules or timestamp configuration.
private fun LogbookPage.toDto() = LogbookPageDto(
    entries = entries.map { entry ->
        LogbookEntryDto(
            activityId = entry.activityId.toString(), kind = entry.kind.name,
            occurredOn = entry.occurredOn?.toString(), endsOn = entry.endsOn?.toString(),
            title = entry.title, subtitle = entry.subtitle, geoEntityId = entry.geoEntityId?.toString(),
            relations = entry.relations.map {
                LogbookRelationDto(it.relationType, it.relatedActivityId.toString(), it.relatedKind, it.relatedTitle)
            },
            targetId = entry.targetId?.toString(),
            datePrecision = entry.datePrecision,
        )
    },
    nextCursor = nextCursor, eras = eras.map { LogbookEraDto(it.year, it.items, it.cumulativeItems) }
)

private fun OnThisDayPage.toDto() = OnThisDayPageDto(
    date = date.toString(), highlights = highlights.map { it.toDto() },
    entries = entries.map { it.toDto() }, nextCursor = nextCursor
)

private fun io.tripventory.timeline.application.OnThisDayEntry.toDto() = OnThisDayEntryDto(
    activityId = activityId.toString(), kind = kind.name, occurredOn = occurredOn.toString(),
    yearsAgo = yearsAgo, title = title, subtitle = subtitle, geoEntityId = geoEntityId?.toString(),
    echoes = echoes.map {
        OnThisDayEchoDto(it.activityId.toString(), it.kind.name, it.occurredOn.toString(),
            it.yearsAgo, it.title, it.sharedAirports)
    },
    targetId = targetId?.toString(), echoCount = echoCount, artKey = artKey,
    categoryCode = categoryCode, countryFlags = countryFlags
)
