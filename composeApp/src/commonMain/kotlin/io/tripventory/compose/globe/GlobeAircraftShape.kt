package io.tripventory.compose.globe

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Original procedural airframes. Proportions follow published overall dimensions of each family (metres); there is
 * no livery and no per-airline asset. Identity comes from the ICAO designator the flight already carries, so this is
 * a presentation rule, not a second aircraft catalogue.
 */
internal enum class GlobeAircraftShape(
    val lengthM: Double,
    val spanM: Double,
    val bodyM: Double,
    val sweepDegrees: Double,
    val engines: Engines,
    val highWing: Boolean = false,
    val tTail: Boolean = false,
    /** Extra crown height as a share of the body radius, and where along the body it ends. */
    val crown: Double = 0.0,
    val crownEnd: Double = 0.0,
    val rakedTips: Boolean = false,
) {
    AIRBUS_A320(37.6, 35.8, 3.95, 25.0, Engines.WING_TWO),
    BOEING_737(39.5, 35.8, 3.76, 25.0, Engines.WING_TWO),
    AIRBUS_A330(63.7, 60.3, 5.64, 30.0, Engines.WING_TWO),
    AIRBUS_A350(66.8, 64.8, 5.96, 32.0, Engines.WING_TWO, rakedTips = true),
    AIRBUS_A380(72.7, 79.8, 7.14, 33.5, Engines.WING_FOUR, crown = 0.42, crownEnd = 0.82),
    BOEING_747(70.7, 64.4, 6.5, 37.5, Engines.WING_FOUR, crown = 0.44, crownEnd = 0.34),
    BOEING_777(73.9, 64.8, 6.2, 31.6, Engines.WING_TWO, rakedTips = true),
    BOEING_787(62.8, 60.1, 5.77, 32.2, Engines.WING_TWO, rakedTips = true),
    REGIONAL_JET(36.2, 24.9, 2.7, 26.0, Engines.REAR_TWO, tTail = true),
    TURBOPROP(27.2, 27.0, 2.87, 2.5, Engines.PROP_TWO, highWing = true, tTail = true),
    LIGHT_PROPELLER(8.3, 11.0, 1.15, 0.0, Engines.PROP_NOSE, highWing = true),

    /** Neutral modern twin for unknown types; it deliberately resembles no single model. */
    GENERIC_JET(48.0, 44.0, 4.6, 28.0, Engines.WING_TWO);

    enum class Engines { WING_TWO, WING_FOUR, REAR_TWO, PROP_TWO, PROP_NOSE }

    /** Gentle on-screen size difference: an A380 is clearly larger than an ATR without dwarfing it. */
    val relativeSize: Double get() = (max(lengthM, spanM) / 48.0).pow(0.3)

    companion object {
        fun forIcao(designator: String?): GlobeAircraftShape {
            val code = designator?.trim()?.uppercase().orEmpty()
            return when {
                code in setOf("A318", "A319", "A320", "A321", "A19N", "A20N", "A21N") -> AIRBUS_A320
                code in setOf("A332", "A333", "A337", "A338", "A339") -> AIRBUS_A330
                code in setOf("A359", "A35K") -> AIRBUS_A350
                code == "A388" -> AIRBUS_A380
                code.matches(Regex("B7(3[1-9]|3[6-9]M)|B3[789]M|B3XM")) -> BOEING_737
                code.matches(Regex("B74[1-8SRD]|BLCF")) -> BOEING_747
                code.matches(Regex("B77[23LWFX]|B77[89]")) -> BOEING_777
                code.matches(Regex("B78[89X]")) -> BOEING_787
                code.matches(Regex("CRJ[127X9]|E13[5-9]|E145|E45X|F28|F70|F100|J328|YK40|T134")) -> REGIONAL_JET
                code.matches(Regex("AT[47][2-6]|DH8[A-D]|DHC[567]|F27|F50|SF34|SB20|JS[34]1|B190|SW4|D328|SH3[36]|AN(24|26|28|32)|A140|MA60|E1[12]0")) -> TURBOPROP
                code.matches(Regex("C1[5678][0-9]|C172|C208|P28A|SR2[02]|DA4[02]|DHC[23]|PC(6|12)|TBM[789]|TRIN")) -> LIGHT_PROPELLER
                else -> GENERIC_JET
            }
        }
    }
}

internal enum class GlobeAircraftMaterial { BODY, WING, ACCENT, ENGINE, GLASS, PROPELLER }

