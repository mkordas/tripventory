package io.tripventory.shared.domain.timeline

import kotlin.math.abs
import kotlin.math.roundToInt

enum class TimelineFigureKind { COUNTRIES, CITIES, HERITAGE, ISLANDS }
data class TimelineFigure(val kind: TimelineFigureKind, val value: Int)

enum class TimelineShotRole { OPENING, NAMES, SCENE, SWEEP, FINALE }

/** One picture of the film in frames, [start] included and [end] not. */
data class TimelineShot(
    val start: Int, val end: Int, val role: TimelineShotRole, val scene: TimelineScene? = null,
    /** Countries named here. More than one is a group: the picture shows its range and a "+N". */
    val countries: List<String> = emptyList(), val block: Int = 0,
) { val frames: Int get() = end - start }

data class TimelineReveal(val key: String, val frame: Int)

enum class TimelineShortage { NOTHING, FEW_FOR_STORY }

/**
 * The film, frame by frame. The preview, the covers, the transcript and the encoder all follow this one value; [revision]
 * names it, and a file made from another revision is not handed over. It holds no stay, no Google identifier and no
 * position that the facts did not release.
 */
data class TimelinePlan(
    val length: TimelineLength, val hook: TimelineHook, val hooks: List<TimelineHook>, val shots: List<TimelineShot>, val reveals: List<TimelineReveal>,
    val years: IntRange?, val firstMonth: Int?, val lastMonth: Int?, val home: Set<String>, val figures: List<TimelineFigure>, val shortage: TimelineShortage?,
    /** Pinned scenes for which there is no room. They are named, never silently left out. */
    val overflow: List<String>, val recommended: TimelineLength, val transport: Boolean,
    /** Photos by the scene that shows them. One whose scene is hidden or has no room is not here. */
    val photos: Map<String, Pair<String, TimelinePhotoPlace>> = emptyMap(),
) {
    val frames: Int get() = length.frames
    val countries: List<String> get() = reveals.map { it.key }
    val scenes: List<TimelineScene> get() = shots.mapNotNull { it.scene }
    fun shotAt(frame: Int): TimelineShot = shots.last { frame >= it.start }
    fun counter(frame: Int): Int = reveals.count { it.frame <= frame }
    val revision: String by lazy {
        // FNV-1a over everything that can be seen.
        var h = -0x340d631b7bdddcdbL
        listOf(length, hook, shots.map { it.copy(scene = it.scene?.copy(proof = emptyList(), chapter = null)) }, reveals, years, firstMonth, lastMonth, home, figures, transport, photos).toString().forEach { h = (h xor it.code.toLong()) * 0x100000001b3L }
        h.toULong().toString(16)
    }
}

/** Chooses and times the scenes. The same facts and the same decisions always give the same frames. */
object TimelinePlanner {
    private const val NAME = 48

    /** More photos would leave too little of the map. */
    fun photos(length: TimelineLength) = if (length == TimelineLength.SHORT) 2 else 5

    fun figures(facts: TimelineFacts): List<TimelineFigure> = listOfNotNull(
        TimelineFigure(TimelineFigureKind.COUNTRIES, facts.countries.size),
        TimelineFigure(TimelineFigureKind.CITIES, facts.count(TimelinePlaceKind.CITY)).takeIf { it.value > 0 },
        TimelineFigure(TimelineFigureKind.HERITAGE, facts.count(TimelinePlaceKind.UNESCO)).takeIf { it.value > 0 }
            ?: TimelineFigure(TimelineFigureKind.ISLANDS, facts.count(TimelinePlaceKind.ISLAND)).takeIf { it.value > 0 },
    ).filter { it.value > 0 }

    private class Block(val start: Int, val end: Int, val scenes: Int)

    private fun blocks(length: TimelineLength) = if (length == TimelineLength.SHORT) listOf(Block(48, 210, 0), Block(210, 450, 3))
    else listOf(Block(60, 210, 0), Block(210, 570, 3), Block(570, 960, 3), Block(960, 1350, 3))

