package io.tripventory.experience.application

import io.tripventory.shared.api.TravelAdvisoryDto
import io.tripventory.shared.api.TravelAdvisoryLevel
import java.net.URI
import java.time.LocalDate

/** The generated `catalogue/travel-advisory.tsv` snapshot (see `scripts/sync-travel-advisories.py`). */
class TravelAdvisories private constructor(private val rows: Map<String, TravelAdvisoryDto>, private val qualified: Boolean) {
    val placeKeys: Set<String> get() = rows.keys

    fun of(placeKey: String, today: LocalDate): TravelAdvisoryDto? = rows[placeKey]?.let {
        val checked = LocalDate.parse(it.checkedOn)
        if (checked.isAfter(today)) return null
        val stale = checked.plusDays(FRESH_DAYS).isBefore(today)
        // Old generator treated missing statuses as no warning; retain its warnings,
        // but never publish a reassuring absence until strict refresh/requalification.
        if (it.level == TravelAdvisoryLevel.NO_WARNING && (!qualified || stale)) return null
        it.copy(stale = stale || !qualified)
    }

    companion object {
        const val FRESH_DAYS = 45L
        private const val HEADER = "place_key\tlevel\tsource\tchecked_on"
        private const val QUALIFIED_HEADER = "# strict-alert-status-v2"

        fun parse(text: String): TravelAdvisories {
            val raw = text.lineSequence().filter { it.isNotEmpty() }.toList()
            val qualified = raw.firstOrNull() == QUALIFIED_HEADER
            val lines = if (qualified) raw.drop(1) else raw
            require(lines.firstOrNull() == HEADER) { "Unexpected travel advisory header" }
            val rows = lines.drop(1).map { line ->
                val cols = line.split('\t')
                require(cols.size == 4 && ExperienceCatalogue.PLACE_KEY_REGEX.matches(cols[0])) { "Invalid travel advisory row: $line" }
                val uri = URI(cols[2])
                require(uri.scheme == "https" && uri.host == "www.gov.uk" && uri.rawUserInfo == null &&
                    uri.port == -1 && uri.rawQuery == null && uri.rawFragment == null &&
                    uri.path.matches(Regex("/foreign-travel-advice/[a-z0-9-]+"))) { "Invalid advisory source" }
                LocalDate.parse(cols[3])
                cols[0] to TravelAdvisoryDto(TravelAdvisoryLevel.valueOf(cols[1]), cols[2], cols[3])
            }
            require(rows.map { it.first }.toSet().size == rows.size) { "Duplicate travel advisory place" }
            return TravelAdvisories(rows.toMap(), qualified)
        }
    }
}
