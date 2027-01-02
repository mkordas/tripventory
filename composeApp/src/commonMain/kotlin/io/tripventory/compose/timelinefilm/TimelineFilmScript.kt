package io.tripventory.compose.timelinefilm

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.compose.wrapped.film.YearMapCamera
import io.tripventory.compose.wrapped.film.YearMapGeometry
import io.tripventory.compose.wrapped.film.YearMapProjection
import io.tripventory.shared.domain.timeline.TimelineAtlas
import io.tripventory.shared.domain.timeline.TimelinePlaceKind
import io.tripventory.shared.domain.timeline.TimelinePlan
import io.tripventory.shared.domain.timeline.TimelineScene
import io.tripventory.shared.domain.timeline.TimelineSceneKind
import io.tripventory.shared.domain.timeline.TimelineShotRole
import io.tripventory.shared.domain.wrapped.YearMapCountry
import io.tripventory.shared.domain.wrapped.YearMapFilmData
import io.tripventory.shared.domain.wrapped.YearMapStatus
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow

/** A plan made ready for drawing. It knows where the camera is in every frame; what is shown was decided before. */
internal class TimelineFilmScript(val plan: TimelinePlan, rings: List<WorldMapRing>, atlas: TimelineAtlas) {
    val geometry = YearMapGeometry(rings, YearMapFilmData(plan.years?.last ?: 2000, plan.countries.map { YearMapCountry(it, YearMapStatus.RETURN) }, plan.countries.size))
    private val places = plan.scenes.mapNotNull { s -> s.place?.let { id -> atlas.place(id) } }.associateBy { it.id }
    fun kind(scene: TimelineScene): TimelinePlaceKind? = scene.place?.let { places[it]?.kind }

    val world: YearMapCamera = YearMapCamera(0.0, 19.0, 1140.0 / (2 * YearMapProjection.HALF_WIDTH), FOCUS)
    /** Map points of a scene, on the side of the map where they are shown. */
    val ways: Map<String, List<Offset>> = (plan.scenes.associate { it.id to it.points } + ("hook" to plan.hook.points)).mapValues { (_, points) -> points.map { (lat, lon) -> YearMapProjection.point(geometry.relative(lon), lat) } }

