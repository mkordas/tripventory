package io.tripventory.compose.timelinefilm

import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.shared.domain.timeline.TimelineAnalyzer
import io.tripventory.shared.domain.timeline.TimelineDecoder
import io.tripventory.shared.domain.timeline.TimelineDemo
import io.tripventory.shared.domain.timeline.TimelineEdits
import io.tripventory.shared.domain.timeline.TimelineFacts
import io.tripventory.shared.domain.timeline.TimelineFile
import io.tripventory.shared.domain.timeline.TimelineHistory
import io.tripventory.shared.domain.timeline.TimelineInputLimits
import io.tripventory.shared.domain.timeline.TimelinePlan
import io.tripventory.shared.domain.timeline.TimelinePlanner
import io.tripventory.shared.domain.timeline.TimelineProblem
import io.tripventory.shared.domain.timeline.TimelineReadException
import io.tripventory.shared.domain.timeline.TimelineSceneFinder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

internal sealed interface TimelinePhase {
    data object Start : TimelinePhase
    /** [percent] is null while the places are worked out. */
    data class Working(val percent: Int?) : TimelinePhase
    data class Failed(val problem: TimelineProblem) : TimelinePhase
    data object Ready : TimelinePhase
}

/** What another phone would add, before it is added. */
internal class TimelineAddition(val file: TimelineFile, val history: TimelineHistory, val newMonths: Int, val repeated: Int, val conflicts: Int)

/**
 * One opened history: the files as read, one analysis and the decisions of the person. Everything lives in the memory of the
 * running app. It is never written down, never put into an address and never logged; [clear] and closing the app end it.
 */
internal class TimelineDesk(private val scope: CoroutineScope) {
    var phase by mutableStateOf<TimelinePhase>(TimelinePhase.Start); private set
    var demo by mutableStateOf(false); private set
    var history by mutableStateOf<TimelineHistory?>(null); private set
    var files by mutableStateOf<List<TimelineFile>>(emptyList()); private set
    var addition by mutableStateOf<TimelineAddition?>(null); private set
    /** A problem with a second file, or true when the same file came again. The first analysis stays as it was. */
    var addingProblem by mutableStateOf<TimelineProblem?>(null); private set
    var addedTwice by mutableStateOf(false); private set
    var adding by mutableStateOf(false); private set
    var atlas: TimelineWorldAtlas? = null; private set
    var rings: List<WorldMapRing> = emptyList(); private set

    var edits by mutableStateOf(TimelineEdits()); private set
    private var past by mutableStateOf<List<TimelineEdits>>(emptyList())
    val canUndo: Boolean get() = past.isNotEmpty()
    var importRevision by mutableIntStateOf(0); private set
    private fun applyEdit(next: TimelineEdits) {
        val changesImport = edits.answers != next.answers || edits.splits != next.splits || edits.joins != next.joins
        edits = next
        if (changesImport) {
            importRevision++
            // Corrected places/chapters need a new explicit comparison; a durable saved receipt remains available.
            import.compared = null; import.chosen = emptySet(); import.gapsSeen = false
        }
    }
    fun edit(change: (TimelineEdits) -> TimelineEdits) {
        val next = change(edits)
        if (next == edits) return
        past = (past + edits).takeLast(50); applyEdit(next)
    }
    fun undo() { past.lastOrNull()?.let { applyEdit(it); past = past.dropLast(1) } }

    val facts: TimelineFacts? by derivedStateOf { history?.let { h -> atlas?.let { TimelineFacts(h, it, edits) } } }
    val finder: TimelineSceneFinder? by derivedStateOf { facts?.let(::TimelineSceneFinder) }
    val plan: TimelinePlan? by derivedStateOf { facts?.takeIf { it.countries.isNotEmpty() }?.let { TimelinePlanner.plan(it, finder!!) } }

    /** Questions answered with "I don't know". They change nothing and do not come back. */
    var unsure by mutableStateOf<Set<String>>(emptySet())

    /** The choice for the account. It has its own range and is not touched by anything in the film. */
    val import = TimelineImportState()

    /** Photos the person chose, smaller than they came and only in memory. Where they stand is part of [edits]. */
    val photos = TimelinePhotoState()

    private var job: Job? = null
    private var generation = 0
    val generationStamp: Int get() = generation

    fun open(source: TimelineSource) = start(false) { mine -> read(source) { if (mine == generation) phase = TimelinePhase.Working(it) } }
    fun openDemo() = start(true) { _ -> withContext(Dispatchers.Default) { TimelineDemo.export().file() } }

