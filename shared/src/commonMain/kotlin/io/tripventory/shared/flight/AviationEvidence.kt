package io.tripventory.shared.flight

/** Use the same ICAO + start year as RECORDED_CARRIERS, independent of artwork and code reuse. */
data class CarrierEra(
    val icao: String, val iata: String?, val name: String, val country: String, val start: Int, val end: Int?,
) {
    val key: String get() = "$icao:$start"
    val code: String get() = iata ?: icao
}

object AviationEvidence {
    val carriers by lazy {
        carrierRows.lines().map { row ->
            val cells = row.split('\t')
            CarrierEra(cells[0], cells[1].ifBlank { null }, cells[2], cells[3], cells[4].toInt(), cells[5].toIntOrNull())
        }.distinct()
    }

    private val byCode by lazy {
        carriers.flatMap { era -> listOfNotNull(era.icao, era.iata).distinct().map { it to era } }
            .groupBy({ it.first }, { it.second })
    }

    fun carrier(recorded: String?, year: Int?): CarrierEra? {
        if (year == null || recorded.isNullOrBlank()) return null
        return byCode[recorded.trim().uppercase()].orEmpty().singleOrNull {
            year >= it.start && (it.end == null || year <= it.end)
        }
    }

    fun destination(status: String, actual: String?, scheduled: String?): String? =
        (if (status == "DIVERTED") actual else scheduled)?.trim()?.uppercase()?.takeIf(String::isNotEmpty)

    /** Null denotes missing or tied evidence. Only strict order can prove a repeat. */
    fun order(left: RichFlownFlight, right: RichFlownFlight): Int? {
        val l = left.departureUtc
        val r = right.departureUtc
        if (l != null && r != null) {
            return runCatching { kotlin.time.Instant.parse(l).compareTo(kotlin.time.Instant.parse(r)) }
                .getOrNull()?.takeUnless { it == 0 }
        }
        val a = left.flownDate ?: return null
        val b = right.flownDate ?: return null
        return a.compareTo(b).takeUnless { it == 0 }
    }

    fun unique(timed: List<RichFlownFlight>, dated: List<RichFlownFlight>) =
        (timed + dated).distinctBy { it.flightId }
}
