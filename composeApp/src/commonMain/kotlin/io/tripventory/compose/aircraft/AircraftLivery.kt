package io.tripventory.compose.aircraft

/** Which coordinates a layer uses, and therefore which parts it paints. */
internal enum class LiveryFrame(val code: Char) {
    /** Body: x is the share of the length from the nose, y the height, -1 at the keel and 1 at the crown. */
    BODY('f'),
    /** Fin and body together, so a shape runs from the tail into the body: origin at the middle of the fin's foot, one unit is the height of the fin, x grows aft. */
    TAIL('t'),
    /** The tail frame, on the fin alone. */
    FIN('v'),
    /** The tail frame, on the body alone. */
    REAR('r'),
    /** Engine cowl: x runs from the lip to the nozzle, y from the bottom (-1) to the top (1). */
    ENGINE('e'),
    /** Wing tip device: x is the share of its height, below zero on a part that points down, y the chord. */
    TIP('w'),
}

internal enum class LiveryShape(val arguments: IntRange) {
    /** Everything. */
    FILL(0..0),
    /** Under y = a + b·x + c·x². ABOVE is the other side of it. */
    BELOW(1..3), ABOVE(1..3),
    /** Behind x = a + b·y + c·y². FORE is the other side of it. */
    AFT(1..3), FORE(1..3),
    /** A stripe along y = a + c·x + d·x², b wide; with e it is e wide at the far end of its clip. */
    BAND(2..5),
    /** An upright stripe along x = a + c·y + d·y², b wide. */
    POST(2..4),
    /** Under a wave: level, height, length, phase, slope. */
    WAVE(3..5),
    DISC(3..3), RING(4..4),
    /** A closed polygon of x, y pairs. */
    POLY(6..64),
    /** Runs from clear at x = a to full at x = b, or upwards when c is 1. */
    FADE(2..3),
    /** Slanted repeating stripes: period, share, slant, shift. */
    STRIPES(3..4),
    /** Dots that shrink from x = c to x = d: pitch, radius. */
    DOTS(2..4),
    /** Triangles of three shades of the colour: size, strength. */
    MOSAIC(2..2),
    /** A checkerboard: size. */
    CHECK(1..1),
}

/** One painted shape. [from] and [to] clip it along x. */
internal class LiveryLayer(val frame: LiveryFrame, val shape: LiveryShape, val color: Int, val alpha: Float, val p: FloatArray, val from: Float, val to: Float, val low: Float, val high: Float) {
    /** The box around a polygon. */
    val left = bound(0, false); val right = bound(0, true); val bottom = bound(1, false); val top = bound(1, true)

    /** Width of a column of [edges]. */
    val column = (right - left) / COLUMNS

    /** Edges of a polygon by upright column, each as the place of its end in [p]. A column also knows the edges of its neighbours, for soft borders. */
    val edges: Array<IntArray> by lazy {
        Array(COLUMNS) { c ->
            val a = left + (c - 1) * column; val b = left + (c + 2) * column
            (p.indices step 2).filter { i -> val x = p[i]; val before = p[(i + p.size - 2) % p.size]; minOf(x, before) <= b && maxOf(x, before) >= a }.toIntArray()
        }
    }

    private fun bound(first: Int, most: Boolean): Float {
        if (shape != LiveryShape.POLY) return 0f
        var edge = p[first]
        for (i in first until p.size step 2) edge = if (most) maxOf(edge, p[i]) else minOf(edge, p[i])
        return edge
    }

    companion object {
        const val COLUMNS = 24
    }
}

/**
 * A word on both sides. [size] is the height of its capitals as a share of the height of the part it stands [on]: the body, the fin, the engine cowl or the wing tip device.
 * [font] may carry the width of its letters, as in `black*1.3`.
 * [turn] leans it by degrees along the leading edge of the fin. A title that [stays] keeps its distance from the nose on both sides, instead of changing places with its neighbours.
 */
