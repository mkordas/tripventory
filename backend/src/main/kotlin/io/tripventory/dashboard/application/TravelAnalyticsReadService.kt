package io.tripventory.dashboard.application

import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.shared.api.*
import io.tripventory.shared.domain.analytics.*
import io.tripventory.shared.domain.wrapped.WrappedRange
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toKotlinLocalDate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import org.springframework.http.HttpStatus
import java.security.MessageDigest
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Base64
import java.util.UUID
import java.util.function.BiConsumer

@Service
class TravelAnalyticsReadService(private val loader: TravelAnalyticsFactsLoader, private val footprint: UserFootprintService) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun summary(userId: UUID, period: AnalyticsPeriod, compare: Boolean, timeZone: String?): TravelAnalyticsDto {
        val zone = analyticsZone(timeZone)
        val today = java.time.LocalDate.now(zone).toKotlinLocalDate()
        return TravelAnalytics.summarize(loader.load(userId), period, compare, today).toDto()
    }

    /** Separate opt-in timing probe. Never invoked by an API request or a budget sample. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun summaryWithPhases(
        userId: UUID, period: AnalyticsPeriod, compare: Boolean, timeZone: String?, observer: BiConsumer<String, Long>,
    ): TravelAnalyticsDto {
        val today = java.time.LocalDate.now(analyticsZone(timeZone)).toKotlinLocalDate()
        val facts = loader.loadWithPhases(userId, observer)
        return analyticsPhase(observer, "summary") { TravelAnalytics.summarize(facts, period, compare, today).toDto() }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun items(
        userId: UUID, period: AnalyticsPeriod, kind: AnalyticsItemKind, status: AnalyticsStatus,
        cursor: String?, limit: Int, language: String?,
    ): TravelAnalyticsItemsDto {
        require(limit in 1..100) { "limit must be between 1 and 100" }
        // Through needs the earliest record of any kind to compute its lower bound.
        val countriesOnly = kind == AnalyticsItemKind.COUNTRY && period !is AnalyticsPeriod.Through
        val snapshot = loader.loadSnapshot(userId, countriesOnly)
        val rows = TravelAnalytics.items(snapshot.facts, period, kind, status)
        val scope = analyticsCursorScope(userId, period, kind, status, snapshot.preferencesVersion)
        val start = analyticsPageStart(rows, cursor, scope)
        val page = rows.drop(start).take(limit)
        val names = footprint.describeEntities(page.filterIsInstance<AnalyticsEntityItem>().mapTo(hashSetOf()) { it.entityId },
            LanguagePreferences.fromAcceptLanguage(language).exactTag)
        val flights = if (kind == AnalyticsItemKind.FLIGHT) {
            snapshot.facts.flights.associateBy { it.segmentId }
        } else emptyMap()
        val items = page.map { row ->
            when (row) {
                is AnalyticsEntityItem -> TravelAnalyticsItemDto(row.kind.name, row.status.name,
                    entityId = row.entityId, name = names[row.entityId]?.name, stays = row.stays, staysAtLeast = row.staysAtLeast,
                    movements = row.movements, firstDay = row.firstDay?.toString(), lastDay = row.lastDay?.toString(),
                    unknownReason = row.unknownReason?.name,
                    sourceRef = row.sourceRef?.let { source -> source.factKind?.let { TravelAnalyticsSourceRefDto(it.name, source.id) } },
                    visits = row.visits.takeIf { it.size > 1 || (row.staysAtLeast && it.isNotEmpty()) }
                        ?.map { TravelAnalyticsRangeDto(it.start.toString(), it.end.toString()) })
                is AnalyticsFlightItem -> {
                    val flight = flights.getValue(row.segmentId)
                    TravelAnalyticsItemDto("FLIGHT", row.status.name, activityId = row.segmentId,
                        departureSpan = TravelAnalyticsRangeDto(row.departureSpan.start.toString(), row.departureSpan.end.toString()),
                        datePrecision = row.datePrecision.name, originIata = flight.originIata, destinationIata = flight.destinationIata,
                        diverted = flight.diverted, possibleDuplicate = row.possibleDuplicate)
                }
            }
        }
        val next = if (start + page.size < rows.size) page.lastOrNull()?.let { encodeAnalyticsCursor(it, scope) } else null
        return TravelAnalyticsItemsDto(items, next)
    }
}

internal fun parseAnalyticsPeriod(request: TravelAnalyticsPeriodRequest): AnalyticsPeriod {
    val (year, month, from, to, through) = request
    require(listOf(year != null, from != null || to != null, through != null).count { it } <= 1) { "Use one period form" }
    require(month == null || year != null) { "month requires year" }
    require(year == null || year in 1900..2200) { "year must be between 1900 and 2200" }
    require(through == null || through in 1900..2200) { "through must be between 1900 and 2200" }
    fun day(value: String): LocalDate {
        require(Regex("\\d{4}-\\d{2}-\\d{2}").matches(value)) { "Invalid ISO date" }
        val date = LocalDate.parse(value)
        require(date.year in 1900..2200) { "Date year must be between 1900 and 2200" }
        return date
    }
    return when {
        year != null -> if (month == null) AnalyticsPeriod.Year(year) else AnalyticsPeriod.Month(year, month)
        through != null -> AnalyticsPeriod.Through(through)
        from != null || to != null -> AnalyticsPeriod.Range(day(requireNotNull(from) { "from is required" }), day(requireNotNull(to) { "to is required" }))
        else -> AnalyticsPeriod.Lifetime
    }
}

internal fun analyticsZone(value: String?): ZoneId = value?.trim()?.takeIf(String::isNotEmpty)?.let {
    require(it.length <= 80) { "Time zone identifier is too long" }
    try { ZoneId.of(it) } catch (_: java.time.DateTimeException) { throw IllegalArgumentException("Invalid IANA time zone") }
} ?: ZoneOffset.UTC

internal fun analyticsCursorScope(userId: UUID, period: AnalyticsPeriod, kind: AnalyticsItemKind, status: AnalyticsStatus, preferences: String): String =
    MessageDigest.getInstance("SHA-256").digest("$userId|${period.key}|$kind|$status|$preferences".toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

internal fun encodeAnalyticsCursor(row: AnalyticsItem, scope: String): String = Base64.getUrlEncoder().withoutPadding()
    .encodeToString("$scope|${row.firstDay ?: "~"}|${row.sortId}".toByteArray(Charsets.UTF_8))

internal fun analyticsPageStart(rows: List<AnalyticsItem>, cursor: String?, scope: String): Int {
    if (cursor == null) return 0
    require(cursor.length in 1..512) { "Invalid cursor" }
    val parts = try { String(Base64.getUrlDecoder().decode(cursor), Charsets.UTF_8).split('|') }
    catch (_: IllegalArgumentException) { throw IllegalArgumentException("Invalid cursor") }
    require(parts.size == 3 && parts[0] == scope) { "Cursor is stale or does not match the selection" }
    val date = if (parts[1] == "~") null else LocalDate.parse(parts[1])
    val id = try { UUID.fromString(parts[2]).toString() } catch (_: IllegalArgumentException) { throw IllegalArgumentException("Invalid cursor") }
    require(parts[2] == id) { "Invalid cursor" }
    val index = rows.indexOfFirst { it.firstDay == date && it.sortId == id }
    if (index < 0) throw ResponseStatusException(HttpStatus.NOT_FOUND, "Cursor position not found")
    return index + 1
}

private fun WrappedRange.toDto() = TravelAnalyticsRangeDto(start.toString(), end.toString())
private fun AnalyticsCoverage.toDto() = TravelAnalyticsCoverageDto(state.name, missingCount)
private fun AnalyticsYear.toDto() = TravelAnalyticsYearDto(year, countries, newCountries, flights)
internal fun AnalyticsSummary.toDto(): TravelAnalyticsDto {
    val periodKind = when (period) {
        AnalyticsPeriod.Lifetime -> "LIFETIME"
        is AnalyticsPeriod.Year -> "YEAR"
        is AnalyticsPeriod.Month -> "MONTH"
        is AnalyticsPeriod.Range -> "RANGE"
        is AnalyticsPeriod.Through -> "THROUGH"
    }
    val range = when (val p = period) {
        is AnalyticsPeriod.Through -> p.copy(firstEvidenceYear = recordsStart?.year).range()
        else -> p.range()
    }
    return TravelAnalyticsDto(
        TravelAnalyticsPeriodDto(periodKind, range?.start?.toString(), range?.end?.toString()), recordsStart?.toString(),
        kinds.map { TravelAnalyticsKindDto(it.kind.name, it.inPeriod, it.new, it.revisited, it.firstUnknown, it.possible, it.undatedOnly) },
        TravelAnalyticsContinentsDto(continents.inPeriod, continents.new),
        TravelAnalyticsFlightsDto(flights.count, flights.dateOnly, flights.monthOnly, flights.yearOnly, flights.possible,
            flights.distanceKm, flights.distanceCoverage.toDto(), flights.minutesInAir, flights.minutesCoverage.toDto(), flights.possibleDuplicates),
        comparison?.let { TravelAnalyticsComparisonDto(it.from.toDto(), it.to.toDto(), it.countries, it.newCountries, it.flights,
            it.newAirports, it.noEarlierRecords, it.earlierRecordsStart?.toString(), it.earlierFullYear?.toDto()) }, byYear.map { it.toDto() },
    )
}