    fun plan(facts: TimelineFacts, finder: TimelineSceneFinder = TimelineSceneFinder(facts)): TimelinePlan {
        val edits = facts.edits
        val length = edits.length
        val away = facts.countries.filter { !it.home }
        val order = away + facts.countries.filter { it.home }
        val blocks = blocks(length)
        val room = blocks.sumOf { it.scenes }
        val usable = finder.scenes.filter { it.id !in edits.dropped }
        val pins = edits.pinned.mapNotNull { id -> usable.firstOrNull { it.id == id } }
        // A scene with a photo stays in the film as long as there is room beside the pinned ones.
        val pictured = edits.photos.values.map { it.scene }.distinct().mapNotNull { id -> usable.firstOrNull { it.id == id } }.filter { it !in pins }
        val chosen = choose(usable, (pins + pictured).take(room), room, edits.emphasis, length).sortedWith(compareBy({ it.at }, { it.id }))
        val sweepEnd = if (length == TimelineLength.SHORT) 600 else 1_620
        val intro = blocks.first().start
        val shots = mutableListOf<TimelineShot>()
        val hook = finder.hooks.getOrNull(edits.opening ?: 0) ?: finder.hooks.first()
        shots += TimelineShot(0, intro, TimelineShotRole.OPENING, countries = hook.countries)

        // The first names: as many as can be read.
        val lead = blocks.first()
        val named = mutableListOf<String>()
        val firsts = away.take(if (length == TimelineLength.SHORT) 3 else 2).map { it.key }
        divide(lead.start, lead.end, firsts.map { 1.0 }).forEachIndexed { i, (a, b) -> shots += TimelineShot(a, b, TimelineShotRole.NAMES, countries = listOf(firsts[i])) }
        named += firsts
        if (firsts.isEmpty()) shots += TimelineShot(lead.start, lead.end, TimelineShotRole.NAMES, countries = order.take(1).map { it.key })

        // Chapters in order of time. Where scenes are missing, countries without a picture of their own fill the time.
        val groups = spread(chosen, blocks.drop(1))
        blocks.drop(1).forEachIndexed { b, block ->
            val scenes = groups[b]
            val until = groups.getOrNull(b + 1)?.firstOrNull()?.at ?: if (b == blocks.size - 2) Long.MAX_VALUE else null
            val shown = chosen.flatMap { it.countries }.toSet()
            val waiting = away.filter { it.key !in named && it.key !in shown && (until == null || it.first.start.epoch < until) }.map { it.key }
            val want = (if (length == TimelineLength.STORY) 4 else 3) - scenes.size
            val fill = if (want <= 0) (if (waiting.size > 2 && length == TimelineLength.STORY) listOf(waiting.take(12)) else emptyList()) else pack(waiting, want)
            val rows = (scenes.map { s -> (s.at to 1.0 + s.score * .25 + longName(s)) to TimelineShot(0, 0, TimelineShotRole.SCENE, s, s.countries, b + 1) } +
                fill.map { keys -> (away.first { it.key == keys.first() }.first.start.epoch to if (keys.size > 1) 1.1 else .9) to TimelineShot(0, 0, TimelineShotRole.NAMES, countries = keys, block = b + 1) }).sortedBy { it.first.first }
            fill.forEach { named += it }
            if (rows.isEmpty()) {
                // Nothing of its own: the picture before stays longer instead of repeating a visit.
                shots[shots.lastIndex] = shots.last().copy(end = block.end)
            } else divide(block.start, block.end, rows.map { it.first.second }).forEachIndexed { i, (a, z) -> shots += rows[i].second.copy(start = a, end = z) }
        }
        shots += TimelineShot(shots.last().end, sweepEnd, TimelineShotRole.SWEEP)
        shots += TimelineShot(sweepEnd, length.frames, TimelineShotRole.FINALE)
        val timed = edits.rhythm?.let { onBeat(shots, it) } ?: shots

        // Each country lights up once: with its own picture, or in its turn during the sweep.
        val reveals = LinkedHashMap<String, Int>()
        timed.forEach { shot ->
            if (shot.role == TimelineShotRole.NAMES || shot.role == TimelineShotRole.SCENE) {
                val fresh = shot.countries.filter { it !in reveals && it in facts.countryKeys }
                val step = (shot.frames - 30).coerceAtLeast(1) / maxOf(1, fresh.size)
                fresh.forEachIndexed { i, key -> reveals[key] = shot.start + 12 + minOf(step, 10) * i }
            }
        }
        val sweep = timed.first { it.role == TimelineShotRole.SWEEP }
        val months = facts.months
        // In the sweep a country arrives with its own month. Many at once still come one after the other.
        val rest = order.filter { it.key !in reveals }.sortedWith(compareBy({ it.first.start.epoch }, { it.key }))
        val pace = ((sweep.frames - 30) / maxOf(1, rest.size)).coerceIn(0, 4)
        var last = sweep.start + 10 - pace
        rest.forEachIndexed { i, c ->
            val month = c.first.start.month ?: TimelineMoment.monthAt(c.first.start.epoch)
            last = monthFrame(sweep, month, months.minOrNull() ?: month, months.maxOrNull() ?: month).coerceAtLeast(last + pace).coerceAtMost(sweep.end - 20 - pace * (rest.lastIndex - i)).coerceAtLeast(last)
            reveals[c.key] = last
        }
        val strong = usable.count { it.score >= 2.4 }
        return TimelinePlan(length, hook, finder.hooks, timed, reveals.map { TimelineReveal(it.key, it.value) }.sortedWith(compareBy({ it.frame }, { it.key })), facts.years, months.minOrNull(), months.maxOrNull(),
            facts.countries.filter { it.home }.mapTo(hashSetOf()) { it.key }, figures(facts),
            when { away.isEmpty() && chosen.isEmpty() -> TimelineShortage.NOTHING; length == TimelineLength.STORY && chosen.size + away.size < 6 -> TimelineShortage.FEW_FOR_STORY; else -> null },
            pins.drop(room).map { it.id }, if (facts.chapters.size >= 3 && strong >= 8) TimelineLength.STORY else TimelineLength.SHORT, edits.transport,
            timed.mapNotNull { shot -> shot.scene?.takeIf { shot.frames >= 60 }?.let { s -> edits.photos.entries.filter { it.value.scene == s.id }.minByOrNull { it.key }?.let { s.id to (it.key to it.value) } } }.take(photos(length)).toMap())
    }

