package io.tripventory.compose

import io.tripventory.shared.api.UpdateVisitRequestDto
import io.tripventory.shared.api.VisitTimelineEntryDto

/** Pure rules behind the visit edit sheet (TV-216): which entries are editable and how a draft becomes a PATCH body. */
internal object VisitEditLogic {
    val precisions = listOf("EXACT_DAY", "DATE_RANGE", "MONTH", "YEAR", "UNKNOWN")
    private const val VISIT_PREFIX = "visit:"

    /** The `visit_episode` id behind a timeline entry, or null for entries that are not editable visits (e.g. saved transport stops). */
    fun episodeId(entry: VisitTimelineEntryDto): String? =
        if (entry.eventType == "VISIT" && entry.id.startsWith(VISIT_PREFIX)) entry.id.removePrefix(VISIT_PREFIX).takeIf(String::isNotBlank) else null

    /** Derived rows are read-time projections (RV-01); only primary visits can be edited. */
    fun isEditable(entry: VisitTimelineEntryDto): Boolean = episodeId(entry) != null && entry.source != "DERIVED_PROPAGATION"

    private fun daysInMonth(year: Int, month: Int): Int = when (month) {
        2 -> if (year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)) 29 else 28
        4, 6, 9, 11 -> 30
        else -> 31
    }

    private fun parts(iso: String): Triple<Int, Int, Int>? {
        val p = iso.trim().split("-")
        if (p.size != 3) return null
        val y = p[0].takeIf { it.length == 4 }?.toIntOrNull() ?: return null
        val m = p[1].takeIf { it.length == 2 }?.toIntOrNull()?.takeIf { it in 1..12 } ?: return null
        val d = p[2].takeIf { it.length == 2 }?.toIntOrNull()?.takeIf { it in 1..daysInMonth(y, m) } ?: return null
        return Triple(y, m, d)
    }

    private fun iso(y: Int, m: Int, d: Int) = "${y.toString().padStart(4, '0')}-${m.toString().padStart(2, '0')}-${d.toString().padStart(2, '0')}"

    /**
     * Normalizes the typed dates to what the server requires for [precision]. `UNKNOWN` never carries dates (E: no fabricated
     * dates); `MONTH`/`YEAR` expand the first picked date to the whole month/year. Returns null while the input is incomplete.
     */
    fun normalizeDates(precision: String, startsOn: String, endsOn: String): Pair<String?, String?>? = when (precision) {
        "UNKNOWN" -> null to null
        "EXACT_DAY" -> parts(startsOn)?.let { startsOn.trim() to startsOn.trim() }
        "DATE_RANGE" -> {
            val s = parts(startsOn)
            val e = parts(endsOn)
            if (s == null || e == null || startsOn.trim() > endsOn.trim()) null else startsOn.trim() to endsOn.trim()
        }
        "MONTH" -> parts(startsOn)?.let { (y, m, _) -> iso(y, m, 1) to iso(y, m, daysInMonth(y, m)) }
        "YEAR" -> parts(startsOn)?.let { (y, _, _) -> iso(y, 1, 1) to iso(y, 12, 31) }
        else -> null
    }

    fun buildRequest(
        rowVersion: Long,
        precision: String,
        startsOn: String,
        endsOn: String,
        notes: String,
        countryGeoEntityId: String?
    ): UpdateVisitRequestDto? {
        val (start, end) = normalizeDates(precision, startsOn, endsOn) ?: return null
        return UpdateVisitRequestDto(
            rowVersion = rowVersion,
            precision = precision,
            startsOn = start,
            endsOn = end,
            notes = notes,
            countryGeoEntityIds = countryGeoEntityId?.let(::listOf)
        )
    }

    /** A stale `row_version` surfaces as HTTP 409 and asks for a reload instead of overwriting. */
    fun isStale(error: Throwable): Boolean = error is ApiCallException && error.statusCode == 409
}
