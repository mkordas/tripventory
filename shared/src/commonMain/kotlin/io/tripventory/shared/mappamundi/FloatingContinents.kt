package io.tripventory.shared.mappamundi

import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.sqrt

private const val BUDGET_BASE = 0.14
private const val BUDGET_STEP = 0.045
private const val BUDGET_MAX = 0.44
private const val MAX_RADIUS = 0.44
private const val GAP = 0.018
// Retain a small physical gap even after the caller converts placement/scale to Float.
private const val FINAL_MARGIN = GAP * 0.01
private const val PASSES = 260
private const val PULL_PASSES = 160
private const val PULL = 0.05
private const val SHRINK = 0.92
private const val ATTEMPTS = 14
// A dense world must not synchronously try every quadratic pass on the UI thread.
private const val PAIR_CHECK_BUDGET = 6_000_000L
private const val TOUCH = 0.35

/**
 * One country in a 2 by 1 world. [lobes] are x, y, radius triples that cover its outline, which itself
 * fits a unit circle around its middle; [area] is the outline's area at that size.
 */
class FloatingCountry(val key: String, val x: Double, val y: Double, val value: Int, val area: Double, val lobes: FloatArray) {
    init {
        require(key.isNotBlank() && x.isFinite() && y.isFinite() && value >= 0 && area.isFinite() &&
            area > 0.0 && lobes.isNotEmpty() && lobes.size % 3 == 0)
        require(lobes.all { it.isFinite() } && (2 until lobes.size step 3).all { lobes[it] > 0f })
    }

    /** The full lobe cover may reach beyond the outline's unit circle. */
    internal val coverRadius: Double get() = maxOf(1.0, (lobes.indices step 3).maxOf {
        hypot(lobes[it].toDouble(), lobes[it + 1].toDouble()) + lobes[it + 2]
    })
}

/** Placement of a unit outline: its middle and the factor that makes its area proportional to the measure. */
data class FloatingPlace(val key: String, val x: Double, val y: Double, val scale: Double)

/**
 * A non-contiguous cartogram: every country keeps its real shape, takes an area proportional to its value and
 * drifts from its true position only as far as its neighbours need. All countries share one scale. If they cannot
 * settle, all of them shrink together, so the proportions always hold. A crowded layout that cannot
 * be verified falls back to a deterministic two-dimensional packing, never a last overlapping iterate.
 * Countries without a value are left out.
 */
fun floatingContinents(countries: List<FloatingCountry>): List<FloatingPlace> {
    require(countries.distinctBy { it.key }.size == countries.size)
    val shown = countries.filter { it.value > 0 }.sortedBy { it.key }
    if (shown.isEmpty()) return emptyList()
    val total = shown.sumOf { it.value.toDouble() }
    val budget = minOf(BUDGET_MAX, BUDGET_BASE + BUDGET_STEP * shown.size)
    // Divide square roots rather than overflow a finite, very small outline's reciprocal.
    val scales = shown.map { sqrt(budget * it.value / total) / sqrt(it.area) }
    val largestDisk = shown.indices.maxOf { scales[it] * shown[it].coverRadius }
    val initialFactor = minOf(1.0, MAX_RADIUS / largestDisk)
    shown.forEachIndexed { i, country -> checkedScale(country, scales[i] * initialFactor) }
    var factor = initialFactor
    var enclosingDisks = false
    val pairsPerPass = shown.size.toLong() * (shown.size - 1) / 2
    var remainingChecks = PAIR_CHECK_BUDGET
    repeat(ATTEMPTS) {
        val passes = if (pairsPerPass == 0L) PASSES
            else minOf(PASSES.toLong(), remainingChecks / pairsPerPass).toInt()
        if (passes <= PULL_PASSES / 2) return packedGrid(shown, scales, initialFactor)
        remainingChecks -= pairsPerPass * passes
        // A later, smaller attempt can become unrepresentable even if the
        // initial scale works; the grid may still fit at a larger common factor.
        if (shown.indices.any { !representableScale(shown[it], scales[it] * factor) }) {
            return packedGrid(shown, scales, initialFactor)
        }
        val bodies = shown.mapIndexed { i, country -> Drifter(country, scales[i] * factor) }
        if (settle(bodies, passes, enclosingDisks)) {
            if (separated(bodies)) return bodies.map { it.place() }
            // The lobe cover is only an approximation of arbitrary polygons.
            // Try the same geographic relaxation with conservative enclosing
            // disks before giving up on an organic layout.
            enclosingDisks = true
        }
        factor *= SHRINK
    }
    return packedGrid(shown, scales, initialFactor)
}

/** Finite positive scales alone do not prove represented area (which can underflow to zero). */
private fun representableScale(country: FloatingCountry, scale: Double): Boolean {
    if (!scale.isFinite() || scale <= 0.0 || !scale.toFloat().isFinite() || scale.toFloat() <= 0f) return false
    val weightedRadius = sqrt(country.area) * scale
    val representedArea = weightedRadius * weightedRadius
    return representedArea.isFinite() && representedArea > 0.0
}

private fun checkedScale(country: FloatingCountry, scale: Double): Double {
    require(representableScale(country, scale)) { "Unrepresentable cartogram area" }
    return scale
}

/** In the final pass later pairs can move already tested bodies. Verify final positions
 * using enclosing disks, not approximate lobe coverage or pre-move contact depths. */
private fun separated(bodies: List<Drifter>): Boolean =
    bodies.indices.all { i -> (0 until i).none { j -> bodies[i].diskOverlaps(bodies[j]) } }

