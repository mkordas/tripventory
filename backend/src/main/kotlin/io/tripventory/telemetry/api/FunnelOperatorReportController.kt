package io.tripventory.telemetry.api

import io.tripventory.telemetry.application.FunnelTelemetryService
import io.tripventory.telemetry.domain.FunnelReportCell
import io.tripventory.telemetry.domain.FunnelVolumeRatio
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate

data class OperatorFunnelReportResponse(
    val weekStart: String,
    val weekEndExclusive: String,
    val suppressionThresholdK: Long,
    val counts: Map<String, Long?>,
    val eventVolumeRatios: List<OperatorFunnelRatioResponse>,
)

data class OperatorFunnelRatioResponse(
    val numeratorEvent: String,
    val denominatorEvent: String,
    val status: String,
    val numerator: Long? = null,
    val denominator: Long? = null,
    val ratio: Double? = null,
)

/**
 * Restricted internal operator surface for fixed, disjoint, finalized weekly funnel reports (TV-716 section 6).
 *
 * Disabled by default (`telemetry.funnels.operator-access-enabled=false`) and requires `ROLE_TELEMETRY_OPERATOR`.
 * Never exposes daily rows, unfinalized weeks, overlapping windows, or exact suppressed counts.
 */
@RestController
@RequestMapping("/internal/telemetry/funnels")
class FunnelOperatorReportController(
    private val service: FunnelTelemetryService,
) {
    @GetMapping("/weeks/{weekStart}")
    @PreAuthorize("hasRole('TELEMETRY_OPERATOR')")
    fun getFinalizedWeek(@PathVariable weekStart: String): ResponseEntity<OperatorFunnelReportResponse> {
        if (!service.isOperatorAccessEnabled()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).cacheControl(CacheControl.noStore()).build()
        }
        val parsedDate = runCatching { LocalDate.parse(weekStart) }.getOrNull()
            ?: return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).build()
        val report = service.getFinalizedWeeklyReport(parsedDate)
            ?: return ResponseEntity.status(HttpStatus.NOT_FOUND).cacheControl(CacheControl.noStore()).build()

        val body = OperatorFunnelReportResponse(
            weekStart = report.weekStart.toString(),
            weekEndExclusive = report.weekEndExclusive.toString(),
            suppressionThresholdK = report.suppressionThresholdK,
            counts = report.counts.entries.associate { (event, cell) ->
                event.wireName to when (cell) {
                    is FunnelReportCell.Published -> cell.count
                    FunnelReportCell.Withheld -> null
                }
            },
            eventVolumeRatios = report.eventVolumeRatios.map { ratio ->
                when (ratio) {
                    is FunnelVolumeRatio.Published -> OperatorFunnelRatioResponse(
                        numeratorEvent = ratio.numeratorEvent.wireName,
                        denominatorEvent = ratio.denominatorEvent.wireName,
                        status = "PUBLISHED",
                        numerator = ratio.numerator,
                        denominator = ratio.denominator,
                        ratio = ratio.ratio,
                    )
                    is FunnelVolumeRatio.Withheld -> OperatorFunnelRatioResponse(
                        numeratorEvent = ratio.numeratorEvent.wireName,
                        denominatorEvent = ratio.denominatorEvent.wireName,
                        status = "WITHHELD",
                    )
                }
            },
        )
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body)
    }
}