/** A flat convex face; vertices are counter-clockwise from outside. Axes: x right, y nose, z up; longest side is 1. */
internal class GlobeAircraftFace(val corners: List<GlobeVector>, val material: GlobeAircraftMaterial) {
    val normal: GlobeVector = run {
        val a = corners[0]
        var n = GlobeVector(0.0, 0.0, 0.0)
        for (i in 1 until corners.lastIndex) n += (corners[i] - a) cross (corners[i + 1] - a)
        n.normalized()
    }
    val center: GlobeVector = corners.fold(GlobeVector(0.0, 0.0, 0.0)) { acc, p -> acc + p } * (1.0 / corners.size)
}

internal class GlobeAircraftMesh private constructor(val faces: List<GlobeAircraftFace>) {

    companion object {
        private val cache = mutableMapOf<GlobeAircraftShape, GlobeAircraftMesh>()

        fun of(shape: GlobeAircraftShape): GlobeAircraftMesh = cache.getOrPut(shape) { GlobeAircraftMesh(Builder(shape).build()) }
    }

    private class Builder(private val s: GlobeAircraftShape) {
        private val scale = 1 / max(s.lengthM, s.spanM)
        private val length = s.lengthM * scale
        private val halfSpan = s.spanM * scale / 2
        // Slightly fuller than life: at marker size a true-to-scale tube would read as a needle.
        private val radius = s.bodyM * scale / 2 * 1.16
        private val faces = mutableListOf<GlobeAircraftFace>()
        private val light = s == GlobeAircraftShape.LIGHT_PROPELLER

        fun build(): List<GlobeAircraftFace> {
            fuselage()
            wings()
            tail()
            engines()
            return faces
        }

        private fun face(material: GlobeAircraftMaterial, vararg p: GlobeVector) {
            faces += GlobeAircraftFace(p.toList(), material)
        }

        /** Station [t] runs from the nose (0) to the tail cone (1). */
        private fun y(t: Double) = length * (0.5 - t)

        private fun bodyRadius(t: Double): Double {
            val nose = if (light) 0.10 else 0.13
            val taper = if (light) 0.42 else 0.64
            return radius * when {
                t < nose -> sqrt(1 - (1 - t / nose).pow(2.0)).coerceAtLeast(0.03)
                t > taper -> 1 - 0.90 * ((t - taper) / (1 - taper)).pow(1.55)
                else -> 1.0
            }
        }

        private fun bodyRise(t: Double): Double {
            val tail = ((t - 0.64) / 0.36).coerceIn(0.0, 1.0)
            return radius * (0.55 * tail.pow(1.5) - 0.16 * (1 - t / 0.13).coerceIn(0.0, 1.0).pow(2.0))
        }

        private fun crownAt(t: Double): Double {
            if (s.crown == 0.0) return 0.0
            val rise = ((t - 0.03) / 0.09).coerceIn(0.0, 1.0)
            val fall = ((s.crownEnd - t) / 0.12).coerceIn(0.0, 1.0)
            return s.crown * rise * rise * (3 - 2 * rise) * fall * fall * (3 - 2 * fall)
        }

        private fun fuselage() {
            val stations = doubleArrayOf(0.0, 0.012, 0.03, 0.055, 0.085, 0.13, 0.22, 0.34, 0.46, 0.56, 0.64, 0.72, 0.80, 0.88, 0.95, 1.0)
            val n = 16
            fun point(i: Int, k: Int): GlobeVector {
                val t = stations[i]
                val a = 2 * PI * k / n
                val r = bodyRadius(t)
                val lift = max(sin(a), 0.0) * crownAt(t) * r
                return GlobeVector(cos(a) * r, y(t), sin(a) * r + lift + bodyRise(t))
            }
            for (i in 0 until stations.lastIndex) for (k in 0 until n) {
                val t = (stations[i] + stations[i + 1]) / 2
                val a = (k + 0.5) * 360.0 / n
                val windshield = if (light) t in 0.13..0.30 && a in 20.0..160.0 else t in 0.03..0.056 && a in 22.0..158.0
                face(
                    if (windshield) GlobeAircraftMaterial.GLASS else GlobeAircraftMaterial.BODY,
                    point(i, k), point(i + 1, k), point(i + 1, (k + 1) % n), point(i, (k + 1) % n),
                )
            }
        }

