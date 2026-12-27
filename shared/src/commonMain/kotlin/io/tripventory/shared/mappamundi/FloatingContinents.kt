package io.tripventory.shared.mappamundi

import kotlin.math.hypot
import kotlin.math.sqrt

private const val BUDGET_BASE = 0.14
private const val BUDGET_STEP = 0.045
private const val BUDGET_MAX = 0.44
private const val MAX_RADIUS = 0.44
private const val GAP = 0.018
private const val PASSES = 260
private const val PULL_PASSES = 160
private const val PULL = 0.05
private const val SHRINK = 0.92
private const val ATTEMPTS = 14
private const val TOUCH = 0.35

/**
 * One country in a 2 by 1 world. [lobes] are x, y, radius triples that cover its outline, which itself
 * fits a unit circle around its middle; [area] is the outline's area at that size.
 */
class FloatingCountry(val key: String, val x: Double, val y: Double, val value: Int, val area: Double, val lobes: FloatArray) {
    init {
        require(key.isNotBlank() && value >= 0 && area > 0.0 && lobes.isNotEmpty() && lobes.size % 3 == 0)
    }
}

/** Placement of a unit outline: its middle and the factor that makes its area proportional to the measure. */
data class FloatingPlace(val key: String, val x: Double, val y: Double, val scale: Double)

/**
 * A non-contiguous cartogram: every country keeps its real shape, takes an area proportional to its value and
 * drifts from its true position only as far as its neighbours need. All countries share one scale. If they cannot
 * settle, all of them shrink together, so the proportions always hold. Countries without a value are left out.
 */
fun floatingContinents(countries: List<FloatingCountry>): List<FloatingPlace> {
    require(countries.distinctBy { it.key }.size == countries.size)
    val shown = countries.filter { it.value > 0 }.sortedBy { it.key }
    if (shown.isEmpty()) return emptyList()
    val total = shown.sumOf { it.value.toDouble() }
    val budget = minOf(BUDGET_MAX, BUDGET_BASE + BUDGET_STEP * shown.size)
    val scales = shown.map { sqrt(budget * it.value / total / it.area) }
    var factor = minOf(1.0, MAX_RADIUS / scales.max())
    var bodies = emptyList<Drifter>()
    repeat(ATTEMPTS) {
        bodies = shown.mapIndexed { i, country -> Drifter(country, scales[i] * factor) }
        if (settle(bodies)) return bodies.map { it.place() }
        factor *= SHRINK
    }
    return bodies.map { it.place() }
}

private fun settle(bodies: List<Drifter>): Boolean {
    for (pass in 0 until PASSES) {
        if (pass < PULL_PASSES) bodies.forEach { it.pull(PULL * (PULL_PASSES - pass) / PULL_PASSES) }
        var deepest = 0.0
        for (i in bodies.indices) for (j in 0 until i) deepest = maxOf(deepest, bodies[i].separate(bodies[j]))
        if (deepest <= GAP * TOUCH && pass >= PULL_PASSES / 2) return true
    }
    return false
}

private class Drifter(private val country: FloatingCountry, private val scale: Double) {
    private val radius = minOf(scale, 0.5)
    private val homeX = country.x.coerceIn(radius, 2 - radius)
    private val homeY = country.y.coerceIn(radius, 1 - radius)
    private var x = homeX
    private var y = homeY
    private val lobes = DoubleArray(country.lobes.size) { country.lobes[it] * scale }
    private val mass = country.area * scale * scale

    fun place() = FloatingPlace(country.key, x, y, scale)

    fun pull(strength: Double) = move((homeX - x) * strength, (homeY - y) * strength)

    private fun move(dx: Double, dy: Double) {
        x = (x + dx).coerceIn(radius, 2 - radius)
        y = (y + dy).coerceIn(radius, 1 - radius)
    }

    /** Resolves the deepest contact between the two outlines and returns its depth, including the wanted gap. */
    fun separate(other: Drifter): Double {
        val dx = x - other.x
        val dy = y - other.y
        val reach = scale + other.scale + GAP
        if (dx * dx + dy * dy >= reach * reach) return 0.0
        var depth = 0.0
        var nx = 0.0
        var ny = 0.0
        for (a in lobes.indices step 3) for (b in other.lobes.indices step 3) {
            val lx = dx + lobes[a] - other.lobes[b]
            val ly = dy + lobes[a + 1] - other.lobes[b + 1]
            val need = lobes[a + 2] + other.lobes[b + 2] + GAP
            val square = lx * lx + ly * ly
            if (square >= need * need) continue
            val distance = sqrt(square)
            if (need - distance <= depth) continue
            depth = need - distance
            nx = if (distance > 1e-9) lx / distance else 1.0
            ny = if (distance > 1e-9) ly / distance else 0.0
        }
        if (depth == 0.0) return 0.0
        // Mix in the direction between the middles, so interlocked outlines slide apart instead of sticking.
        val apart = hypot(dx, dy)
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

