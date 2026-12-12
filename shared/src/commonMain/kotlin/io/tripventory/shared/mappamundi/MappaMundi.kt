package io.tripventory.shared.mappamundi

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

private const val WORLD_WIDTH = 2.0
private const val WORLD_HEIGHT = 1.0
private const val AREA_FRACTION = 0.25
private const val MAX_PASSES = 300
private const val ANCHOR_PASSES = 60
private const val ANCHOR_STRENGTH = 0.08
private const val CLEARANCE = 1.02
private const val JITTER_FRACTION = 0.05
private const val FALLBACK_COLUMNS = 64
private const val FALLBACK_ROWS = 32
private const val GRID_RADIUS_FRACTION = 0.48
private const val OVERLAP_TOLERANCE = 1e-12

/** Projected centroid in a 2 by 1 world, with the origin at top left. ISO is a unique, nonblank caller key. */
data class MappaMundiCountry(val iso: String, val x: Double, val y: Double, val value: Int) {
    init {
        require(iso.isNotBlank() && x in 0.0..WORLD_WIDTH && y in 0.0..WORLD_HEIGHT && value >= 0)
    }
}

data class MappaMundiCircle(val iso: String, val x: Double, val y: Double, val radius: Double)

/**
 * Returns positive measures in ISO order, inside the world and without overlaps (within 1e-12 world units).
 * All radii share one scale, so areas remain proportional even if the fallback needs smaller circles.
 * Zero measures remain with the caller for its dot layer. Equal inputs and seed give repeatable layouts.
 * Relaxation is limited to 300 passes; a deterministic placement fallback handles nonconvergence.
 * Compute on data changes, not on animation frames; callers can cache by inputs and seed.
 */
fun mappaMundiLayout(countries: List<MappaMundiCountry>, seed: Int = 0): List<MappaMundiCircle> {
    require(countries.distinctBy { it.iso }.size == countries.size)
    val ordered = countries.filter { it.value > 0 }.sortedBy { it.iso }
    if (ordered.isEmpty()) return emptyList()

    val total = ordered.sumOf { it.value.toDouble() }
    val circles = ordered.map {
        Body(it, sqrt(WORLD_WIDTH * WORLD_HEIGHT * AREA_FRACTION * it.value / total / PI))
    }
    if (!hasOverlaps(circles)) return circles.map { it.result() }

    val random = Random(seed)
    // Break symmetry only for bodies that actually collide, including nearly collinear clusters.
    val colliding = circles.map { body -> circles.any { it !== body && body.overlaps(it) } }
    circles.forEachIndexed { index, body ->
        if (colliding[index]) body.jitter(random)
    }
    for (pass in 0 until MAX_PASSES) {
        if (pass < ANCHOR_PASSES) {
            val strength = ANCHOR_STRENGTH * (ANCHOR_PASSES - pass) / ANCHOR_PASSES
            circles.forEach { it.anchor(strength) }
        }
        var moved = false
        for (i in circles.indices) {
            for (j in 0 until i) {
                if (circles[i].separate(circles[j], random)) moved = true
            }
        }
        if (!moved) break
    }
    if (!hasOverlaps(circles)) return circles.map { it.result() }

    return packNearCentroids(circles) ?: packInCells(circles)
}

private fun hasOverlaps(circles: List<Body>): Boolean = circles.indices.any { i ->
    (0 until i).any { j -> circles[i].overlaps(circles[j]) }
}

/** Largest-first placement at the nearest free lattice point or the original clamped centroid. */
private fun packNearCentroids(circles: List<Body>): List<MappaMundiCircle>? {
    val placed = mutableListOf<MappaMundiCircle>()
    for (body in circles.sortedWith(compareByDescending<Body> { it.radius }.thenBy { it.iso })) {
        var best: MappaMundiCircle? = null
        var bestDistance = Double.POSITIVE_INFINITY
        fun consider(x: Double, y: Double) {
            val distance = squaredDistance(x - body.originX, y - body.originY)
            if (distance >= bestDistance) return
            val candidate = MappaMundiCircle(body.iso, x, y, body.radius)
            if (placed.none { overlaps(candidate, it) }) {
                best = candidate
                bestDistance = distance
            }
        }
        consider(body.originX, body.originY)
        if (bestDistance != 0.0) {
            for (row in 0 until FALLBACK_ROWS) {
                val y = body.radius + (WORLD_HEIGHT - 2 * body.radius) * row / (FALLBACK_ROWS - 1)
                for (column in 0 until FALLBACK_COLUMNS) {
                    val x = body.radius + (WORLD_WIDTH - 2 * body.radius) * column / (FALLBACK_COLUMNS - 1)
                    consider(x, y)
                }
            }
        }
        placed += best ?: return null
    }
    return placed.sortedBy { it.iso }
}

