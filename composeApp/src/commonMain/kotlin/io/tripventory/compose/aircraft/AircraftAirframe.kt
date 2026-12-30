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
 * Parametric definition of one airframe, in metres and degrees. Everything the mesh builder needs, and nothing it can work out by itself.
 *
 * Three laws keep the rows of `airframes.tsv` short:
 * - **Inheritance.** A row lists only what differs from its base.
 * - **Stretch.** A longer or shorter variant names the sections put in ahead of and behind the wing, `plug=4.27,2.67`; one number is halved.
 *   Wing, doors, windows, exits and rear engines then move as they do in the factory, see [stretched].
 * - **Proportion.** Chords follow from the published wing area `s`, tails from the span and the kind of tail, engines from their diameter.
 *   A row names a proportion only where the real aircraft departs from the law.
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
    /** How sharply the crown breaks at the foot of the windscreen: the crew of a small aircraft sits behind a step, a large nose is nearly smooth. */
    val brow: Float
    val cone = number("cone", 3.2f)
    val coneRise = number("rise", 0.52f)
    val coneEnd = number("end", 0.10f)
    /**
     * The outline of a body measured on the drawings of its maker; empty for a body that follows the general curves. Lengths in body heights:
     * foot of the windscreen, its height as a share of half the body, power of the crown behind it, length of the curve of the keel, length and power
     * of the nose seen from above; then the powers of the crown and the keel of the tail cone, and its power and end seen from above.
     */
    val lines = list("lines").also { require(it.isEmpty() || it.size == 10) { "lines of $id" } }
    /** Extra crown: height, width of the crown as a share of the body, start and end along the body, length of the ramps. */
    val hump = list("hump")
    val fairing = number("fair", 0.10f)

    // Wing.
    val wingAt = number("wing", 0.33f)
    val wingZ = number("wz", -0.55f)
    val kinkAt = number("ka", 0.38f)
    private val kinkShare = number("ck", 0.64f)
    private val tipShare = number("ct", 0.24f)
    /** Where the wing leaves the body. */
    val wingRoot = width * 0.30f
    /** The chord that gives a wing of one kink the published area `s`; its part inside the body is a rectangle. */
    val rootChord = run {
        val kink = kinkAt * span / 2
        number("s", 0f) / (2 * wingRoot + (kink - wingRoot) * (1 + kinkShare) + (span / 2 - kink) * (kinkShare + tipShare)).coerceAtLeast(1f)
    }
    val kinkChord = rootChord * kinkShare
    val tipChord = rootChord * tipShare
    val sweep = number("sweep", 27f)
    /** Sweep of the outer wing when it differs, as on Concorde. */
    val outerSweep = number("sweep2", sweep)
    val dihedral = number("dih", 5.5f)
    /** A short straight wing, or one that hangs from the roof, stays flat; a straight wing is also thicker. */
    val flex = number("flex", if (sweep < 10f || wingZ > 0.4f) 0f else 0.02f)
    val wingDepth = number("thick", if (sweep < 10f) 0.16f else 0.12f)
    val tip = AircraftTip.valueOf(values["tip"]?.uppercase() ?: "NONE")
    val tipSize = number("tiph", 2.2f)

    // Tail.
    /** Height of the tailplane on the fin: 0 on the body, 1 at the top of a T-tail. */
    val stabZ = number("sz", 0f)
    /** A tailplane on top wants a broad fin of nearly even chord. */
    val highTail = stabZ > 0.9f
    val finHeight = number("fh", 5.9f)
    val finRoot = finHeight * number("fr", if (highTail) 1.10f else 0.93f)
    val finTip = finRoot * number("ft", if (highTail) 0.70f else 0.36f)
    val finSweep = number("fs", sweep + if (highTail) 17f else 12f)
    /** Where the fin meets the body; by default its tip ends just short of the tail, which holds for every length of a family. */
    val finAt = number("fin", (length * number("fe", if (highTail) 1f else 0.985f) - tangent(finSweep) * finHeight - finTip) / length.coerceAtLeast(1f))
    /** Length and height of the fillet ahead of the fin, and its power: 1 is a straight edge, more a hollow one. */
    val dorsal = list("dorsal")
    val fins = number("fins", 1f).toInt()
    val stabSpan = number("ss", span * if (highTail) 0.34f else 0.37f)
    val stabRoot = stabSpan * number("sr", if (highTail) 0.29f else 0.31f)
    val stabTip = stabRoot * number("st", if (highTail) 0.50f else 0.38f)
    val stabSweep = number("ssw", sweep + 4)
    val stabDihedral = number("sd", 6f)
    val stabAt = number("stab", (length * number("se", 0.975f) - tangent(stabSweep) * stabSpan * 0.42f - stabTip) / length.coerceAtLeast(1f))

    // Details.
    /** Heights of the window rows, as shares of half the body height; empty for a freighter. */
    val windows = if ("win" in values) list("win") else floatArrayOf(0.14f)
    val windowSize = number("wsize", 0.34f)
    val windowPitch = number("wpitch", 0.53f)
    /** First and last window along the body; the upper decks of `win2` have their own. */
    val windowRange = list("wr").let { if (it.isEmpty()) WINDOWS else it }
    val upperRange = list("wr2").let { if (it.isEmpty()) windowRange else it }
    val doors = list("doors").let { if (it.isEmpty()) DOORS else it }
    /** Half height and half width of a door: that of an airliner, unless the body is too low for one. */
    val doorTall = minOf(0.92f, height * 0.36f)
    val doorWide = doorTall * 0.5f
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

    /**
     * `mount,at,diameter,flags,propeller,length,drop,ahead` with the last values left out where the law for the mount holds. Flags: `l` long cowl,
     * `c` chevrons, `f` flat below, `b4` four blades. The length is a multiple of the diameter. `at` may name several places, `.38/.66`.
     */
    val engines: List<AircraftEngine> = values["eng"].orEmpty().split(';').filter(String::isNotBlank).flatMap { text ->
        val f = text.split(',')
        fun own(i: Int, law: Float) = f.getOrNull(i)?.toFloatOrNull() ?: law
        val mount = AircraftMount.valueOf(f[0].uppercase())
        val flags = f.getOrNull(3).orEmpty()
        val blades = flags.substringAfter('b', "0").take(1).toInt()
        val long = 'l' in flags
        val high = wingZ > 0.4f
        val diameter = f[2].toFloat()
        val (length, drop, ahead) = when {
            mount == AircraftMount.NOSE -> Triple(1.5f, 0f, 0f)
            blades > 0 -> if (high) Triple(4f, 0.30f, 0.56f) else Triple(4f, 0.02f, 0.68f)
            mount == AircraftMount.REAR -> if (long) Triple(3.4f, 0.30f, 0.10f) else Triple(2.4f, 0.40f, 0.11f)
            mount == AircraftMount.DUCT -> Triple(4.5f, 0.42f, 0f)
            long -> Triple(2.9f, 0.74f, 0.78f)
            else -> Triple(2.05f, 0.66f, 0.77f)
        }
        f[1].split('/').map { at ->
            AircraftEngine(mount, at.toFloat(), diameter, diameter * own(5, length), own(6, drop), own(7, ahead),
                blades = blades, propeller = own(4, 0f), long = long, chevrons = 'c' in flags, flat = 'f' in flags)
        }
    }

    /** Fairings of flap tracks below one wing. Aircraft with straight wings hide theirs. */
    val tracks = number("tracks", if (sweep < 14f || sweep > 60f) 0f else if (width > 5f) 4f else 3f).toInt()

    init {
        brow = if (hump.isEmpty() && glass[2] < 0.9f) number("brow", ((4.6f - height) / 2.8f).coerceIn(0.35f, 1f)) else 0f
    }

    /** An airliner with jets and no nozzle in its tail has the outlet of its auxiliary power unit there. */
    val outlet = height > 2.5f && engines.isNotEmpty() && engines.none { it.blades > 0 || it.mount == AircraftMount.DUCT }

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
        private val DOORS = floatArrayOf(0.105f, 0.83f)
        private val WINDOWS = floatArrayOf(0.13f, 0.80f)

        private fun tangent(degrees: Float) = kotlin.math.tan(degrees * kotlin.math.PI.toFloat() / 180)

        /** Rows are `id  base  family  key=value …`; a base must stand above the rows that use it. */
        fun parse(raw: String): Map<String, AircraftAirframe> {
            val values = LinkedHashMap<String, Pair<String, Map<String, String>>>()
            for (line in raw.lineSequence()) {
                if (line.isBlank() || line.startsWith("#")) continue
                val f = line.split('\t')
                require(f.size == 4 && f[0] !in values) { "Airframe row: $line" }
                var base = if (f[1].isEmpty()) emptyMap() else requireNotNull(values[f[1]]) { "Unknown base ${f[1]}" }.second
                val own = f[3].split(' ').filter(String::isNotEmpty).associate { it.substringBefore('=') to it.substringAfter('=') }
                own["plug"]?.let { base = stretched(base, it) }
                val family = f[2].ifEmpty { requireNotNull(values[f[1]]).first }
                values[f[0]] = family to (base + own)
            }
            return values.mapValues { (id, row) -> AircraftAirframe(id, row.first, row.second) }
        }

        /**
         * The values of [base] after sections were put into its body, or taken out of it. A station keeps its distance to the nose ahead of the first cut,
         * moves with the wing between the cuts, and keeps its distance to the tail behind the second one. Nose, wing, tail and engines stay the same parts.
         */
        private fun stretched(base: Map<String, String>, plug: String): Map<String, String> {
            val frame = AircraftAirframe("", "", base)
            val both = plug.split(',').map(String::toFloat)
            val fore = if (both.size == 1) both[0] / 2 else both[0]
            val aft = if (both.size == 1) fore else both[1]
            val old = frame.length
            val new = old + fore + aft
            val wing = old * frame.wingAt
            fun moved(share: Float): Float {
                val y = share * old
                return (y + (if (y > wing * 0.5f) fore else 0f) + (if (y > wing + frame.rootChord * 1.2f) aft else 0f)) / new
            }
            fun moved(shares: FloatArray) = shares.joinToString(",") { moved(it).toString() }
            val result = base + mapOf("len" to new.toString(), "wing" to ((wing + fore) / new).toString(), "doors" to moved(frame.doors), "wr" to moved(frame.windowRange),
                "exits" to moved(frame.exits), "eng" to base["eng"].orEmpty().split(';').joinToString(";") { text ->
                    val f = text.split(',')
                    if (f[0] == "rear" || f[0] == "duct" || f[0] == "fin") "${f[0]},${moved(f[1].toFloat())}${text.substringAfter(',').substringAfter(',').let { ",$it" }}" else text
                })
            return if ("wr2" in base) result + ("wr2" to moved(frame.upperRange)) else result
        }
    }
}