    private fun box(points: List<Offset>): Rect? = points.takeIf { it.isNotEmpty() }?.let { p -> Rect(p.minOf { it.x }, p.minOf { it.y }, p.maxOf { it.x }, p.maxOf { it.y }) }
    private fun lands(keys: Collection<String>): Rect? = keys.mapNotNull { geometry.lands[it]?.main }.reduceOrNull(::join)
    private fun join(a: Rect, b: Rect) = Rect(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom))

    private fun frame(box: Rect?, width: Float, height: Float, closest: Double, focusY: Double = MIDDLE): YearMapCamera? {
        if (box == null) return null
        val (lon, lat) = geometry.unproject(box.center)
        val scale = minOf(width / box.width.coerceAtLeast(1e-6f), height / box.height.coerceAtLeast(1e-6f)).toDouble()
        return YearMapCamera(lon, lat, scale.coerceIn(world.scale * 1.15, closest), focusY)
    }

    private fun look(keys: List<String>): YearMapCamera {
        val all = keys.mapNotNull { geometry.lands[it] }
        if (all.size == 1 && all.single().small) return frame(all.single().body, 190f, 190f, if (all.single().remote) 22_000.0 else 7_000.0) ?: world
        return frame(lands(keys), 600f, 430f, 2_300.0) ?: world
    }

    private val countryIslands = places.values.filter(atlas::isCountry).mapTo(hashSetOf()) { it.id }
    private fun isCountry(scene: TimelineScene) = scene.place in countryIslands

    private fun look(scene: TimelineScene): YearMapCamera {
        val way = ways.getValue(scene.id)
        return when (scene.kind) {
            TimelineSceneKind.PLACE, TimelineSceneKind.RETURN -> {
                val at = box(way) ?: return look(scene.countries)
                // The place keeps its country around it; an island comes close enough to have a shape and stands in the middle.
                val land = look(scene.countries)
                val island = places[scene.place]?.takeIf { it.kind == TimelinePlaceKind.ISLAND }?.let { YearMapProjection.point(geometry.relative(it.lon), it.lat) }
                if (isCountry(scene)) return land
                frame(island?.let { box(listOf(it)) } ?: at, 1f, 1f, (if (island != null) 9_500.0 else 5_200.0).coerceAtLeast(land.scale * 1.1)) ?: land
            }
            TimelineSceneKind.TRAIL -> frame(box(way), 620f, 430f, 4_000_000.0) ?: look(scene.countries)
            TimelineSceneKind.DAY -> frame(box(way), 560f, 320f, 9_000.0, 752.0) ?: look(scene.countries)
            TimelineSceneKind.CROSSING -> frame(box(way), 560f, 360f, 9_000.0) ?: look(scene.countries)
            TimelineSceneKind.RECORD -> if (way.size >= 2) frame(box(way), 620f, 380f, 3_000.0)!! else if (way.size == 1) frame(box(way), 1f, 1f, 1_400.0)!! else look(scene.countries)
        }
    }

    private val away = plan.countries.filter { it !in plan.home }
    private val whole = frame(lands(away.ifEmpty { plan.countries }), 720f, 400f, 1_500.0, FOCUS) ?: world
    /** A history within one region ends on the region: on the whole world it would be a few pixels wide. */
    val poster: YearMapCamera = if (whole.scale > world.scale * 2.0) whole else world
    private val opening: YearMapCamera = run {
        val hook = frame(box(ways.getValue("hook")), 620f, 620f, 2_600.0, 900.0) ?: look(plan.hook.countries.ifEmpty { away.take(1) })
        hook.copy(scale = (hook.scale * .62).coerceIn(520.0, 1_900.0), focusY = 900.0)
    }
    private val stops: List<YearMapCamera> = plan.shots.map { s ->
        when (s.role) {
            TimelineShotRole.OPENING -> opening
            TimelineShotRole.NAMES -> look(s.countries)
            TimelineShotRole.SCENE -> look(s.scene!!)
            TimelineShotRole.SWEEP -> if (poster === world) world.copy(scale = world.scale * 1.1) else frame(lands(away), 800f, 480f, 1_400.0) ?: world
            TimelineShotRole.FINALE -> poster
        }
    }
    val closeFrame: Int = plan.frames - CLOSE

    /** Frames a flight takes: longer across the world than to a neighbour, never so long that a name has to wait. */
    fun travel(shot: Int): Int {
        val s = plan.shots[shot]
        if (shot == 0) return 0
        if (jump(shot)) return 14
        val feel = 10 + 7.5 * YearMapCamera.length(stops[shot - 1], stops[shot])
        return feel.toInt().coerceIn(14, minOf(54, s.frames * 45 / 100))
    }

    /** From a street to a continent there is nothing to see on the way: the film cuts and settles instead of backing off. */
    private fun jump(shot: Int) = shot > 1 && stops[shot - 1].scale > stops[shot].scale * 12

    private fun drift(frame: Int) = opening.copy(lon = opening.lon + .18 * frame / 30)
    private fun YearMapCamera.closer(share: Double) = copy(scale = scale * exp(.045 * share))
    /** Where a shot has arrived when the next one begins. Islands and trails stay still; the rest keeps breathing. */
    private fun rest(shot: Int, share: Double): YearMapCamera {
        val s = plan.shots[shot]
        val still = s.role == TimelineShotRole.FINALE || s.scene?.kind == TimelineSceneKind.RETURN || s.scene?.kind == TimelineSceneKind.TRAIL
        return if (still) stops[shot] else stops[shot].closer(share)
    }

    fun camera(frame: Int, reduced: Boolean = false): YearMapCamera {
        val i = plan.shots.indexOfLast { frame >= it.start }
        val s = plan.shots[i]
        if (reduced) return stops[i]
        if (frame >= closeFrame) {
            val p = (frame - closeFrame).toDouble() / CLOSE
            return YearMapCamera.between(poster, drift(frame - plan.frames), 1 - (1 - p).pow(4))
        }
        if (i == 0) return drift(frame)
        val from = if (i == 1) drift(s.start) else if (jump(i)) stops[i].copy(scale = stops[i].scale * 1.35) else rest(i - 1, 1.0)
        val travel = travel(i)
        val share = YearMapCamera.smooth(((frame - s.start).toDouble() / s.frames).coerceIn(0.0, 1.0))
        return YearMapCamera.between(from, rest(i, share), YearMapCamera.smooth(((frame - s.start).toDouble() / travel).coerceIn(0.0, 1.0)))
    }

    /** How far the cut-out figures are open: 1 is the first picture, [most] has carried every edge away. */
    fun opened(frame: Int, most: Float): Float {
        val open = plan.shots[0].end
        val p = when {
            frame < 12 -> 0.0
            frame < open -> ((frame - 12).toDouble() / (open - 12)).pow(2.2)
            frame <= closeFrame -> 1.0
            else -> (1 - (frame - closeFrame).toDouble() / CLOSE).pow(2.2)
        }
        return exp(ln(most) * p).toFloat()
    }

    /** The picture of a shot when everything in it has arrived. For covers and thumbnails. */
    fun still(shot: Int): Int = plan.shots[shot].let { if (it.role == TimelineShotRole.FINALE) closeFrame - 20 else if (it.role == TimelineShotRole.OPENING) 0 else it.start + it.frames * 3 / 4 }

    companion object { private const val FOCUS = 742.0; private const val MIDDLE = 806.0; const val CLOSE = 30 }
}
