package io.tripventory.shared.offline

import io.tripventory.shared.api.OverviewStatsDto
import io.tripventory.shared.api.TravelAnalyticsDto
import io.tripventory.shared.api.TravelAnalyticsPeriodDto
import io.tripventory.shared.api.TravelAnalyticsRangeDto
import io.tripventory.shared.domain.analytics.AnalyticsPeriod
import io.tripventory.shared.offline.store.LocalWriteResult
import kotlinx.coroutines.Job
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

internal const val OVERVIEW_READ_SCOPE = "overview-stats"
internal fun overviewPeriodStorageKey(key: String) = key.startsWith("overview_stats_v3_")
internal fun overviewReadScope(key: String) = key == OVERVIEW_READ_SCOPE || overviewPeriodStorageKey(key)
internal fun PrivateReadRevocations.overviewCurrentFor(other: PrivateReadRevocations, period: String) =
    currentFor(other, OVERVIEW_READ_SCOPE) && currentFor(other, period)

/** An exact request identity; month and range remain distinct even if they cover identical days. */
sealed class OverviewReadIdentity {
    abstract val key: String

    data class Stats(val period: AnalyticsPeriod) : OverviewReadIdentity() {
        override val key: String = "overview_stats_v3_" + when (period) {
            AnalyticsPeriod.Lifetime -> "all"
            is AnalyticsPeriod.Year -> period.year.toString()
            is AnalyticsPeriod.Through -> "through_${period.year}"
            else -> period.key
        }

        fun matches(value: OverviewStatsDto): Boolean {
            val year = (period as? AnalyticsPeriod.Year)?.year
            val through = (period as? AnalyticsPeriod.Through)?.year
            val dates = when (period) {
                is AnalyticsPeriod.Month, is AnalyticsPeriod.Range -> period.range()
                else -> null
            }
            return value.year == year && value.through == through &&
                value.from == dates?.start?.toString() && value.to == dates?.end?.toString()
        }
    }

    /** Comparison is canonical for the current callers: lifetime=false, any selected period=true.
     * The backend's comparison exists only for Year and Month. */
    data class Analytics(val period: AnalyticsPeriod, val compare: Boolean, val today: LocalDate) : OverviewReadIdentity() {
        init { require(compare == (period != AnalyticsPeriod.Lifetime)) }
        override val key: String = "overview_stats_v3_analytics_${period.key}"

        fun matches(value: TravelAnalyticsDto, cached: Boolean = false): Boolean {
            val evidenceStart = value.recordsStart?.let {
                runCatching { LocalDate.parse(it) }.getOrNull() ?: return false
            }
            val kind = when (period) {
                AnalyticsPeriod.Lifetime -> "LIFETIME"
                is AnalyticsPeriod.Year -> "YEAR"
                is AnalyticsPeriod.Month -> "MONTH"
                is AnalyticsPeriod.Range -> "RANGE"
                is AnalyticsPeriod.Through -> "THROUGH"
            }
            val range = when (period) {
                is AnalyticsPeriod.Through -> period.copy(firstEvidenceYear = evidenceStart?.year).range()
                else -> period.range()
            }
            if (value.period != TravelAnalyticsPeriodDto(kind, range?.start?.toString(), range?.end?.toString())) return false
            val comparison = value.comparison
            val current = when (period) {
                is AnalyticsPeriod.Year -> if (period.year == today.year && !cached) {
                    TravelAnalyticsRangeDto(LocalDate(period.year, 1, 1).toString(), today.toString())
                } else if (cached && period.year <= today.year && comparison != null) {
                    // A stored year-to-date aggregate keeps its original snapshot date.
                    val end = runCatching { LocalDate.parse(comparison.from.to) }.getOrNull() ?: return false
                    if (end.year != period.year || end > today) return false
                    TravelAnalyticsRangeDto(LocalDate(period.year, 1, 1).toString(), end.toString())
                } else TravelAnalyticsRangeDto(LocalDate(period.year, 1, 1).toString(), LocalDate(period.year, 12, 31).toString())
                is AnalyticsPeriod.Month -> TravelAnalyticsRangeDto(range!!.start.toString(), range.end.toString())
                else -> return comparison == null
            }
            if (comparison == null || comparison.from != current) return false
            val prior = when (period) {
                is AnalyticsPeriod.Month -> AnalyticsPeriod.Month(period.year - 1, period.month).range().let {
                    TravelAnalyticsRangeDto(it.start.toString(), it.end.toString())
                }
                else -> TravelAnalyticsRangeDto(LocalDate.parse(current.from).plus(-1, DateTimeUnit.YEAR).toString(),
                    LocalDate.parse(current.to).plus(-1, DateTimeUnit.YEAR).toString())
            }
            return comparison.to == prior
        }
    }
}

class OverviewReadAttempt internal constructor(
    val identity: OverviewReadIdentity,
    internal val generation: Long,
    internal val revocations: PrivateReadRevocations,
)

enum class OverviewReadGrant { Ordinary, Recovered, Rejected }
internal data class OverviewRecovery(val periodKey: String, val periodAttempt: Long, val encoded: String)

suspend fun OfflineReadCache.grantOverviewStats(attempt: OverviewReadAttempt, value: io.tripventory.shared.api.OverviewStatsDto,
    ownerCurrent: () -> Boolean): OverviewReadGrant {
    val identity = attempt.identity as? OverviewReadIdentity.Stats ?: return OverviewReadGrant.Rejected
    if (!identity.matches(value)) return OverviewReadGrant.Rejected
    return grantOverview(attempt, io.tripventory.shared.api.OverviewStatsDto.serializer(), value, ownerCurrent)
}

suspend fun OfflineReadCache.grantOverviewAnalytics(attempt: OverviewReadAttempt, value: io.tripventory.shared.api.TravelAnalyticsDto,
    ownerCurrent: () -> Boolean): OverviewReadGrant {
    val identity = attempt.identity as? OverviewReadIdentity.Analytics ?: return OverviewReadGrant.Rejected
    if (!identity.matches(value)) return OverviewReadGrant.Rejected
    return grantOverview(attempt, io.tripventory.shared.api.TravelAnalyticsDto.serializer(), value, ownerCurrent)
}

suspend fun OfflineReadCache.persistOwnedOverview(attempt: OverviewReadAttempt, value: io.tripventory.shared.api.OverviewStatsDto,
    ownerCurrent: () -> Boolean, launch: (suspend () -> Unit) -> Job): LocalWriteResult {
    val identity = attempt.identity as? OverviewReadIdentity.Stats ?: return LocalWriteResult.Failed("identity")
    if (!identity.matches(value)) return LocalWriteResult.Failed("identity")
    return persistOwnedOverviewInternal(attempt, io.tripventory.shared.api.OverviewStatsDto.serializer(), value, ownerCurrent, launch)
}

suspend fun OfflineReadCache.persistOwnedOverview(attempt: OverviewReadAttempt, value: io.tripventory.shared.api.TravelAnalyticsDto,
    ownerCurrent: () -> Boolean, launch: (suspend () -> Unit) -> Job): LocalWriteResult {
    val identity = attempt.identity as? OverviewReadIdentity.Analytics ?: return LocalWriteResult.Failed("identity")
    if (!identity.matches(value)) return LocalWriteResult.Failed("identity")
    return persistOwnedOverviewInternal(attempt, io.tripventory.shared.api.TravelAnalyticsDto.serializer(), value, ownerCurrent, launch)
}