    /** The months run through the first four fifths of the sweep; the last one then stays. */
    fun monthAt(sweep: TimelineShot, frame: Int, first: Int, last: Int): Int = first + ((last - first) * ((frame - sweep.start) / (sweep.frames * .8)).coerceIn(0.0, 1.0)).toInt()
    private fun monthFrame(sweep: TimelineShot, month: Int, first: Int, last: Int): Int =
        if (last <= first) sweep.start + 10 else sweep.start + kotlin.math.ceil(sweep.frames * .8 * (month - first) / (last - first)).toInt()

    private fun longName(s: TimelineScene) = if (s.kind == TimelineSceneKind.DAY || s.kind == TimelineSceneKind.TRAIL) .6 else 0.0

    /** Up to [parts] groups. Single names first; a longer list is joined at the end and shown as a group. */
    private fun pack(keys: List<String>, parts: Int): List<List<String>> = if (keys.size <= parts) keys.map { listOf(it) } else keys.take(parts - 1).map { listOf(it) } + listOf(keys.drop(parts - 1).take(24))

    /** Consecutive scenes per block, no block over its room, earlier ones first. */
    private fun spread(scenes: List<TimelineScene>, blocks: List<Block>): List<List<TimelineScene>> {
        val out = mutableListOf<List<TimelineScene>>()
        var left = scenes
        blocks.forEachIndexed { i, b -> val n = minOf(b.scenes, (left.size + (blocks.size - i) - 1) / (blocks.size - i)); out += left.take(n); left = left.drop(n) }
        return out
    }

    /** Whole frames from [start] to [end] in the given shares, none shorter than a name can be read. */
    private fun divide(start: Int, end: Int, shares: List<Double>): List<Pair<Int, Int>> {
        if (shares.isEmpty()) return emptyList()
        val free = (end - start) - NAME * shares.size
        require(free >= 0)
        val sum = shares.sum()
        var passed = 0.0
        val cuts = shares.mapIndexed { i, s -> passed += s; start + NAME * (i + 1) + (free * passed / sum).roundToInt() }
        return cuts.mapIndexed { i, c -> (if (i == 0) start else cuts[i - 1]) to c }
    }

    private fun weight(s: TimelineScene, emphasis: TimelineEmphasis): Double = s.score + when (emphasis) {
        TimelineEmphasis.GEOGRAPHY -> if (s.kind == TimelineSceneKind.PLACE && s.why == TimelineWhy.ISLAND || s.record == TimelineRecordKind.FARTHEST_PAIR || s.kind == TimelineSceneKind.CROSSING) 1.0 else 0.0
        TimelineEmphasis.MOVEMENT -> if (s.kind in setOf(TimelineSceneKind.DAY, TimelineSceneKind.TRAIL, TimelineSceneKind.CROSSING)) 2.2 else 0.0
        TimelineEmphasis.PLACES -> if (s.kind == TimelineSceneKind.RETURN || s.why == TimelineWhy.HERITAGE || s.kind == TimelineSceneKind.PLACE && s.why == TimelineWhy.LONGEST_STAY) 2.0 else 0.0
    }

