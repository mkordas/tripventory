package io.tripventory.compose.aircraft

/** Parts of an airframe. A livery paints by part, so every triangle knows its own. */
internal object AircraftPart {
    const val BODY = 0
    const val WING = 1
    const val FIN = 2
    const val STAB = 3
    const val COWL = 4
    const val CORE = 5
    const val LIP = 6
    const val FAN = 7
    const val TIP = 8
    const val BLADE = 9
    const val DARK = 10
    const val PYLON = 11
    const val STRUT = 12
    const val MASK = 31
    /** Set for the left side, seen from the cockpit. */
    const val LEFT = 32
}

/**
 * Indexed triangles of one airframe at one level of detail. Immutable and shared by every livery and every view of it.
 * A vertex is position, normal, three part coordinates and baked occlusion, see [STRIDE]. x is right, y runs from the nose to the tail and z is up.
 */
internal class AircraftMesh(
    val airframe: AircraftAirframe, val detail: Int,
    val vertices: FloatArray, val indices: ShortArray, val parts: ByteArray,
    /** Hubs of the propellers as x, y, z and radius; vertices of their blades start at [bladeStart] and are [bladeVertices] for each hub. */
    val hubs: FloatArray, val bladeStart: Int, val bladeVertices: Int,
    /** Where the fin leaves the body. The tail frame of a livery starts here. */
    val finRootZ: Float,
) {
    val vertexCount: Int get() = vertices.size / STRIDE
    val triangleCount: Int get() = parts.size
    val bytes: Int get() = vertices.size * 4 + indices.size * 2 + parts.size + hubs.size * 4

    companion object {
        const val STRIDE = 10
        /** Most triangles an airframe may have at each level of [aircraftDetail]. Freighters with four propellers and many wheels need them; half of all airframes stay below 500, 2 000 and 6 000. */
        val BUDGET = intArrayOf(1_300, 3_000, 7_000, 15_000)
    }
}

/** The level of detail for an aircraft that is [px] physical pixels long on the screen. */
internal fun aircraftDetail(px: Float): Int = when {
    px < 70f -> 0
    px < 260f -> 1
    px < 700f -> 2
    else -> 3
}