        /** Tapered panel between two chord lines; [thickness] is the half height at the root. */
        private fun surface(
            root: Pair<GlobeVector, Double>, tip: Pair<GlobeVector, Double>, thicknessAxis: GlobeVector,
            thickness: Double, sections: Int, material: GlobeAircraftMaterial, tipThickness: Double = thickness * 0.35,
        ) {
            fun chord(f: Double): Triple<GlobeVector, GlobeVector, GlobeVector> {
                val lead = root.first + (tip.first - root.first) * f
                val size = root.second + (tip.second - root.second) * f
                val h = thickness + (tipThickness - thickness) * f
                return Triple(lead, lead - GlobeVector(0.0, size, 0.0), thicknessAxis * h)
            }
            for (i in 0 until sections) {
                val (l0, t0, h0) = chord(i.toDouble() / sections)
                val (l1, t1, h1) = chord((i + 1.0) / sections)
                // Upper and lower skins meet the leading edge ridge at 30% chord, which catches light like a real aerofoil.
                val r0 = l0 + (t0 - l0) * 0.3
                val r1 = l1 + (t1 - l1) * 0.3
                orientedQuad(material, thicknessAxis, l0, l1, r1 + h1, r0 + h0)
                orientedQuad(material, thicknessAxis, r0 + h0, r1 + h1, t1, t0)
                orientedQuad(material, thicknessAxis * -1.0, l0, l1, r1 - h1, r0 - h0)
                orientedQuad(material, thicknessAxis * -1.0, r0 - h0, r1 - h1, t1, t0)
            }
        }

        private fun orientedQuad(material: GlobeAircraftMaterial, outward: GlobeVector, a: GlobeVector, b: GlobeVector, c: GlobeVector, d: GlobeVector) {
            val f = GlobeAircraftFace(listOf(a, b, c, d), material)
            faces += if ((f.normal dot outward) >= 0) f else GlobeAircraftFace(listOf(d, c, b, a), material)
        }

        private val wingRootLead get() = if (s.sweepDegrees < 5) (if (light) length * 0.20 else length * 0.10) else length * 0.155
        private val wingZ get() = if (s.highWing) radius * 0.92 else -radius * 0.42
        private val rootChord get() = if (s.sweepDegrees < 5) halfSpan * (if (light) 0.27 else 0.19) else halfSpan * 0.42
        private val dihedral get() = if (s.highWing) 0.01 else 0.085

        /** Leading edge of the right wing at span fraction [f]. */
        private fun wingLead(f: Double): GlobeVector {
            val x = radius * 0.55 + (halfSpan - radius * 0.55) * f
            return GlobeVector(x, wingRootLead - tan(s.sweepDegrees * GlobeVector.RAD) * (x - radius * 0.55), wingZ + dihedral * x)
        }

        private fun wingChord(f: Double): Double = when {
            s.sweepDegrees < 5 -> rootChord * (1 - 0.38 * f)
            // The trailing-edge kink ("Yehudi") that makes a jetliner wing recognisable from above.
            f < 0.36 -> rootChord * (1 - 1.42 * f)
            else -> rootChord * (0.489 - 0.47 * (f - 0.36))
        }

        private fun mirrored(build: (GlobeVector) -> GlobeVector, block: ((GlobeVector) -> GlobeVector) -> Unit) {
            block(build)
            block { build(it).let { p -> GlobeVector(-p.x, p.y, p.z) } }
        }

        private fun wings() {
            val up = GlobeVector(0.0, 0.0, 1.0)
            val thick = radius * (if (s.sweepDegrees < 5) 0.20 else 0.24)
            val stops = if (s.rakedTips) listOf(0.0, 0.18, 0.36, 0.62, 0.90) else listOf(0.0, 0.18, 0.36, 0.66, 1.0)
            mirrored({ it }) { m ->
                for (i in 0 until stops.lastIndex) {
                    val a = stops[i]; val b = stops[i + 1]
                    surface(m(wingLead(a)) to wingChord(a), m(wingLead(b)) to wingChord(b), up, thick * (1 - a * 0.7), 1, GlobeAircraftMaterial.WING, thick * (1 - b * 0.7))
                }
                if (s.rakedTips) {
                    val end = wingLead(1.0) - GlobeVector(0.0, halfSpan * 0.055, -halfSpan * 0.02)
                    surface(m(wingLead(0.90)) to wingChord(0.90), m(end) to wingChord(1.0) * 0.22, up, thick * 0.35, 1, GlobeAircraftMaterial.WING)
                } else if (!light && s != GlobeAircraftShape.TURBOPROP) {
                    val base = wingLead(1.0)
                    val tip = base + GlobeVector(halfSpan * 0.012, -halfSpan * 0.05, halfSpan * 0.075)
                    surface(m(base) to wingChord(1.0), m(tip) to wingChord(1.0) * 0.45, m(GlobeVector(1.0, 0.0, 0.0)), thick * 0.12, 1, GlobeAircraftMaterial.ACCENT)
                }
            }
        }

