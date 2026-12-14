package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.api.PrivacyScopeDto
import io.tripventory.shared.api.PublicRedactedSnapshotDto

/**
 * Turns a public redacted snapshot (TV-376) into the same collector-card slide the owner exports.
 * Only the pre-aggregated figures of [PublicRedactedSnapshotDto] are used: no names, dates beyond the year, or identifiers.
 * Returns null when the payload has no figures for its scope, which the page shows as the unavailable state.
 */
fun PublicRedactedSnapshotDto.toSharedSlide(): WrappedSlide? {
    fun figure(key: String, value: WrappedValue) = WrappedLine(key, value, WrappedLineKind.FIGURE)
    return when (scope) {
        PrivacyScopeDto.WRAPPED_SUMMARY -> wrappedSummary?.let { w ->
            val lines = buildList {
                add(figure("wrapped.line.countries", WrappedValue.Progress(w.visitedCountries, w.totalCountries)))
                add(figure("wrapped.line.flights", WrappedValue.Count(w.flights.toLong())))
                add(figure("wrapped.line.distance", WrappedValue.Kilometres(w.distanceKm)))
                add(figure("wrapped.line.airports", WrappedValue.Count(w.airports.toLong())))
                add(figure("wrapped.line.hours_in_air", WrappedValue.Count(w.hoursInAir)))
                add(figure("wrapped.line.airlines", WrappedValue.Count(w.airlines.toLong())))
                w.totalTp?.let { add(figure("wrapped.line.explorer_points", WrappedValue.Count(it.toLong()))) }
            }
            val year = w.year ?: periodYear
            val kind = if (year != null) WrappedSlideKind.YEAR_PASSPORT else WrappedSlideKind.LIFETIME_PASSPORT
            WrappedSlide(kind, lines = if (year != null) lines + figure("wrapped.line.year", WrappedValue.Year(year)) else lines)
        }
        PrivacyScopeDto.TROPHY_CABINET -> trophySummary?.let { t ->
            WrappedSlide(
                WrappedSlideKind.TROPHY_CABINET,
                lines = listOf(
                    figure("wrapped.line.explorer_points", WrappedValue.Count(t.totalTp.toLong())),
                    figure("wrapped.line.trophies_unlocked", WrappedValue.Count(t.unlockedTrophyCount.toLong())),
                    figure("wrapped.line.entity_points", WrappedValue.Count(t.entityTp.toLong())),
                    figure("wrapped.line.bonus_points", WrappedValue.Count(t.trophyBonusTp.toLong()))
                )
            )
        }
        else -> null
    }
}
