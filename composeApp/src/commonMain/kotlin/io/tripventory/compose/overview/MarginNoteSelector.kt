package io.tripventory.compose.overview

import io.tripventory.shared.domain.AppRoute
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

/** One-tap way from a margin note into the screen that owns its fact. */
internal data class MarginNoteAction(val label: String, val route: AppRoute)

/** One sentence in large type, its evidence line and at most one action. Every field comes from the producer. */
internal data class MarginNote(
    val providerId: String,
    val sentence: String,
    val evidence: String? = null,
    val action: MarginNoteAction? = null,
    val candidateId: String = providerId
)

/**
 * Producer of margin notes (TV-396). One [load] is exactly one bounded read and returns null when it has nothing
 * to say. A provider never fabricates a note; offline or failing reads must return null or throw.
 */
internal interface MarginNoteProvider {
    val id: String

    /** Fixed-priority providers are tried in list order; pool providers rotate by local day-of-year behind them. */
    val rotates: Boolean get() = false

    suspend fun load(): MarginNote?
    suspend fun loadFor(candidateId: String?): MarginNote? = load()
}

/** Empty default; Overview injects the live TV-374 adapters. Tests keep this list empty. */
internal object MarginNoteProviders {
    val production: List<MarginNoteProvider> = emptyList()
}

/** Per-account, per-day persisted choice: which provider won today and whether the user said "Not today". */
@Serializable
internal data class MarginNoteDayState(
    val date: String = "",
    val providerId: String? = null,
    val dismissed: Boolean = false,
    val candidateId: String? = null
)

internal object MarginNoteSelector {
    const val MAX_READS = 3

    /** Candidate order: fixed-priority providers, then the rotating pool shifted by [dayOfYear]. */
    fun order(providers: List<MarginNoteProvider>, dayOfYear: Int): List<MarginNoteProvider> {
        val fixed = providers.filter { !it.rotates }
        val pool = providers.filter { it.rotates }
        if (pool.isEmpty()) return fixed
        val shift = ((dayOfYear % pool.size) + pool.size) % pool.size
        return fixed + pool.drop(shift) + pool.take(shift)
    }

    /**
     * Tries at most [MAX_READS] candidates, the first non-empty note wins. Today's earlier winner goes first so the
     * note stays fixed for the account and date. A failing read counts as empty; cancellation always propagates.
     */
    suspend fun select(
        providers: List<MarginNoteProvider>,
        date: LocalDate,
        previousWinnerId: String?,
        previousCandidateId: String? = null,
        current: () -> Boolean = { true },
    ): MarginNote? {
        val ordered = order(providers, date.dayOfYear)
        val sticky = ordered.firstOrNull { it.id == previousWinnerId }
        val candidates = (listOfNotNull(sticky) + ordered.filter { it !== sticky }).take(MAX_READS)
        for (candidate in candidates) {
            requireMarginNoteCurrent(current)
            val note = try {
                candidate.loadFor(previousCandidateId.takeIf { candidate === sticky })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            requireMarginNoteCurrent(current)
            if (note != null && note.sentence.isNotBlank()) {
                return note.copy(
                    providerId = candidate.id,
                    evidence = note.evidence?.takeIf { it.isNotBlank() },
                    action = note.action?.takeIf { it.label.isNotBlank() }
                )
            }
        }
        return null
    }

    /**
     * Resolves the card for one load. Reads nothing when the section is off, dismissed for [date], or there are no
     * providers; a changed date discards yesterday's state.
     */
    suspend fun resolve(
        enabled: Boolean,
        providers: List<MarginNoteProvider>,
        date: LocalDate,
        state: MarginNoteDayState,
        online: Boolean = true,
        current: () -> Boolean = { true },
    ): MarginNoteResolution {
        val today = if (state.date == date.toString()) state else MarginNoteDayState(date = date.toString())
        if (!enabled || !online || providers.isEmpty() || today.dismissed) return MarginNoteResolution(null, today)
        val note = select(providers, date, today.providerId, today.candidateId, current)
        return MarginNoteResolution(note, if (note == null) today else today.copy(
            providerId = note.providerId, candidateId = note.candidateId,
        ))
    }
}

internal data class MarginNoteResolution(val note: MarginNote?, val state: MarginNoteDayState)

internal suspend fun requireMarginNoteCurrent(current: () -> Boolean) {
    currentCoroutineContext().ensureActive()
    if (!current()) throw CancellationException("Margin note load retired")
}
