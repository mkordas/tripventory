package io.tripventory.shared.connect

import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil

enum class Verdict { INCLUDED, CHECK, RISK, UNKNOWN }
enum class Network { LAND, ONBOARD, UNCONFIRMED }
enum class Zone { EU, EEA, EXTENSION, CHECK, OCT, OUTSIDE }

data class Allowance(
    val line: String,
    val destinations: Set<String>,
    val from: LocalDate,
    val through: LocalDate,
    val remainingMb: Long? = null,
    val measured: LocalDate? = null,
)

data class Visit(
    val destination: String,
    val day: LocalDate,
    val line: String? = null,
    val savedLine: String? = null,
    val network: Network = Network.LAND,
    val allowance: Allowance? = null,
    val plannedMb: Long? = null,
    val alternativeTariff: Boolean = false,
    val alreadyConnected: Boolean = false,
    val esim: Boolean? = null,
    val alternativesRequested: Boolean = false,
)

data class Advice(
    val verdict: Verdict,
    val onboard: Boolean,
    val shortage: Boolean,
    val stale: Boolean,
    val compareEsim: Boolean,
    val hasAllowance: Boolean,
)

const val EU_SOURCE = "https://digital-strategy.ec.europa.eu/en/policies/roaming"
const val OCT_SOURCE = "https://international-partnerships.ec.europa.eu/countries/overseas-countries-and-territories_en"
const val COVERAGE_SOURCE = "https://europa.eu/youreurope/citizens/consumers/internet-telecoms/mobile-roaming-costs/index_en.htm"
const val CHECKED = "2027-01-01"
private val extension = LocalDate(2026, 1, 1)


class RoamingRules private constructor(private val zones: Map<String, Zone>, private val deadlines: Map<String, LocalDate>) {
    companion object {
        val empty = RoamingRules(emptyMap(), emptyMap())

        fun parse(raw: String): RoamingRules {
            val dates = mutableMapOf<String, LocalDate>()
            val zones = mutableMapOf<String, Zone>()
            for (row in raw.lineSequence().filter { it.isNotBlank() }) {
                val fields = row.split('\t')
                require(fields.size == 3)
                val zone = Zone.valueOf(fields.first())
                for (key in fields.last().split(' ')) {
                    dates[key] = LocalDate.parse(fields[1])
                    require(key.matches(Regex("[A-Z_]+")) && zones.put(key, zone) == null)
                }
            }
            // Older installed catalogues lack OUTSIDE. Unlisted keys must remain unknown.
            require(zones.values.containsAll(Zone.entries.filterNot { it == Zone.OUTSIDE }))
            return RoamingRules(zones, dates)
        }
    }

    private fun deadline(visit: Visit): LocalDate {
        val origin = deadlines[visit.line ?: visit.savedLine] ?: return LocalDate(1970, 1, 1)
        return minOf(origin, deadlines[visit.destination] ?: origin)
    }

    fun source(key: String) = when (zones[key]) {
        Zone.OCT -> OCT_SOURCE
        Zone.OUTSIDE, Zone.CHECK -> COVERAGE_SOURCE
        else -> EU_SOURCE
    }

    /** A package valid on arrival may still expire before the end of the selected stay. */
    fun forStay(visit: Visit, today: LocalDate, days: Int): Advice {
        require(days > 0)
        val arrival = decide(visit, today)
        if (arrival.verdict != Verdict.INCLUDED) return arrival
        val through = if (arrival.hasAllowance) requireNotNull(visit.allowance).through else deadline(visit)
        return if (visit.day.daysUntil(through) >= days - 1) arrival
            else arrival.copy(verdict = Verdict.CHECK, stale = !arrival.hasAllowance)
    }

    // Both sides use canonical map keys. Never fall back to a sovereign, country prefix or BQ.
    fun decide(visit: Visit, today: LocalDate): Advice = with(visit) {
        val sim = line ?: savedLine
        val origin = zones[sim]
        val target = zones[destination]
        val onboard = network == Network.ONBOARD
        val stale = origin != null && target != null && maxOf(today, day) > deadline(visit)
        val active = allowance?.takeIf {
            it.line == sim && destination in it.destinations && day in it.from..it.through
        }
        val remaining = active?.remainingMb?.takeIf { active.measured == today && it >= 0 }
        val shortage = remaining != null && (remaining == 0L || (plannedMb != null && remaining < plannedMb))
        val euPair = origin == Zone.EU || target == Zone.EU
        val standard = when {
            origin == null || target == null || sim == destination -> false
            origin == Zone.EXTENSION || target == Zone.EXTENSION -> euPair && day >= extension
            else -> origin in listOf(Zone.EU, Zone.EEA) && target in listOf(Zone.EU, Zone.EEA)
        }
        val verdict = when {
            onboard -> Verdict.RISK
            network != Network.LAND || sim.isNullOrBlank() || destination.isBlank() -> Verdict.UNKNOWN
            shortage -> Verdict.RISK
            active != null && remaining == null -> Verdict.CHECK
            active != null -> Verdict.INCLUDED
            alternativeTariff -> Verdict.CHECK
            stale || day < LocalDate(2022, 7, 1) || origin != Zone.EU && !standard -> Verdict.UNKNOWN
            sim == destination -> Verdict.UNKNOWN
            standard -> Verdict.INCLUDED
            target == Zone.OCT -> Verdict.RISK
            target == Zone.OUTSIDE && sim == "POL" && day >= LocalDate(2027, 1, 1) -> Verdict.RISK
            target == Zone.CHECK || target == Zone.EXTENSION -> Verdict.CHECK
            else -> Verdict.UNKNOWN
        }
        val compare = network == Network.LAND && esim == true && !alreadyConnected &&
            !sim.isNullOrBlank() && destination.isNotBlank() && sim != destination &&
            (shortage || verdict == Verdict.RISK || alternativesRequested)
        Advice(verdict, onboard, shortage, stale, compare, active != null)
    }
}
