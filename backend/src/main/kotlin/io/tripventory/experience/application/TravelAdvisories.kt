package io.tripventory.experience.application

import io.tripventory.shared.api.TravelAdvisoryDto
import io.tripventory.shared.api.TravelAdvisoryLevel
import java.time.LocalDate

/** The generated `catalogue/travel-advisory.tsv` snapshot (see `scripts/sync-travel-advisories.py`). */
class TravelAdvisories private constructor(private val rows: Map<String, TravelAdvisoryDto>) {
    val placeKeys: Set<String> get() = rows.keys

    fun of(placeKey: String, today: LocalDate): TravelAdvisoryDto? = rows[placeKey]?.let {
        it.copy(stale = LocalDate.parse(it.checkedOn).plusDays(FRESH_DAYS).isBefore(today))
    }

    companion object {
        const val FRESH_DAYS = 45L
        private const val HEADER = "place_key\tlevel\tsource\tchecked_on"

        fun parse(text: String): TravelAdvisories {
            val lines = text.lineSequence().filter { it.isNotEmpty() }.toList()
            require(lines.firstOrNull() == HEADER) { "Unexpected travel advisory header" }
            val rows = lines.drop(1).map { line ->
                val cols = line.split('\t')
                require(cols.size == 4 && cols[2].startsWith("https://")) { "Invalid travel advisory row: $line" }
                LocalDate.parse(cols[3])
                cols[0] to TravelAdvisoryDto(TravelAdvisoryLevel.valueOf(cols[1]), cols[2], cols[3])
            }
            require(rows.map { it.first }.toSet().size == rows.size) { "Duplicate travel advisory place" }
            return TravelAdvisories(rows.toMap())
        }
    }
}
