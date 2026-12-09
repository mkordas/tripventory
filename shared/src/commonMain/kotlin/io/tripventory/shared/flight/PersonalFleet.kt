package io.tripventory.shared.flight

import io.tripventory.shared.domain.AircraftRarity

/** One flown flight reduced to its aircraft; both fields are optional because providers and manual entry often omit them. */
data class FlownAircraft(val typeCode: String?, val registration: String?)

/** What the catalogue says about an aircraft type; [produced] is airframes built, [classic] a retired icon. */
data class AircraftTypeInfo(val icao: String, val label: String, val produced: Int, val classic: Boolean)

/** A collected aircraft type: how often it was flown and on which tails. [rarity] is null when the type is not in the catalogue. */
data class FleetEntry(
    val typeCode: String,
    val label: String,
    val rarity: AircraftRarity?,
    val flights: Int,
    /** Registration -> flights on that tail, most repeated first. Only registrations the user actually has are listed. */
    val tails: List<Pair<String, Int>>
) {
    val repeatTails: List<Pair<String, Int>> get() = tails.filter { it.second > 1 }
}

/** Personal Aircraft Fleet (TV-225): derived at read time from completed flights; a missing type or tail is never invented. */
object PersonalFleet {
    fun build(flown: List<FlownAircraft>, catalogue: Map<String, AircraftTypeInfo>): List<FleetEntry> =
        flown.mapNotNull { f -> f.typeCode?.trim()?.uppercase()?.takeIf(String::isNotEmpty)?.let { it to f.registration?.trim()?.uppercase()?.takeIf(String::isNotEmpty) } }
            .groupBy({ it.first }, { it.second })
            .map { (code, tails) ->
                val info = catalogue[code]
                FleetEntry(
                    typeCode = code,
                    label = info?.label ?: code,
                    rarity = info?.let { AircraftRarity.of(it.produced, it.classic) },
                    flights = tails.size,
                    tails = tails.filterNotNull().groupingBy { it }.eachCount().toList().sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
                )
            }
            // Rarest first (MYTHIC has the lowest ordinal); unknown types last, then most flown.
            .sortedWith(compareBy<FleetEntry> { it.rarity?.ordinal ?: Int.MAX_VALUE }.thenByDescending { it.flights }.thenBy { it.typeCode })
}
