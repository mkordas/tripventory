package io.tripventory.compose.aircraft

/** How an engine hangs on the airframe. */
internal enum class AircraftMount { WING, REAR, FIN, DUCT, ROOF, NOSE, OVERWING, BOX }

/**
 * One kind of engine on an airframe. [at] is a share of the semi-span for engines on the wing, and of the body length for all others;
 * every wing or rear engine has a twin on the other side.
 */
internal class AircraftEngine(
    val mount: AircraftMount, val at: Float, val diameter: Float, val length: Float,
    /** Share of the diameter by which the axis lies below its attachment, and share of the length that stands ahead of it. */
    val drop: Float, val ahead: Float,
    /** Number of propeller blades; 0 for a jet. */
    val blades: Int, val propeller: Float,
    /** The cowl covers the whole engine, so no separate core nozzle is seen. */
    val long: Boolean, val chevrons: Boolean, val flat: Boolean,
)

/** The end of a wing. Names follow the manufacturers. */
internal enum class AircraftTip { NONE, FENCE, SHARKLET, BLENDED, SPLIT, FEATHER, CANTED, RAKED, CURVED, TWIN }

/**
 * Parametric definition of one airframe, in metres. Everything the mesh builder needs, and nothing it can work out by itself.
 * Rows of `airframes.tsv` inherit from another row, so a further variant normally lists only the values that differ.
 */
internal class AircraftAirframe(val id: String, val family: String, private val values: Map<String, String>) {
    private fun number(key: String, default: Float): Float = values[key]?.toFloat() ?: default
    private fun list(key: String): FloatArray = values[key]?.takeIf(String::isNotBlank)?.split(',')?.map(String::toFloat)?.toFloatArray() ?: FloatArray(0)

    // Body. Heights are shares of half the body height, lengths of the nose and the tail cone shares of the body height.
    val length = number("len", 0f)
    val span = number("span", 0f)
    val width = number("w", 0f)
    val height = number("h", width)
    val nose = number("nose", 1.25f)
    val noseDrop = number("drop", -0.18f)
    val noseTop = number("ntop", 0.72f)
    val noseBelow = number("nbot", 0.5f)
    val cone = number("cone", 3.2f)
    val coneRise = number("rise", 0.52f)
    val coneEnd = number("end", 0.10f)
    /** Extra crown: height, width of the crown as a share of the body, start and end along the body, length of the ramps. */
    val hump = list("hump")
    val fairing = number("fair", 0.10f)

    // Wing.
    val wingAt = number("wing", 0.33f)
    val wingZ = number("wz", -0.55f)
    val rootChord = number("cr", 6f)
    val kinkAt = number("ka", 0.38f)
    val kinkChord = number("ck", 3.8f)
    val tipChord = number("ct", 1.5f)
    val sweep = number("sweep", 27f)
    /** Sweep of the outer wing when it differs, as on Concorde. */
    val outerSweep = number("sweep2", sweep)
    val dihedral = number("dih", 5.5f)
    val flex = number("flex", 0.02f)
    val wingDepth = number("thick", 0.12f)
    val tip = AircraftTip.valueOf(values["tip"]?.uppercase() ?: "NONE")
    val tipSize = number("tiph", 2.2f)

    // Tail.
    val finHeight = number("fh", 5.9f)
    val finRoot = number("fr", 6f)
    val finTip = number("ft", 2f)
    val finSweep = number("fs", 40f)
    /** Where the fin meets the body; by default its tip ends just short of the tail, which holds for every length of a family. */
    val finAt = number("fin", (length * number("fe", 0.985f) - tangent(finSweep) * finHeight - finTip) / length.coerceAtLeast(1f))
    /** Length and height of the fillet ahead of the fin. */
    val dorsal = list("dorsal")
    val fins = number("fins", 1f).toInt()
    /** Height of the tailplane on the fin: 0 on the body, 1 at the top of a T-tail. */
    val stabZ = number("sz", 0f)
    val stabSpan = number("ss", 12.4f)
    val stabRoot = number("sr", 3.8f)
    val stabTip = number("st", 1.4f)
    val stabSweep = number("ssw", 32f)
    val stabDihedral = number("sd", 6f)
    val stabAt = number("stab", (length * number("se", 0.975f) - tangent(stabSweep) * stabSpan * 0.42f - stabTip) / length.coerceAtLeast(1f))