        private fun tail() {
            val finHeight = radius * (if (light) 1.9 else if (s.tTail) 2.3 else 2.55)
            val finChord = length * (if (light) 0.13 else 0.125)
            val root = GlobeVector(0.0, y(0.835), bodyRise(0.86) + bodyRadius(0.86) * 0.6)
            val tip = GlobeVector(0.0, y(0.835) - finHeight * (if (light) 0.45 else 0.80), root.z + finHeight)
            surface(root to finChord, tip to finChord * 0.42, GlobeVector(1.0, 0.0, 0.0), radius * 0.10, 2, GlobeAircraftMaterial.ACCENT)

            val stabSpan = halfSpan * (if (light) 0.34 else 0.36)
            val stabChord = length * (if (light) 0.10 else 0.085)
            val stabRoot = if (s.tTail) tip + GlobeVector(0.0, stabChord * 0.15, 0.0) else GlobeVector(0.0, y(0.885), bodyRise(0.9) + bodyRadius(0.9) * 0.1)
            val sweep = tan((if (s.sweepDegrees < 5) 6.0 else s.sweepDegrees + 3) * GlobeVector.RAD)
            mirrored({ it }) { m ->
                val end = stabRoot + GlobeVector(stabSpan, -stabSpan * sweep, stabSpan * 0.06)
                surface(m(stabRoot) to stabChord, m(end) to stabChord * 0.42, GlobeVector(0.0, 0.0, 1.0), radius * 0.08, 2, GlobeAircraftMaterial.WING)
            }
        }

        private fun nacelle(front: GlobeVector, size: Double, long: Double) {
            val n = 10
            val profile = listOf(0.0 to 0.92, 0.18 to 1.06, 0.62 to 0.94, 1.0 to 0.56)
            fun p(i: Int, k: Int): GlobeVector {
                val (t, r) = profile[i]
                val a = 2 * PI * k / n
                return front + GlobeVector(cos(a) * r * size, -t * long, sin(a) * r * size)
            }
            for (i in 0 until profile.lastIndex) for (k in 0 until n) {
                face(if (i == 0) GlobeAircraftMaterial.WING else GlobeAircraftMaterial.ENGINE, p(i, k), p(i + 1, k), p(i + 1, (k + 1) % n), p(i, (k + 1) % n))
            }
            faces += GlobeAircraftFace(List(n) { k -> p(0, k) }, GlobeAircraftMaterial.GLASS)
        }

        /** Spinning blades read as a faint disc. */
        private fun propeller(center: GlobeVector, size: Double) {
            val n = 18
            faces += GlobeAircraftFace(List(n) { k ->
                val a = 2 * PI * k / n
                center + GlobeVector(cos(a) * size, 0.0, sin(a) * size)
            }, GlobeAircraftMaterial.PROPELLER)
        }

        private fun engines() {
            when (s.engines) {
                GlobeAircraftShape.Engines.WING_TWO, GlobeAircraftShape.Engines.WING_FOUR -> {
                    val spots = if (s.engines == GlobeAircraftShape.Engines.WING_FOUR) listOf(0.30, 0.58) else listOf(0.29)
                    val size = radius * (if (spots.size == 2) 0.40 else 0.52)
                    mirrored({ it }) { m ->
                        for (f in spots) {
                            val lead = wingLead(f)
                            nacelle(m(lead + GlobeVector(0.0, size * 2.3, -size * 1.05)), size, size * 4.1)
                        }
                    }
                }
                GlobeAircraftShape.Engines.REAR_TWO -> mirrored({ it }) { m ->
                    nacelle(m(GlobeVector(radius * 1.45, y(0.70), radius * 0.42)), radius * 0.46, radius * 2.7)
                }
                GlobeAircraftShape.Engines.PROP_TWO -> mirrored({ it }) { m ->
                    val at = wingLead(0.27) + GlobeVector(0.0, radius * 1.5, -radius * 0.18)
                    nacelle(m(at), radius * 0.36, radius * 4.0)
                    propeller(m(at + GlobeVector(0.0, radius * 0.12, 0.0)), radius * 1.42)
                }
                GlobeAircraftShape.Engines.PROP_NOSE -> propeller(GlobeVector(0.0, length * 0.505, 0.0), radius * 1.55)
            }
        }
    }
}
