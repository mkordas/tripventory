package io.tripventory.compose.overview.marginnote

import io.tripventory.compose.UiStrings
import io.tripventory.compose.overview.MarginNote
import io.tripventory.compose.overview.MarginNoteProvider
import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.shared.api.MarginaliaAvailability
import io.tripventory.shared.api.MarginaliaSummaryDto
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.marginalia.MarginaliaFormatter
import io.tripventory.shared.resources.Utf8Properties
import kotlin.time.Clock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn

/** One lazy TV-411 read and one template pack, shared by every Marginalia slot in this load. */
internal class MarginaliaSession(
    private val reads: MarginNoteReads,
    private val language: String,
    private val templatesOverride: Map<String, String>? = null,
) {
    var httpReads: Int = 0
        private set
    private var summary: MarginaliaSummaryDto? = null
    private var summaryFailed = false
    private var loaded = false
    private var templates: Map<String, String>? = templatesOverride

    suspend fun fact(id: String) = summary()?.facts?.firstOrNull { it.id == id }?.toFact()

    suspend fun templates(): Map<String, String>? {
        templates?.let { return it }
        val loadedPack = runCatching {
            Utf8Properties.parseStrict(
                readBundledResourceBytes("files/catalogue/marginalia-i18n/$language.properties").decodeToString(),
            )
        }.getOrNull()
        templates = loadedPack
        return loadedPack
    }

    private suspend fun summary(): MarginaliaSummaryDto? {
        if (loaded) return summary?.takeIf { !summaryFailed && it.availability == MarginaliaAvailability.AVAILABLE }
        loaded = true
        httpReads++
        val result = runCatching { reads.marginalia() }
        if (result.isFailure) {
            summaryFailed = true
            return null
        }
        summary = result.getOrNull()
        return summary?.takeIf { it.availability == MarginaliaAvailability.AVAILABLE }
    }
}

internal fun liveMarginNoteProviders(
    reads: MarginNoteReads,
    flights: List<SavedFlightOption>,
    strings: UiStrings,
    today: () -> LocalDate = { Clock.System.todayIn(TimeZone.currentSystemDefault()) },
    templates: Map<String, String>? = null,
): List<MarginNoteProvider> {
    val session = MarginaliaSession(reads, strings.language.code, templates)
    val pool = marginNotePoolIds().map { slot ->
        when (slot) {
            MarginNoteSlotIds.WITHIN_REACH -> WithinReachProvider(reads, strings)
            MarginNoteSlotIds.AIRPORT_ONLY -> AirportOnlyProvider(reads, strings)
            MarginNoteSlotIds.HISTORIC -> HistoricAirportProvider(reads, strings)
            else -> MarginaliaFactProvider(slot.removePrefix("marginalia:"), session, strings)
        }
    }
    return listOf(OnThisDayProvider(reads, strings, today), ScenarioProvider(reads, flights, strings, today)) + pool
}

private class OnThisDayProvider(
    private val reads: MarginNoteReads,
    private val strings: UiStrings,
    private val today: () -> LocalDate,
) : MarginNoteProvider {
    override val id = MarginNoteSlotIds.ON_THIS_DAY
    override suspend fun load(): MarginNote? {
        val day = today()
        val page = reads.onThisDay(day.toString())
        if (page.date != day.toString()) return null
        val entry = page.highlights.firstOrNull() ?: page.entries.firstOrNull() ?: return null
        return onThisDayNote(entry, strings)
    }
}

private class ScenarioProvider(
    private val reads: MarginNoteReads,
    private val flights: List<SavedFlightOption>,
    private val strings: UiStrings,
    private val today: () -> LocalDate,
) : MarginNoteProvider {
    override val id = MarginNoteSlotIds.SCENARIO
    override suspend fun load(): MarginNote? {
        val flight = soonestPlannedFlight(flights, today()) ?: return null
        val potential = reads.flightPotential(flight.id) ?: return null
        return scenarioNote(flight, potential, strings)
    }
}

private class MarginaliaFactProvider(
    private val factId: String,
    private val session: MarginaliaSession,
    private val strings: UiStrings,
) : MarginNoteProvider {
    override val id = MarginNoteSlotIds.marginalia(factId)
    override val rotates = true
    override suspend fun load(): MarginNote? {
        val fact = session.fact(factId) ?: return null
        val templates = session.templates() ?: return null
        if (MarginaliaFormatter.render(fact, templates, strings.language.code) == null) return null
        return marginaliaNote(fact, templates, strings)
    }
}

private class WithinReachProvider(
    private val reads: MarginNoteReads,
    private val strings: UiStrings,
) : MarginNoteProvider {
    override val id = MarginNoteSlotIds.WITHIN_REACH
    override val rotates = true
    override suspend fun load(): MarginNote? =
        reads.lastMembers().firstOrNull()?.let { withinReachNote(it, strings) }
}

private class AirportOnlyProvider(
    private val reads: MarginNoteReads,
    private val strings: UiStrings,
) : MarginNoteProvider {
    override val id = MarginNoteSlotIds.AIRPORT_ONLY
    override val rotates = true
    override suspend fun load(): MarginNote? =
        reads.airportContacts().items.firstOrNull()?.let { airportOnlyNote(it, strings) }
}

private class HistoricAirportProvider(
    private val reads: MarginNoteReads,
    private val strings: UiStrings,
) : MarginNoteProvider {
    override val id = MarginNoteSlotIds.HISTORIC
    override val rotates = true
    override suspend fun load(): MarginNote? =
        reads.lostToTime().items.firstOrNull()?.let { historicAirportNote(it, strings) }
}
