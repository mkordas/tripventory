package io.tripventory.compose.overview.marginnote

import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextAviation
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.flightPotentialAssumptionText
import io.tripventory.compose.overview.MarginNote
import io.tripventory.compose.overview.MarginNoteAction
import io.tripventory.compose.records.evidenceLabel
import io.tripventory.compose.records.marginRoute
import io.tripventory.compose.timeline.yearsAgoKey
import io.tripventory.shared.api.AirportContactCountryDto
import io.tripventory.shared.api.FlightPotentialDto
import io.tripventory.shared.api.LastMemberDto
import io.tripventory.shared.api.LostToTimeContactDto
import io.tripventory.shared.api.OnThisDayEntryDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.marginalia.MarginFact
import io.tripventory.shared.marginalia.MarginaliaFormatter

internal object UiTextMarginNoteLive {
    const val OPEN_LOGBOOK = "marginnote.open_logbook"
    const val OPEN_FLIGHT = "marginnote.open_flight"
    const val OPEN_PLACE = "marginnote.open_place"
    const val OPEN_COUNTRIES = "marginnote.open_countries"
    const val SCENARIO_COUNTRIES = "marginnote.scenario_countries"
    const val SCENARIO_SETS = "marginnote.scenario_sets"
    const val SCENARIO_AIRPORTS = "marginnote.scenario_airports"
}

/** Builds a note only from fields the producer actually returned. */
internal fun onThisDayNote(entry: OnThisDayEntryDto, strings: UiStrings): MarginNote? {
    val title = entry.title.trim().takeIf { it.isNotEmpty() } ?: return null
    val years = strings.text(yearsAgoKey(entry.yearsAgo), entry.yearsAgo)
    val evidence = listOfNotNull(years, entry.subtitle?.trim()?.takeIf { it.isNotEmpty() }).joinToString(" · ")
    return MarginNote(
        providerId = MarginNoteSlotIds.ON_THIS_DAY,
        candidateId = entry.activityId,
        sentence = title,
        evidence = evidence,
        action = MarginNoteAction(strings.text(UiTextMarginNoteLive.OPEN_LOGBOOK), AppRoute.Logbook),
    )
}

internal fun scenarioNote(
    flight: SavedFlightOption,
    potential: FlightPotentialDto,
    strings: UiStrings,
): MarginNote? {
    if (potential.flightId != flight.id || potential.version != flight.rowVersion) return null
    val variants = potential.variants
    if (variants.isEmpty() || variants.any { it.truncated }) return null
    val gained = variants.map { variant -> variant.countries.count { !it.beforeCounted && it.afterCounted } }
    val sentence = when {
        gained.all { it > 0 } && gained.distinct().size == 1 ->
            strings.text(UiTextMarginNoteLive.SCENARIO_COUNTRIES, gained.first())
        variants.all { variant ->
            variant.setProgress.any { it.state == "AVAILABLE" && it.afterCollected > it.beforeCollected }
        } -> strings.text(UiTextMarginNoteLive.SCENARIO_SETS)
        variants.all { variant -> variant.airports.any { it.afterStates.toSet() != it.beforeStates.toSet() } } -> strings.text(UiTextMarginNoteLive.SCENARIO_AIRPORTS)
        else -> return null
    }
    val assumption = variants.singleOrNull()?.assumption?.let { flightPotentialAssumptionText(it, strings) }
    val evidence = listOfNotNull(
        flight.flightNumber.takeIf { it.isNotBlank() },
        flight.routeLabel.takeIf { it.isNotBlank() },
        assumption,
    ).joinToString(" · ").ifBlank { null }
    return MarginNote(
        providerId = MarginNoteSlotIds.SCENARIO,
        candidateId = flight.id,
        sentence = sentence,
        evidence = evidence,
        action = MarginNoteAction(strings.text(UiTextMarginNoteLive.OPEN_FLIGHT), AppRoute.FlightDetail(flight.id)),
    )
}

internal fun withinReachNote(member: LastMemberDto, strings: UiStrings): MarginNote? {
    val name = member.name.trim().takeIf { it.isNotEmpty() } ?: return null
    if (member.setCount <= 0) return null
    return MarginNote(
        providerId = MarginNoteSlotIds.WITHIN_REACH,
        candidateId = member.geoEntityId,
        sentence = name,
        evidence = strings.text(UiTextWorld.EXPLORE_LAST_MEMBER_SETS, member.setCount),
        action = MarginNoteAction(strings.text(UiTextMarginNoteLive.OPEN_PLACE), AppRoute.EntityCard(member.geoEntityId)),
    )
}

internal fun airportOnlyNote(country: AirportContactCountryDto, strings: UiStrings): MarginNote? {
    val name = country.name.trim().takeIf { it.isNotEmpty() } ?: return null
    return MarginNote(
        providerId = MarginNoteSlotIds.AIRPORT_ONLY,
        candidateId = country.unitId,
        sentence = name,
        evidence = strings.text("airportcontact.explain"),
        action = MarginNoteAction(
            strings.text(UiTextMarginNoteLive.OPEN_COUNTRIES),
            AppRoute.Explore(section = "countries"),
        ),
    )
}

internal fun historicAirportNote(item: LostToTimeContactDto, strings: UiStrings): MarginNote? {
    val place = listOfNotNull(item.iataCode?.takeIf { it.isNotBlank() }, item.airportName.trim().takeIf { it.isNotEmpty() })
        .joinToString(" · ")
        .ifBlank { return null }
    val headline = strings.text(
        if (item.contact == "ARRIVAL") UiTextAviation.AIRPORT_LOST_LANDED else UiTextAviation.AIRPORT_LOST_DEPARTED,
        place,
    )
    val evidence = listOfNotNull(
        item.localDate.takeIf { it.isNotBlank() },
        item.flightNumber?.takeIf { it.isNotBlank() },
        item.closedOn.takeIf { it.isNotBlank() }?.let { strings.text(UiTextAviation.AIRPORT_LOST_CLOSED, it) },
    ).joinToString(" · ").ifBlank { null }
    return MarginNote(
        providerId = MarginNoteSlotIds.HISTORIC,
        candidateId = "${item.flightId}:${item.airportId}:${item.contact}",
        sentence = headline,
        evidence = evidence,
        action = MarginNoteAction(strings.text(UiTextMarginNoteLive.OPEN_FLIGHT), AppRoute.FlightDetail(item.flightId)),
    )
}

internal fun marginaliaNote(
    fact: MarginFact,
    templates: Map<String, String>,
    strings: UiStrings,
): MarginNote? {
    val sentence = MarginaliaFormatter.render(fact, templates, strings.language.code) ?: return null
    val caveats = fact.notes.mapNotNull { MarginaliaFormatter.renderNote(it, templates) }
    val evidence = caveats.ifEmpty {
        listOfNotNull(fact.evidence.firstOrNull()?.let { strings.text(evidenceLabel(it.kind)) })
    }.joinToString(" · ").ifBlank { null }
    val route = fact.evidence.firstOrNull()?.let(::marginRoute) ?: AppRoute.Flights
    val actionLabel = fact.evidence.firstOrNull()?.let { strings.text(evidenceLabel(it.kind)) }
        ?: strings.text(UiTextMarginNoteLive.OPEN_FLIGHT)
    return MarginNote(
        providerId = MarginNoteSlotIds.marginalia(fact.id),
        sentence = sentence,
        evidence = evidence,
        action = MarginNoteAction(actionLabel, route),
    )
}