    /** One at a time, by what a scene adds: another region, another season, another kind of picture. */
    private fun choose(all: List<TimelineScene>, pins: List<TimelineScene>, room: Int, emphasis: TimelineEmphasis, length: TimelineLength): List<TimelineScene> {
        val taken = pins.toMutableList()
        // The minute has room for one whole day on the way.
        if (length == TimelineLength.STORY && taken.size < room && taken.none { it.kind == TimelineSceneKind.DAY }) all.filter { it.kind == TimelineSceneKind.DAY }.maxWithOrNull(compareBy({ it.score }, { it.id }))?.let { taken += it }
        val records = if (length == TimelineLength.SHORT) 1 else 2
        // The best of each journey is enough; the rest could not win a place anyway.
        val pool = all.filter { it !in taken }.groupBy { it.chapter to it.kind }.values.flatMap { g -> g.sortedWith(compareBy({ -weight(it, emphasis) }, { it.id })).take(room) }.toMutableList()
        while (taken.size < room && pool.isNotEmpty()) {
            fun gain(s: TimelineScene): Double {
                var v = weight(s, emphasis)
                if (taken.none { t -> t.countries.any { it in s.countries } }) v += 1.2 else v -= .5 * taken.count { t -> t.countries.any { it in s.countries } }
                if (taken.none { it.chapter == s.chapter }) v += .7
                v -= taken.filter { it.kind == s.kind }.sumOf { (if (it.chapter == s.chapter) .8 else .2) + (if (it.why == s.why) .5 else .0) }
                if (taken.none { t -> t.month != null && t.month == s.month }) v += .3
                if (taken.any { t -> t.place != null && s.place != null && (t.place in s.place || s.place in t.place) }) v -= 3
                if (taken.any { t -> t.proof.any { it in s.proof } && t.kind != s.kind }) v -= 1.5
                return v
            }
            val best = pool.sortedWith(compareBy({ -gain(it) }, { it.id })).first()
            pool.remove(best)
            if (best.kind == TimelineSceneKind.RECORD && taken.count { it.kind == TimelineSceneKind.RECORD } >= records) continue
            if (best.kind == TimelineSceneKind.TRAIL && taken.any { it.kind == TimelineSceneKind.TRAIL }) continue
            if (best.kind == TimelineSceneKind.DAY && taken.count { it.kind == TimelineSceneKind.DAY } >= records) continue
            taken += best
        }
        return taken
    }

    /** Other scenes that could stand where [id] stands, the closest in time and kind first. */
    fun alternatives(facts: TimelineFacts, finder: TimelineSceneFinder, plan: TimelinePlan, id: String): List<TimelineScene> {
        val now = plan.scenes.firstOrNull { it.id == id } ?: return emptyList()
        val used = plan.scenes.mapTo(hashSetOf()) { it.id }
        return finder.scenes.filter { it.id !in used && it.id !in facts.edits.dropped }.sortedWith(compareBy({ -weight(it, facts.edits.emphasis) - (if (it.kind == now.kind) .5 else 0.0) }, { it.id }))
            .distinctBy { it.place ?: it.id }.take(3)
    }

    /** Montages that really differ from the current one and from each other. */
    fun versions(history: TimelineHistory, atlas: TimelineAtlas, edits: TimelineEdits): List<Pair<TimelineEmphasis, TimelinePlan>> =
        TimelineEmphasis.entries.map { it to plan(TimelineFacts(history, atlas, edits.copy(emphasis = it))) }.distinctBy { (_, p) -> p.scenes.map { it.id } }

    /**
     * Moves cuts to the nearest beat when that takes no more than a third of a second and leaves every name its time. Beats are
     * counted from the start of the film, so nothing drifts, and the two ends stay where they are.
     */
    private fun onBeat(shots: List<TimelineShot>, rhythm: TimelineRhythm): List<TimelineShot> {
        val beat = 60.0 / rhythm.bpm * TimelineLength.FPS
        val shift = rhythm.shiftMillis / 1000.0 * TimelineLength.FPS
        val out = shots.toMutableList()
        for (i in 0 until out.lastIndex) {
            val cut = out[i].end
            val to = (shift + ((cut - shift) / beat).roundToInt() * beat).roundToInt()
            val least = if (i == 0) 40 else NAME
            if (abs(to - cut) > 10 || to - out[i].start < least || out[i + 1].end - to < if (i + 1 == out.lastIndex) 90 else NAME) continue
            out[i] = out[i].copy(end = to); out[i + 1] = out[i + 1].copy(start = to)
        }
        return out
    }
}
