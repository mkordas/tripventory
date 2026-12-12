package io.tripventory.shared.mappamundi

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Projected centroid in a 2 by 1 world, with the origin at top left. */
data class MappaMundiCountry(val iso: String, val x: Double, val y: Double, val value: Int) {
    init {
        require(iso.isNotBlank() && x in 0.0..2.0 && y in 0.0..1.0 && value >= 0)
    }
}

data class MappaMundiCircle(val iso: String, val x: Double, val y: Double, val radius: Double)

private const val MAX_PASSES = 300

/**
 * Returns positive measures in ISO order. Zero measures have no area and remain
 * available to the caller as original centroids for the separate dot layer.
 */
fun mappaMundiLayout(countries: List<MappaMundiCountry>, seed: Int = 0): List<MappaMundiCircle> {
    require(countries.distinctBy { it.iso }.size == countries.size)
    val ordered = countries.filter { it.value > 0 }.sortedBy { it.iso }
    if (ordered.isEmpty()) return emptyList()

    val total = ordered.sumOf { it.value.toDouble() }
    // Allocate a quarter of the world area before fitting the outer edges.
    val circles = ordered.map {
        Body(it, sqrt(0.5 * it.value / total / kotlin.math.PI))
    }
    val random = Random(seed)
    for (pass in 1..MAX_PASSES) {
        var moved = false
        for (i in circles.indices) {
            for (j in 0 until i) {
                if (circles[i].separate(circles[j], random)) moved = true
            }
        }
        if (!moved) break
    }

    // Uniform scaling about the map centre preserves area ratios and aspect.
    val extent = circles.maxOf {
        maxOf(abs(it.x - 1.0) + it.radius, 2 * (abs(it.y - 0.5) + it.radius))
    }.coerceAtLeast(1.0)
    return circles.map {
        MappaMundiCircle(it.iso, 1 + (it.x - 1) / extent, 0.5 + (it.y - 0.5) / extent, it.radius / extent)
    }
}

private class Body(country: MappaMundiCountry, val radius: Double) {
    val iso = country.iso
    var x = country.x
    var y = country.y

    fun separate(other: Body, random: Random): Boolean {
        val dx = x - other.x
        val dy = y - other.y
        val minimum = radius + other.radius
        val squared = dx * dx + dy * dy
        if (squared >= minimum * minimum) return false

        val distance = sqrt(squared)
        // A small clearance prevents repeated contact from rounding errors.
        val shift = (minimum * 1.02 - distance) / 2
        val angle = if (distance == 0.0) random.nextDouble() * 2 * kotlin.math.PI else 0.0
        val sx = shift * (if (distance == 0.0) cos(angle) else dx / distance)
        val sy = shift * (if (distance == 0.0) sin(angle) else dy / distance)
        x += sx
        y += sy
        other.x -= sx
        other.y -= sy
        return true
    }
}