    // Details.
    /** Heights of the window rows, as shares of half the body height; empty for a freighter. */
    val windows = if ("win" in values) list("win") else floatArrayOf(0.12f)
    val windowSize = number("wsize", 0.34f)
    val windowPitch = number("wpitch", 0.53f)
    /** First and last window along the body; the upper decks of `win2` have their own. */
    val windowRange = list("wr").let { if (it.isEmpty()) floatArrayOf(0.13f, 0.80f) else it }
    val upperRange = list("wr2").let { if (it.isEmpty()) windowRange else it }
    val doors = list("doors").let { if (it.isEmpty()) floatArrayOf(0.105f, 0.83f) else it }
    val exits = list("exits")
    /** Cockpit glass in body heights: from, to, lower and upper edge, slant of the last edge, panes. */
    val glass = list("glass").let { if (it.isEmpty()) floatArrayOf(0.30f, 1.02f, 0.13f, 0.52f, 0.35f, 3f) else it }
    /** Dark surround of the cockpit glass, the mask of an A350. */
    val mask = values["mask"] == "1"
    val fixedGear = values["gear"] == "1"
    val strut = values["strut"] == "1"
    val pods = number("pods", 0f)
    /** Not an aircraft but its fin alone, for a flight whose type is not known. */
    val finOnly = values["only"] == "fin"

    val engines: List<AircraftEngine> = values["eng"].orEmpty().split(';').filter(String::isNotBlank).map { text ->
        val f = text.split(',')
        val flags = f.getOrNull(6).orEmpty()
        AircraftEngine(
            AircraftMount.valueOf(f[0].uppercase()), f[1].toFloat(), f[2].toFloat(), f[3].toFloat(), f[4].toFloat(), f[5].toFloat(),
            blades = Regex("b(\\d)").find(flags)?.groupValues?.get(1)?.toInt() ?: 0, propeller = f.getOrNull(7)?.toFloat() ?: 0f,
            long = 'l' in flags, chevrons = 'c' in flags, flat = 'f' in flags,
        )
    }

    val propeller: Boolean get() = engines.any { it.blades > 0 }
    val halfSpan: Float get() = span / 2
    /** The position lights sit at the end of the wing proper, just inside of its tip device. */
    val lightFrom: Float get() = when (tip) {
        AircraftTip.NONE, AircraftTip.FENCE -> 0.975f
        AircraftTip.RAKED, AircraftTip.CURVED -> 0.905f
        AircraftTip.CANTED, AircraftTip.TWIN -> 0.975f - tipSize * 0.22f / halfSpan
        else -> 0.975f - tipSize * 0.30f / halfSpan
    }
    /** Longest side: what a frame has to hold. */
    val size: Float get() = maxOf(length, span)
    val finRootY: Float get() = length * finAt

    companion object {
        private fun tangent(degrees: Float) = kotlin.math.tan(degrees * kotlin.math.PI.toFloat() / 180)

        /** Rows are `id  base  family  key=value …`; a base must stand above the rows that use it. */
        fun parse(raw: String): Map<String, AircraftAirframe> {
            val values = LinkedHashMap<String, Pair<String, Map<String, String>>>()
            for (line in raw.lineSequence()) {
                if (line.isBlank() || line.startsWith("#")) continue
                val f = line.split('\t')
                require(f.size == 4 && f[0] !in values) { "Airframe row: $line" }
                val base = if (f[1].isEmpty()) emptyMap() else requireNotNull(values[f[1]]) { "Unknown base ${f[1]}" }.second
                val own = f[3].split(' ').filter(String::isNotEmpty).associate { it.substringBefore('=') to it.substringAfter('=') }
                val family = f[2].ifEmpty { requireNotNull(values[f[1]]).first }
                values[f[0]] = family to (base + own)
            }
            return values.mapValues { (id, row) -> AircraftAirframe(id, row.first, row.second) }
        }
    }
}