    private fun start(synthetic: Boolean, load: suspend (Int) -> TimelineFile) {
        clear()
        val mine = generation
        phase = TimelinePhase.Working(0); demo = synthetic
        job = scope.launch {
            try {
                val file = load(mine)
                currentCoroutineContext().ensureActive()
                if (mine != generation) return@launch
                phase = TimelinePhase.Working(null)
                val result = analyse(listOf(file))
                if (mine != generation) return@launch
                files = listOf(file)
                history = result
                edits = TimelineEdits()
                plan?.let { edits = edits.copy(length = it.recommended) }
                // A fully redacted film must not prevent the private findings/import review.
                phase = if (plan == null && result.stays.isEmpty()) TimelinePhase.Failed(TimelineProblem.EMPTY) else TimelinePhase.Ready
            } catch (e: CancellationException) { throw e } catch (e: Throwable) {
                // No message of the exception goes anywhere: it could hold a piece of the file.
                if (mine == generation) phase = TimelinePhase.Failed((e as? TimelineReadException)?.problem ?: TimelineProblem.DAMAGED)
            }
        }
    }

    private suspend fun read(source: TimelineSource, progress: (Int) -> Unit): TimelineFile {
        val decoder = TimelineDecoder()
        var done = 0L; var shown = -1
        source.read { piece, size ->
            currentCoroutineContext().ensureActive()
            withContext(Dispatchers.Default) { decoder.feed(piece, size) }
            currentCoroutineContext().ensureActive()
            done += size
            val percent = (done * 100 / source.bytes.coerceAtLeast(1)).toInt().coerceAtMost(100)
            if (percent != shown) { shown = percent; progress(percent) }
        }
        return withContext(Dispatchers.Default) { decoder.finish() }
    }

    private suspend fun analyse(all: List<TimelineFile>): TimelineHistory {
        val world = atlas ?: TimelineWorldAtlas.load().also { atlas = it }
        if (rings.isEmpty()) rings = WorldMapData.ensureLoaded()
        return withContext(Dispatchers.Default) { TimelineAnalyzer(world).analyze(ordered(all)) { yield() } }
    }
    /** Files in the order of their time: choosing them the other way round changes nothing. */
    private fun ordered(all: List<TimelineFile>) = all.sortedWith(compareBy({ it.first }, { it.fingerprint }))

    /** Reads another file beside the first one and only shows what it would change. */
    fun add(source: TimelineSource) {
        if (adding || demo) return
        if (files.size >= TimelineInputLimits.MAX_FILES) { addition = null; addingProblem = TimelineProblem.TOO_LARGE; return }
        val mine = generation
        adding = true; addition = null; addingProblem = null; addedTwice = false
        job = scope.launch {
            try {
                val file = read(source) { }
                currentCoroutineContext().ensureActive()
                if (mine != generation) return@launch
                if (files.any { it.fingerprint == file.fingerprint }) { addedTwice = true; return@launch }
                val before = history ?: return@launch
                val alone = analyse(listOf(file)); val both = analyse(files + file)
                if (mine != generation) return@launch
                fun months(h: TimelineHistory) = h.stays.mapTo(hashSetOf()) { it.start.epoch / (30 * 86_400) }
                addition = TimelineAddition(file, both, (months(alone) - months(before)).size, (before.stays.size + alone.stays.size - both.stays.size).coerceAtLeast(0),
                    both.stays.count { io.tripventory.shared.domain.timeline.TimelineReason.SOURCES_DISAGREE in it.reasons })
            } catch (e: CancellationException) { throw e } catch (e: Throwable) {
                if (mine == generation) addingProblem = (e as? TimelineReadException)?.problem ?: TimelineProblem.DAMAGED
            } finally { if (mine == generation) adding = false }
        }
    }
    fun accept() {
        if (files.size >= TimelineInputLimits.MAX_FILES) { addition = null; addingProblem = TimelineProblem.TOO_LARGE; return }
        addition?.let { files = ordered(files + it.file); history = it.history; addition = null; import.reset() }
    }
    fun refuse() { addition = null }

    /** Takes one phone out again. Corrections stay with the stays they belong to. */
    fun detach(index: Int) {
        if (files.size < 2 || adding) return
        val mine = generation
        adding = true
        job = scope.launch {
            try {
                val rest = files.filterIndexed { i, _ -> i != index }
                val result = analyse(rest)
                if (mine != generation) return@launch
                files = rest; history = result; import.reset()
            } finally { if (mine == generation) adding = false }
        }
    }

    fun cancel() { if (phase is TimelinePhase.Working) clear() else job?.cancel() }

    fun clear() {
        generation++
        importRevision++
        job?.cancel(); job = null
        phase = TimelinePhase.Start; demo = false; history = null; files = emptyList(); addition = null; addingProblem = null; addedTwice = false; adding = false
        edits = TimelineEdits(); past = emptyList(); unsure = emptySet()
        import.reset(); photos.clear()
    }
}

@Composable
internal fun rememberTimelineDesk(): TimelineDesk {
    val scope = rememberCoroutineScope()
    return remember(scope) { TimelineDesk(scope) }
}
