package io.tripventory.dashboard.application

import io.tripventory.dashboard.infrastructure.jdbc.AnalyticsCatalog
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.shared.api.*
import io.tripventory.shared.domain.analytics.*
import io.tripventory.shared.domain.wrapped.WrappedRange
import kotlinx.datetime.LocalDate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

internal fun digest(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding()
    .encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes))

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class TravelAnalyticsService(
    private val loader: TravelAnalyticsFactsLoader,
    private val catalog: AnalyticsCatalog,
    private val footprint: UserFootprintService,
) {
    fun summary(userId: UUID, period: AnalyticsPeriod, compare: Boolean, today: LocalDate): TravelAnalyticsDto {
        val summary = TravelAnalytics.summarize(loader.load(userId), period, compare, today)
        val range = if (period is AnalyticsPeriod.Through) {
            period.copy(firstEvidenceYear = summary.recordsStart?.year).range()
        } else period.range()
        val label = when (period) {
            AnalyticsPeriod.Lifetime -> "LIFETIME"
            is AnalyticsPeriod.Year -> "YEAR"
            is AnalyticsPeriod.Month -> "MONTH"
            is AnalyticsPeriod.Range -> "RANGE"
            is AnalyticsPeriod.Through -> "THROUGH"
        }
        return TravelAnalyticsDto(
            AnalyticsPeriodDto(label, range?.start?.toString(), range?.end?.toString()),
            summary.recordsStart?.toString(),
            summary.kinds.map { AnalyticsKindDto(it.kind.name, it.inPeriod, it.new, it.revisited,
                it.firstUnknown, it.possible, it.undatedOnly) },
            AnalyticsContinentsDto(summary.continents.inPeriod, summary.continents.new),
            with(summary.flights) {
                AnalyticsFlightsDto(count, dateOnly, monthOnly, yearOnly, possible, distanceKm, distanceCoverage.dto(),
                    minutesInAir, minutesCoverage.dto(), possibleDuplicates)
            },
            summary.comparison?.let {
                AnalyticsComparisonDto(it.from.dto(), it.to.dto(), it.countries, it.newCountries, it.flights,
                    it.newAirports, it.noEarlierRecords, it.earlierRecordsStart?.toString(), it.earlierFullYear?.dto())
            },
            summary.byYear.map { it.dto() }
        )
    }

    fun items(
        userId: UUID, period: AnalyticsPeriod, kind: AnalyticsItemKind, status: AnalyticsStatus,
        cursor: String?, limit: Int, language: String?,
    ): TravelAnalyticsItemsDto {
        require(limit in 1..100)
        val snapshot = loader.snapshot(userId)
        val binding = "$userId|${period.key}|$kind|$status|${snapshot.options}|${catalog.preferenceVersion(userId)}"
        fun key(day: LocalDate?, id: String): String {
            val value = "${day ?: ""}|$id"
            return "$value|${digest("$binding|$value".toByteArray())}"
        }
        val after = cursor?.let {
            require(it.length <= 128)
            val parts = it.split('|')
            require(parts.size == 3)
            val day = parts[0].takeIf(String::isNotEmpty)?.let { date -> LocalDate.parse(date) }
            require(key(day, parts[1]) == it) { "Invalid or stale analytics cursor" }
            day to parts[1]
        }
        val page = TravelAnalytics.items(snapshot.facts, period, kind, status).asSequence().filter { item ->
            after == null || compareValues(item.firstDay, after.first) > 0 ||
                (item.firstDay == after.first && item.sortId > after.second)
        }.take(limit + 1).toList()
        val rows = page.take(limit)
        val names = footprint.describeEntities(rows.filterIsInstance<AnalyticsEntityItem>().mapTo(mutableSetOf()) { it.entityId },
            language ?: "en")
        val segments = if (kind == AnalyticsItemKind.FLIGHT) snapshot.flights.flights.associateBy { it.flightId } else emptyMap()
        val items = rows.map { item ->
            when (item) {
                is AnalyticsEntityItem -> AnalyticsItemDto(
                    item.kind.name, item.status.name, item.entityId, names[item.entityId]?.name,
                    item.stays, item.staysAtLeast, item.movements, item.firstDay?.toString(), item.lastDay?.toString(),
                    item.unknownReason?.name, item.sourceRef?.let { AnalyticsSourceDto(it.kind.name, it.id) }
                )
                is AnalyticsFlightItem -> {
                    val flight = segments.getValue(UUID.fromString(item.segmentId))
                    AnalyticsItemDto("FLIGHT", item.status.name, activityId = item.segmentId,
                        departureSpan = AnalyticsSpanDto(item.departureSpan.start.toString(), item.departureSpan.end.toString()),
                        datePrecision = item.datePrecision.name, originIata = flight.origin?.iata,
                        destinationIata = flight.destination?.iata, diverted = flight.diverted,
                        possibleDuplicate = item.possibleDuplicate)
                }
            }
        }
        return TravelAnalyticsItemsDto(items, if (page.size > limit) rows.last().let { key(it.firstDay, it.sortId) } else null)
    }

    private fun AnalyticsYear.dto() = AnalyticsYearDto(year, countries, newCountries, flights)
    private fun AnalyticsCoverage.dto() = AnalyticsCoverageDto(state.name, missingCount)
    private fun WrappedRange.dto() = AnalyticsSpanDto(start.toString(), end.toString())
}
