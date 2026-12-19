package io.tripventory.compose

/**
 * Links that hand one exact point to a map app. Tripventory does no routing or navigation of its own (out of scope): the
 * point is only passed on, and the map app the user picks does the rest.
 */
object MapLinks {
    /** Google Maps pin at the exact point; the web target and the fallback where no map app is installed. */
    fun googleMapsUrl(latitude: Double, longitude: Double): String =
        "https://www.google.com/maps/search/?api=1&query=${coordinate(latitude)},${coordinate(longitude)}"

    /**
     * Google Maps computes its own driving route; do not pretend it is a recorded track.
     * Limit to three intermediate stops, supported by Maps URLs on mobile browsers.
     */
    fun googleDrivingDirectionsUrl(stops: List<Pair<Double, Double>>): String? {
        if (stops.size !in 2..5 || stops.any { (latitude, longitude) ->
                !latitude.isFinite() || !longitude.isFinite() || latitude !in -90.0..90.0 || longitude !in -180.0..180.0
            }
        ) return null
        val coordinates = stops.map { (latitude, longitude) -> "${coordinate(latitude)},${coordinate(longitude)}" }
        if (coordinates.distinct().size < 2) return null
        return buildString {
            append("https://www.google.com/maps/dir/?api=1&travelmode=driving&origin=")
            append(percentEncode(coordinates.first()))
            append("&destination=").append(percentEncode(coordinates.last()))
            if (coordinates.size > 2) {
                append("&waypoints=").append(percentEncode(coordinates.subList(1, coordinates.lastIndex).joinToString("|")))
            }
        }
    }

    /** Apple Maps pin at the exact point, with a label (iOS). */
    fun appleMapsUrl(latitude: Double, longitude: Double, label: String): String =
        "https://maps.apple.com/?ll=${coordinate(latitude)},${coordinate(longitude)}&q=${percentEncode(label)}"

    /** `geo:` URI at the exact point, with a label (Android shows its map app chooser for it). */
    fun geoUri(latitude: Double, longitude: Double, label: String): String =
        "geo:${coordinate(latitude)},${coordinate(longitude)}?q=${coordinate(latitude)},${coordinate(longitude)}(${percentEncode(label)})"

    /** Decimal degrees with at most [decimals] places (6 is about 10 cm), always a dot, never scientific notation. */
    internal fun coordinate(value: Double, decimals: Int = 6): String {
        var scale = 1L
        repeat(decimals) { scale *= 10 }
        val scaled = kotlin.math.round(kotlin.math.abs(value) * scale).toLong()
        val whole = scaled / scale
        val fraction = (scaled % scale).toString().padStart(decimals, '0').trimEnd('0')
        val sign = if (value < 0 && scaled != 0L) "-" else ""
        return sign + whole + if (fraction.isEmpty()) "" else ".$fraction"
    }

    internal fun percentEncode(text: String): String = buildString {
        for (byte in text.encodeToByteArray()) {
            val c = byte.toInt() and 0xFF
            val unreserved = c in 'A'.code..'Z'.code || c in 'a'.code..'z'.code || c in '0'.code..'9'.code || c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code
            if (unreserved) append(c.toChar()) else append('%').append(HEX[c shr 4]).append(HEX[c and 0xF])
        }
    }

    private const val HEX = "0123456789ABCDEF"
}
