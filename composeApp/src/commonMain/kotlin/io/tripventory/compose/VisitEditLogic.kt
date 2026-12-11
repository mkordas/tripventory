package io.tripventory.compose

import io.tripventory.compose.explore.WhenPick
import io.tripventory.shared.api.UpdateVisitRequestDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.domain.CheckInDates
import kotlinx.datetime.LocalDate

/** Pure rules behind the visit edit sheet (TV-216): which entries are editable and how a draft becomes a PATCH body. */
internal object VisitEditLogic {
    private const val VISIT_PREFIX = "visit:"

    /** The `visit_episode` id behind a timeline entry, or null for entries that are not editable visits (e.g. saved transport stops). */
    fun episodeId(entry: VisitTimelineEntryDto): String? =
        if (entry.eventType == "VISIT" && entry.id.startsWith(VISIT_PREFIX)) entry.id.removePrefix(VISIT_PREFIX).takeIf(String::isNotBlank) else null

    /** Derived rows are read-time projections (RV-01); only primary visits can be edited. */
    fun isEditable(entry: VisitTimelineEntryDto): Boolean = episodeId(entry) != null && entry.source != "DERIVED_PROPAGATION"

    /**
     * The precision and dates to save. An untouched picker keeps the stored values exactly (so a note can be fixed even on an
     * old visit); a changed one is resolved like a new check-in (no future dates, `UNKNOWN` never carries dates). Null while invalid.
     */
    fun resolveDates(pick: WhenPick, initial: WhenPick, stored: CheckInDates, today: LocalDate): CheckInDates? =
        if (pick == initial) stored else CheckInDates.resolve(pick.toCheckInWhen(), today)

    /** [countryIds] null keeps the stored country sides; a list replaces them (several make a multi-country visit). */
    fun buildRequest(rowVersion: Long, dates: CheckInDates, notes: String, countryIds: List<String>?): UpdateVisitRequestDto =
        UpdateVisitRequestDto(
            rowVersion = rowVersion, precision = dates.precision, startsOn = dates.startsOn, endsOn = dates.endsOn,
            notes = notes, countryGeoEntityIds = countryIds?.takeIf { it.isNotEmpty() }
        )

    /** A stale `row_version` surfaces as HTTP 409 and asks for a reload instead of overwriting. */
    fun isStale(error: Throwable): Boolean = error is ApiCallException && error.statusCode == 409
}