/** A bounded fallback for any cluster, including coincident anchors. Uniform scaling keeps
 * every represented area proportional. Equal cells contain conservative enclosing disks,
 * so even the complete outlines, not just their approximate lobe contacts, cannot touch. */
private fun packedGrid(countries: List<FloatingCountry>, scales: List<Double>, initialFactor: Double): List<FloatingPlace> {
    val columns = ceil(sqrt(countries.size.toDouble() * 2.0)).toInt().coerceAtMost(countries.size)
    val rows = (countries.size - 1) / columns + 1
    val width = 2.0 / columns
    val height = 1.0 / rows
    val cellSize = minOf(width, height)
    // Reserve more than the final margin so rounding cannot erase the strict gap.
    val safeGap = maxOf(2 * FINAL_MARGIN, minOf(GAP, cellSize * 0.1))
    require(cellSize > safeGap) { "Too many cartogram countries for a representable gap" }
    val safeRadius = (cellSize - safeGap) / 2
    val largestDisk = countries.indices.maxOf { scales[it] * countries[it].coverRadius }
    val factor = minOf(initialFactor, safeRadius / largestDisk)
    require(factor.isFinite() && factor > 0.0)
    val byLatitude = countries.indices.sortedWith(compareBy({ countries[it].y }, { countries[it].x }, { countries[it].key }))
    return byLatitude.chunked(columns).flatMapIndexed { row, band ->
        band.sortedWith(compareBy({ countries[it].x }, { countries[it].key })).mapIndexed { column, index ->
            val scale = checkedScale(countries[index], scales[index] * factor)
            // Centre a short last band without changing its cell spacing.
            val x = (2.0 - band.size * width) / 2 + (column + 0.5) * width
            FloatingPlace(countries[index].key, x, (row + 0.5) * height, scale)
        }
    }.sortedBy { it.key }
}

private fun settle(bodies: List<Drifter>, passes: Int, enclosingDisks: Boolean): Boolean {
    for (pass in 0 until passes) {
        if (pass < PULL_PASSES) bodies.forEach { it.pull(PULL * (PULL_PASSES - pass) / PULL_PASSES) }
        var deepest = 0.0
        for (i in bodies.indices) for (j in 0 until i) deepest = maxOf(deepest, bodies[i].separate(bodies[j], enclosingDisks))
        if (deepest <= GAP * TOUCH && pass >= PULL_PASSES / 2) return true
    }
    return false
}

private class Drifter(private val country: FloatingCountry, private val scale: Double) {
    private val radius = country.coverRadius * scale
    private val boundRadius = radius + FINAL_MARGIN
    private val homeX = country.x.coerceIn(boundRadius, 2 - boundRadius)
    private val homeY = country.y.coerceIn(boundRadius, 1 - boundRadius)
    private var x = homeX
    private var y = homeY
    private val lobes = DoubleArray(country.lobes.size) { country.lobes[it] * scale }
    // Uniform scaling makes mass proportional to the original integer measure.
    private val mass = country.value.toDouble()
    private val coverReach = radius

    fun place() = FloatingPlace(country.key, x, y, scale)

    fun pull(strength: Double) = move((homeX - x) * strength, (homeY - y) * strength)

    private fun move(dx: Double, dy: Double) {
        x = (x + dx).coerceIn(boundRadius, 2 - boundRadius)
        y = (y + dy).coerceIn(boundRadius, 1 - boundRadius)
    }

    fun diskOverlaps(other: Drifter): Boolean =
        hypot(x - other.x, y - other.y) <= coverReach + other.coverReach + FINAL_MARGIN

    /** Resolves the deepest contact between the two outlines and returns its depth, including the wanted gap. */
    fun separate(other: Drifter, enclosingDisks: Boolean): Double {
        val dx = x - other.x
        val dy = y - other.y
        val reach = coverReach + other.coverReach + GAP
        // The positive GAP makes this conservative broad phase safe even when
        // an actual represented radius is extremely small.
        if (dx * dx + dy * dy >= reach * reach) return 0.0
        val apart = hypot(dx, dy)
        if (apart >= reach) return 0.0
        if (enclosingDisks) {
            val depth = reach - apart
            val nx = if (apart > 0.0) dx / apart else 1.0
            val ny = if (apart > 0.0) dy / apart else 0.0
            val share = other.mass / (mass + other.mass)
            move(nx * depth * share, ny * depth * share)
            other.move(-nx * depth * (1 - share), -ny * depth * (1 - share))
            return depth
        }
        var depth = 0.0
        var nx = 0.0
        var ny = 0.0
        for (a in lobes.indices step 3) for (b in other.lobes.indices step 3) {
            val lx = dx + lobes[a] - other.lobes[b]
            val ly = dy + lobes[a + 1] - other.lobes[b + 1]
            val need = lobes[a + 2] + other.lobes[b + 2] + GAP
            val distance = hypot(lx, ly)
            if (distance >= need) continue
            if (need - distance <= depth) continue
            depth = need - distance
            nx = if (distance > 1e-9) lx / distance else 1.0
            ny = if (distance > 1e-9) ly / distance else 0.0
        }
        if (depth == 0.0) return 0.0
        // Mix in the direction between the middles, so interlocked outlines slide apart instead of sticking.
        if (apart > 1e-9) {
            nx += dx / apart
            ny += dy / apart
            val length = hypot(nx, ny)
            if (length > 1e-6) { nx /= length; ny /= length } else { nx = dx / apart; ny = dy / apart }
        }
        val share = other.mass / (mass + other.mass)
        move(nx * depth * share, ny * depth * share)
        other.move(-nx * depth * (1 - share), -ny * depth * (1 - share))
        return depth
    }
}