internal class LiveryTitle(val on: LiveryFrame, val text: String, val font: String, val color: Int, val x: Float, val y: Float, val size: Float, val slant: Float, val spacing: Float,
                           val turn: Float = 0f, val stays: Boolean = false) {
    val onFin: Boolean get() = on == LiveryFrame.FIN
}

/** The airline mark. [size] is a share of the height of the part it stands [on]: the body, the fin or the wing tip device. [ink] paints it in one colour that runs into [fade] towards the bottom.
 * [facing] keeps a mark looking at the nose: 1 when its artwork looks left, so the right side is mirrored, -1 when it looks right, so the left side is. Only marks that really do so on the aircraft may use it. */
internal class LiveryMark(val on: LiveryFrame, val x: Float, val y: Float, val size: Float, val ink: Int?, val plate: Int?, val fade: Int? = null, val facing: Int = 0) {
    val onFin: Boolean get() = on == LiveryFrame.FIN
}

/** How closely a livery follows the real one. The words shown to the user depend on it. */
internal enum class LiveryFidelity {
    /** Written by hand after the airline's published design. */
    AIRLINE,
    /** One particular airframe that wears its own design. */
    AIRFRAME,
    /** Composed from the colours of the airline's mark. Never presented as the real thing. */
    COMPOSED,
    /** No airline is known. */
    NEUTRAL,
}

/** A declarative livery: a few colours and a short list of shapes. No bitmap is stored for any of them. */
internal class AircraftLivery(
    val id: String, val airline: String?, val fidelity: LiveryFidelity,
    val base: Int, val belly: Int?, val bellyLine: Float, val tail: Int, val engine: Int, val tip: Int, val wing: Int,
    val layers: List<LiveryLayer>, val titles: List<LiveryTitle>, val marks: List<LiveryMark>,
)

/** One row of `liveries.tsv`: a livery together with where and when it applies. */
internal class LiveryRow(
    val slug: String, val codes: List<String>, val families: Set<String>, val since: String, val until: String,
    /** Types the airline is known for, the best-known first; historic ones follow after a slash. */
    val fleet: List<String>, val livery: AircraftLivery,
)

/**
 * Reads the livery language. A livery is a list of statements separated by semicolons:
 *
 * `base RRGGBB`, `belly RRGGBB [line]`, `tail`, `engine`, `tip`, `wing` set the plain colours;
 * `title "Text" colour x y size [font] [slant] [spacing] [turn] [stay]` writes on both sides of the body and `word` on the fin, `cowl` on the engines (x from the lip, y from -1 to 1) and `tag` on the wing tip devices;
 * `mark b|f|w x y size [ink[>fade]|-] [plate|-] [left|right]` places the airline mark on the body, the fin or the wing tip devices, and says which way its artwork looks if it must face the nose on both sides;
 * a place x along the body is a share of its length, or metres from the nose when it is above 1;
 * `f:shape colour numbers… [x=a..b] [y=a..b] [@alpha]` paints a [LiveryShape] in a [LiveryFrame].
 */
internal object LiveryLanguage {
    private val WORDS = mapOf("title" to LiveryFrame.BODY, "word" to LiveryFrame.FIN, "cowl" to LiveryFrame.ENGINE, "tag" to LiveryFrame.TIP)
    private val statement = Regex("""\s*;\s*""")
    private val word = Regex(""""[^"]*"|\S+""")

    fun color(text: String): Int {
        require(text.length == 6) { "Colour $text" }
        return text.toInt(16)
    }

