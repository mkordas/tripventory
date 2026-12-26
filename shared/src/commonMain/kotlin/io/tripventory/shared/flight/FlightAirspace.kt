package io.tripventory.shared.flight

import io.tripventory.shared.domain.GeoCoordinate
import kotlinx.datetime.LocalDate

/** Offline drawing assumptions. No inference about flown distance, flight legality or visits. */
class FlightAirspace private constructor(
    private val regions: Map<String, List<Airspace>>,
    private val operators: Map<String, Operator>,
    private val restrictions: List<Restriction>
) {
    private data class Operator(val scope: String, val avoidsRussiaFrom: LocalDate?) {
        fun matches(authority: String, date: LocalDate) = when (authority) {
            "EU" -> scope == "EU" || scope == "FR" || (scope == "UK" && date.year <= 2020)
            else -> scope == authority
        }
    }

    private data class Restriction(val start: LocalDate, val end: LocalDate?, val scope: String, val areas: List<String>)

    internal data class Profile(
        val active: Set<String> = emptySet(),
        val guard: Set<String> = emptySet(),
        val uncertain: Set<String> = emptySet(),
        val wind: Double = 0.0
    )

    // The graph uses canonical endpoint order. Reverse the wind for a reversed traversal.
    internal fun profile(input: FlightRouteInput, a: GeoCoordinate, b: GeoCoordinate, reversed: Boolean): Profile {
        val policy = profile(input)
        fun GeoCoordinate.europe() = latitude in 35.0..72.0 && longitude in -15.0..35.0
        fun GeoCoordinate.northeastAsia() = latitude in 30.0..46.0 && longitude in 125.0..146.0
        if ("RU" !in policy.active || !(a.europe() && b.northeastAsia() || b.europe() && a.northeastAsia())) return policy
        return policy.copy(wind = if (reversed) -0.10 else 0.10)
    }

    internal fun profile(input: FlightRouteInput): Profile {
        val date = input.departureDate ?: return Profile()
        val last = input.departureSpanEnd ?: date
        if (last < date) return Profile()
        val operator = operators[input.operatorCode?.trim()?.uppercase()]
        val active = mutableSetOf<String>()
        val uncertain = mutableSetOf<String>()
        for (rule in restrictions) {
            if (last < rule.start || rule.end != null && date > rule.end) continue
            if (rule.scope != "ALL" && operator != null && !operator.matches(rule.scope, date)) continue
            val partial = date < rule.start || rule.end != null && last > rule.end
            if (partial || rule.scope != "ALL" && operator == null) uncertain.addAll(rule.areas)
            else active.addAll(rule.areas)
        }
        val from = operator?.avoidsRussiaFrom
        when {
            from != null && date >= from -> active.add("RU")
            from != null && last >= from -> uncertain.add("RU")
            operator == null && last >= firstRussianRestriction -> uncertain.add("RU")
        }
        // Close artificial gaps on long detours without triggering corrections on a coastal graze.
        val guard = if ("RU" in active) setOf("BY", "KP") - active else emptySet()
        return Profile(active, guard, uncertain - active)
    }

    internal fun predict(a: GeoCoordinate, b: GeoCoordinate, profile: Profile): List<GeoCoordinate>? {
        if (profile.active.isEmpty()) return null
        // The national closure covers the entire envelope, including its coastal margins.
        val active = profile.active.flatMap { region ->
            val areas = regions.getValue(region)
            if (region == "UA") areas.map { it.copy(coreKm = it.radiusKm) } else areas
        }
        val guard = profile.guard.flatMap(regions::getValue).map { it.copy(coreKm = 0.0) }
        return sphericalDetour(a, b, active + guard, profile.uncertain.flatMap(regions::getValue), profile.wind)
            ?: if ("UA" in profile.active && crossesAirspace(a, b, regions.getValue("UA"))) emptyList() else null
    }

    private val firstRussianRestriction = operators.values.mapNotNull { it.avoidsRussiaFrom }.min()

    companion object {
        fun parse(areas: String, carriers: String, history: String): FlightAirspace {
            fun rows(text: String) = text.lineSequence().drop(1).filter { it.isNotBlank() }.map { it.split('\t') }
            val regions = rows(areas).groupBy({ it[0] }) {
                val centre = GeoCoordinate(it[2].toDouble(), it[3].toDouble())
                val core = it[4].toDouble()
                val radius = it[5].toDouble()
                require(radius in 1.0..9000.0 && core >= 0 && core < radius)
                Airspace(centre, core, radius, longBypass = it[0] in setOf("RU", "PK", "IN"))
            }
            val operators = mutableMapOf<String, Operator>()
            for ((day, scope, codes) in rows(carriers)) {
                val operator = Operator(scope, if (day == "open") null else LocalDate.parse(day))
                for (code in codes.split(' ')) {
                    require(code.length in 2..3 && code !in operators)
                    operators[code] = operator
                }
            }
            // Flight level, registration and partial FIR boundaries aren't available to this map.
            val restrictions = rows(history).mapNotNull { row ->
                require(row.size == 6)
                if (row[4] != "avoid") return@mapNotNull null
                val start = LocalDate.parse(row[0])
                val end = if (row[1] == "-") null else LocalDate.parse(row[1])
                val ids = row[3].split(',')
                require(end == null || start <= end)
                require(ids.all(regions::containsKey))
                require(row[2] == "ALL" || operators.values.any { it.scope == row[2] })
                Restriction(start, end, row[2], ids)
            }.toList()
            return FlightAirspace(regions, operators, restrictions)
        }
    }
}
