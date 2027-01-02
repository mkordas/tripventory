package io.tripventory.founder.application

import io.tripventory.experience.application.ExperienceCatalogueSource
import io.tripventory.footprint.application.UserFootprintFacts
import io.tripventory.footprint.application.UserFootprintRepository
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.founder.infrastructure.jdbc.JdbcFounderRepository
import io.tripventory.geography.application.AirportFactCode
import io.tripventory.geography.application.AirportKnowledgeCatalogueSource
import io.tripventory.shared.api.ExperienceFactorCode
import io.tripventory.shared.api.ExperienceMeasureUnit
import io.tripventory.shared.api.ExperienceMeasurementDto
import io.tripventory.shared.api.FactorFactState
import io.tripventory.shared.api.FounderFactDto
import io.tripventory.shared.domain.footprint.FlightPrecision
import io.tripventory.shared.domain.footprint.AirportState
import kotlinx.datetime.toJavaLocalDate
import org.springframework.stereotype.Component
import java.security.MessageDigest
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/** What the founder's own history says about one place today. */
class PlaceEvidence(val present: Boolean, val transitOnly: Boolean, private val spans: List<ClosedRange<LocalDate>>) {
    /** True when a recorded date falls in this month. A visit known only by its year proves no month. */
    fun covers(month: LocalDate): Boolean = spans.any { it.start < month.plusMonths(1) && it.endInclusive >= month }
}

/** Reads the same footprint rules as every traveller's map. It stores nothing, so a deleted visit ends a claim at once. */
@Component
class FounderEvidence(private val footprint: UserFootprintService, private val history: UserFootprintRepository) {
    fun of(user: UUID, place: UUID, entityType: String): PlaceEvidence {
        val id = place.toString()
        val facts = if (entityType == "ATTRACTION" || entityType == "TRANSPORT_HUB") history.loadFactsAbout(user, setOf(id)) else history.loadFacts(user)
        val result = footprint.projection(user, facts).result
        if (entityType == "AIRPORT") {
            val states = result.airports[id]?.states.orEmpty()
            return PlaceEvidence(states.isNotEmpty(), states.isNotEmpty() && states == setOf(AirportState.FLOWN_TRANSIT), airportSpans(facts, id))
        }
        val sources = (result.places[id] ?: result.cities[id] ?: result.territorialUnits[id]).orEmpty().mapTo(hashSetOf()) { it.sourceId }
        return PlaceEvidence(sources.isNotEmpty(), false, spans(facts) { it in sources })
    }

    private fun airportSpans(facts: UserFootprintFacts, airport: String): List<ClosedRange<LocalDate>> {
        val visits = facts.visits.filter { it.entityId == airport }.mapTo(hashSetOf()) { it.id }
        val flights = facts.flights.filter { !it.contextOnly && it.precision != FlightPrecision.YEAR }.flatMap { flight ->
            listOfNotNull(flight.departLocalDate.takeIf { flight.departureAirportId == airport }, flight.arriveLocalDate.takeIf { flight.arrivalAirportId == airport })
                .map { it.toJavaLocalDate() }.map { if (flight.precision == FlightPrecision.MONTH) month(it) else it..it }
        }
        return flights + spans(facts) { it in visits }
    }

    private fun spans(facts: UserFootprintFacts, chosen: (String) -> Boolean): List<ClosedRange<LocalDate>> = buildList {
        facts.visits.filter { chosen(it.id) }.forEach { visit ->
            val start = visit.occurredOn?.toJavaLocalDate() ?: return@forEach
            when (visit.precision) {
                "EXACT_DAY" -> add(start..start)
                "MONTH" -> add(month(start))
                "DATE_RANGE" -> add(start..maxOf(start, visit.endsOn?.toJavaLocalDate() ?: start))
            }
        }
        facts.stops.filter { chosen(it.id) }.forEach { stop ->
            val start = (stop.stopStartsOn ?: stop.stopEndsOn)?.toJavaLocalDate()
            if (start != null) add(start..maxOf(start, (stop.stopEndsOn ?: stop.stopStartsOn)!!.toJavaLocalDate()))
            else {
                // Without its own date a stop inherits the trip's month only when the whole trip fits in one.
                val from = stop.tripStartsOn?.toJavaLocalDate() ?: return@forEach
                val to = stop.tripEndsOn?.toJavaLocalDate() ?: return@forEach
                if (YearMonth.from(from) == YearMonth.from(to)) add(from..to)
            }
        }
        facts.achievements.filter { chosen(it.id) }.forEach { fact -> fact.occurredOn?.toJavaLocalDate()?.let { add(it..it) } }
    }