    fun parse(id: String, airline: String?, fidelity: LiveryFidelity, program: String, inherited: String = ""): AircraftLivery {
        var base = 0xF7F8FA
        var belly: Int? = null
        var bellyLine = -0.45f
        var tail: Int? = null
        var engine: Int? = null
        var tip: Int? = null
        var wing = 0xC3C8CE
        val layers = ArrayList<LiveryLayer>()
        val titles = ArrayList<LiveryTitle>()
        val marks = ArrayList<LiveryMark>()
        for (line in statement.split("$inherited;$program")) {
            if (line.isBlank()) continue
            val words = word.findAll(line).map { it.value }.toList()
            val head = words[0]
            fun number(i: Int, default: Float) = words.getOrNull(i)?.toFloat() ?: default
            when (head) {
                "base" -> base = color(words[1])
                "belly" -> { belly = color(words[1]); bellyLine = number(2, -0.45f) }
                "tail" -> tail = color(words[1])
                "engine" -> engine = color(words[1])
                "tip" -> tip = color(words[1])
                "wing" -> wing = color(words[1])
                "title", "word", "cowl", "tag" -> titles += LiveryTitle(WORDS.getValue(head), words[1].trim('"'), words.getOrElse(6) { "bold" }, color(words[2]), number(3, 0.3f), number(4, 0.55f), number(5, 0.3f), number(7, 0f), number(8, 0f),
                    number(9, 0f), words.getOrNull(10) == "stay")
                "mark" -> marks += LiveryMark(when (words[1]) { "f" -> LiveryFrame.FIN; "w" -> LiveryFrame.TIP; else -> LiveryFrame.BODY }, number(2, 0f), number(3, 0.5f), number(4, 0.5f),
                    words.getOrNull(5)?.takeIf { it != "-" }?.let { color(it.substringBefore('>')) }, words.getOrNull(6)?.takeIf { it != "-" }?.let(::color),
                    words.getOrNull(5)?.substringAfter('>', "")?.takeIf(String::isNotEmpty)?.let(::color), when (words.getOrNull(7)) { "left" -> 1; "right" -> -1; else -> 0 })
                else -> layers += layer(id, words)
            }
        }
        return AircraftLivery(id, airline, fidelity, base, belly, bellyLine, tail ?: base, engine ?: base, tip ?: base, wing, layers, titles, marks)
    }

    private fun layer(id: String, words: List<String>): LiveryLayer {
        val head = words[0]
        val frame = requireNotNull(LiveryFrame.entries.find { head.length > 2 && it.code == head[0] && head[1] == ':' }) { "$id: unknown statement $head" }
        val shape = LiveryShape.valueOf(head.substring(2).uppercase())
        var from = -9f; var to = 9f; var low = -9f; var high = 9f; var alpha = 1f
        val numbers = ArrayList<Float>()
        for (w in words.drop(2)) when {
            w.startsWith("x=") -> { from = w.drop(2).substringBefore("..").toFloat(); to = w.substringAfter("..").toFloat() }
            w.startsWith("y=") -> { low = w.drop(2).substringBefore("..").toFloat(); high = w.substringAfter("..").toFloat() }
            w.startsWith("@") -> alpha = w.drop(1).toFloat()
            else -> numbers += w.toFloat()
        }
        require(numbers.size in shape.arguments) { "$id: $head takes ${shape.arguments} numbers" }
        return LiveryLayer(frame, shape, color(words[1]), alpha, numbers.toFloatArray(), from, to, low, high)
    }

    /** Rows of `liveries.tsv`: slug, codes, families, since, until, fleet, program. A dated or family row inherits nothing unless its program starts with `+`. */
    fun rows(raw: String): List<LiveryRow> {
        val general = HashMap<String, String>()
        return raw.lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }.map { line ->
            val f = line.split('\t')
            require(f.size == 7) { "Livery row: $line" }
            if (f[0] !in general) general[f[0]] = f[6]
            val inherits = f[6].startsWith("+")
            val id = f[0] + (if (f[2].isEmpty()) "" else "@" + f[2]) + (if (f[4].isEmpty()) "" else "<" + f[4])
            LiveryRow(f[0], f[1].split('/').filter(String::isNotEmpty), f[2].split(',').filter(String::isNotEmpty).toSet(), f[3], f[4], f[5].split(',').filter(String::isNotEmpty),
                parse(id, f[0], LiveryFidelity.AIRLINE, f[6].removePrefix("+"), if (inherits) general.getValue(f[0]) else ""))
        }.toList()
    }
}
