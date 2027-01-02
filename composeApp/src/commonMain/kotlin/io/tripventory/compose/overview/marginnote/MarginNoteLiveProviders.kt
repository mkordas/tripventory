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
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
        val loadedPack = try {
            Utf8Properties.parseStrict(
                readBundledResourceBytes("files/catalogue/marginalia-i18n/$language.properties").decodeToString(),
            )
        } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
        currentCoroutineContext().ensureActive()
        templates = loadedPack
        return loadedPack
    }

    private suspend fun summary(): MarginaliaSummaryDto? {
        if (loaded) return summary?.takeIf { !summaryFailed && it.availability == MarginaliaAvailability.AVAILABLE }
        loaded = true
        httpReads++
        summary = try { reads.marginalia() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { summaryFailed = true; return null }
        currentCoroutineContext().ensureActive()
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
    override suspend fun load(): MarginNote? = loadFor(null)
    override suspend fun loadFor(candidateId: String?): MarginNote? {
        val day = today()
        val page = reads.onThisDay(day.toString())
        if (page.date != day.toString()) return null
        val entries = (page.highlights + page.entries).distinctBy { it.activityId }
        val entry = entries.firstOrNull { it.activityId == candidateId } ?: entries.firstOrNull() ?: return null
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
    override suspend fun load(): MarginNote? = loadFor(null)
    override suspend fun loadFor(candidateId: String?): MarginNote? {
        val day = today()
        val previous = flights.firstOrNull { it.id == candidateId }
            ?.takeIf { soonestPlannedFlight(listOf(it), day) != null }
        val flight = previous ?: soonestPlannedFlight(flights, day) ?: return null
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
    override suspend fun load(): MarginNote? = loadFor(null)
    override suspend fun loadFor(candidateId: String?): MarginNote? {
        val members = reads.lastMembers()
        return (members.firstOrNull { it.geoEntityId == candidateId } ?: members.firstOrNull())
            ?.let { withinReachNote(it, strings) }
    }
}

private class AirportOnlyProvider(
    private val reads: MarginNoteReads,
    private val strings: UiStrings,
) : MarginNoteProvider {
    override val id = MarginNoteSlotIds.AIRPORT_ONLY
    override val rotates = true
    override suspend fun load(): MarginNote? = loadFor(null)
    override suspend fun loadFor(candidateId: String?): MarginNote? {
        val items = reads.airportContacts(candidateId).items
        val country = items.firstOrNull { it.unitId == candidateId } ?: items.firstOrNull()
        return country?.let { airportOnlyNote(it, strings) }
    }
}

private class HistoricAirportProvider(
    private val reads: MarginNoteReads,
    private val strings: UiStrings,
) : MarginNoteProvider {
    override val id = MarginNoteSlotIds.HISTORIC
    override val rotates = true
    override suspend fun load(): MarginNote? = loadFor(null)
    override suspend fun loadFor(candidateId: String?): MarginNote? {
        val notes = reads.lostToTime().items.mapNotNull { historicAirportNote(it, strings) }
        return notes.firstOrNull { it.candidateId == candidateId } ?: notes.firstOrNull()
    }
}