    private fun month(day: LocalDate): ClosedRange<LocalDate> = YearMonth.from(day).let { it.atDay(1)..it.atEndOfMonth() }
}

/** The catalogue value a check confirms, as an opaque version. Null when the catalogue has no such value for the place. */
fun interface FounderFactSource {
    fun version(place: UUID, fact: String, today: LocalDate): String?

    /** A related catalogue row lets us expire a note, but cannot by itself verify arbitrary prose. */
    fun confirms(place: UUID, fact: FounderFactDto, today: LocalDate): Boolean = false
}

/** Only an exact, unscoped amount is comparable. No guessing currency, ranges, zones or ticket classes. */
internal fun matchesFounderPrice(fact: FounderFactDto, measurement: ExperienceMeasurementDto): Boolean {
    if (fact.scope.isNotBlank() || measurement.unit != ExperienceMeasureUnit.CURRENCY_MINOR ||
        measurement.minimum != measurement.maximum) return false
    val amount = java.math.BigDecimal.valueOf(measurement.minimum, measurement.currencyScale ?: return false)
    val tokens = fact.value.trim().split(Regex("\\s+"))
    if (tokens.size != 2 || tokens.last() != measurement.currency) return false
    val number = tokens.first().replace(',', '.')
    if (!number.matches(Regex("[0-9]+([.][0-9]+)?"))) return false
    val value = number.toBigDecimalOrNull() ?: return false
    return value.scale() <= amount.scale() && value.compareTo(amount) == 0
}

/** Binds a check to the visit-planning and airport catalogues that Tripventory already publishes. */
@Component
class CatalogueFactSource(
    private val experience: ExperienceCatalogueSource,
    private val airports: AirportKnowledgeCatalogueSource,
    private val repository: JdbcFounderRepository,
) : FounderFactSource {
    override fun confirms(place: UUID, fact: FounderFactDto, today: LocalDate): Boolean {
        val code = when (fact.fact) {
            "PARKING_PRICE" -> ExperienceFactorCode.PARKING_COST
            "TICKET_PRICE" -> ExperienceFactorCode.ADMISSION_PRICE
            else -> return false // Airport-wide availability is not terminal access, nor is a rail link a transfer time.
        }
        val row = experience.factorsOf(place, today).singleOrNull { it.code == code } ?: return false
        if (row.factState != null && row.factState != FactorFactState.PRESENT) return false
        return matchesFounderPrice(fact, row.measurement ?: return false)
    }

    override fun version(place: UUID, fact: String, today: LocalDate): String? {
        val factors = FACTORS[fact]?.let { codes -> experience.factorsOf(place, today).filter { it.code in codes } }.orEmpty()
            .map { listOf(it.code, it.factState, it.severity, it.measurement, it.detailKey, it.sourceUrls) }
        val known = AIRPORT_FACTS[fact]?.let { codes ->
            repository.iata(place)?.let { airports.factsFor(it, place, today) }.orEmpty().filter { it.code in codes }
        }.orEmpty().map { listOf(it.code, it.value, it.sourceUrl) }
        // The review date is left out: confirming the same value again does not end a check.
        return (factors + known).takeIf { it.isNotEmpty() }?.let { sha256(it.toString()) }
    }

    private companion object {
        val FACTORS = mapOf(
            "PARKING_PRICE" to setOf(ExperienceFactorCode.PARKING_COST),
            "TICKET_PRICE" to setOf(ExperienceFactorCode.ADMISSION_PRICE, ExperienceFactorCode.FREE_ENTRY),
            "OPENING_HOURS" to setOf(ExperienceFactorCode.WEEKLY_CLOSURE),
            "ACCESS_ROUTE" to setOf(ExperienceFactorCode.CORE_ACCESS_RESTRICTED, ExperienceFactorCode.PARTIAL_ACCESS),
        )
        val AIRPORT_FACTS = mapOf(
            "OPENING_HOURS" to setOf(AirportFactCode.OPEN_24H),
            "LOUNGE_ACCESS" to setOf(AirportFactCode.AIRSIDE_LOUNGES, AirportFactCode.PAY_PER_USE_LOUNGE),
            "TRANSFER_TIME" to setOf(AirportFactCode.CITY_RAIL_LINK, AirportFactCode.CITY_RAIL_MIN),
        )
    }
}

internal fun sha256(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