/** Guaranteed packing: one circle per cell, with a single scale for all radii. */
private fun packInCells(circles: List<Body>): List<MappaMundiCircle> {
    val columns = ceil(sqrt(circles.size * WORLD_WIDTH / WORLD_HEIGHT)).toInt()
    val rows = (circles.size - 1) / columns + 1
    val width = WORLD_WIDTH / columns
    val height = WORLD_HEIGHT / rows
    val scale = minOf(1.0, minOf(width, height) * GRID_RADIUS_FRACTION / circles.maxOf { it.radius })
    val occupied = BooleanArray(rows * columns)
    return circles.sortedWith(compareByDescending<Body> { it.radius }.thenBy { it.iso }).map { body ->
        var best = -1
        var bestDistance = Double.POSITIVE_INFINITY
        for (cell in occupied.indices) {
            if (occupied[cell]) continue
            val x = (cell % columns + 0.5) * width
            val y = (cell / columns + 0.5) * height
            val distance = squaredDistance(x - body.originX, y - body.originY)
            if (distance < bestDistance) {
                best = cell
                bestDistance = distance
            }
        }
        check(best >= 0)
        occupied[best] = true
        MappaMundiCircle(body.iso, (best % columns + 0.5) * width, (best / columns + 0.5) * height, body.radius * scale)
    }.sortedBy { it.iso }
}

private fun squaredDistance(dx: Double, dy: Double): Double = dx * dx + dy * dy

private fun overlaps(a: MappaMundiCircle, b: MappaMundiCircle): Boolean =
    overlaps(a.x - b.x, a.y - b.y, a.radius + b.radius)

private fun overlaps(dx: Double, dy: Double, minimum: Double): Boolean {
    val threshold = (minimum - OVERLAP_TOLERANCE).coerceAtLeast(0.0)
    return squaredDistance(dx, dy) < threshold * threshold
}

private class Body(country: MappaMundiCountry, val radius: Double) {
    val iso = country.iso
    val originX = country.x.coerceIn(radius, WORLD_WIDTH - radius)
    val originY = country.y.coerceIn(radius, WORLD_HEIGHT - radius)
    var x = originX
        private set
    var y = originY
        private set

    fun result(): MappaMundiCircle = MappaMundiCircle(iso, x, y, radius)

    fun overlaps(other: Body): Boolean = overlaps(x - other.x, y - other.y, radius + other.radius)

    fun jitter(random: Random) {
        val angle = random.nextDouble() * 2 * PI
        move(radius * JITTER_FRACTION * cos(angle), radius * JITTER_FRACTION * sin(angle))
    }

    fun anchor(strength: Double) = move((originX - x) * strength, (originY - y) * strength)

    private fun move(dx: Double, dy: Double) {
        x = (x + dx).coerceIn(radius, WORLD_WIDTH - radius)
        y = (y + dy).coerceIn(radius, WORLD_HEIGHT - radius)
    }

    fun separate(other: Body, random: Random): Boolean {
        val dx = x - other.x
        val dy = y - other.y
        val minimum = radius + other.radius
        if (!overlaps(dx, dy, minimum)) return false

        val distance = sqrt(squaredDistance(dx, dy))
        val shift = (minimum * CLEARANCE - distance) / 2
        val angle = if (distance == 0.0) random.nextDouble() * 2 * PI else 0.0
        val sx = shift * (if (distance == 0.0) cos(angle) else dx / distance)
        val sy = shift * (if (distance == 0.0) sin(angle) else dy / distance)
        move(sx, sy)
        other.move(-sx, -sy)
        return true
    }
}
