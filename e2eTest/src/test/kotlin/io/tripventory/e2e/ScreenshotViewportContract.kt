package io.tripventory.e2e

internal data class ScreenshotViewport(val width: Int, val height: Int, val scale: Int) {
    fun requireMatches(view: String, actualWidth: Int?, actualHeight: Int?, actualScale: Double?) {
        check(actualWidth == width && actualHeight == height && actualScale == scale.toDouble()) {
            "Screenshot $view requires CSS ${width}x$height@$scale; observed ${actualWidth}x$actualHeight@$actualScale"
        }
    }
}

private val viewportEntry = Regex("([a-z0-9][a-z0-9-]*):([1-9][0-9]{0,3})x([1-9][0-9]{0,3})@([1-9])")
private val supportedViewports = setOf(
    ScreenshotViewport(390, 844, 1),
    ScreenshotViewport(360, 800, 1),
    ScreenshotViewport(1440, 1000, 1),
    ScreenshotViewport(390, 844, 3),
)

internal fun parseScreenshotViewportContract(raw: String): Map<String, ScreenshotViewport> {
    if (raw.isEmpty()) return emptyMap()
    val tokens = raw.split(',')
    return buildMap {
        for (token in tokens) {
            val match = requireNotNull(viewportEntry.matchEntire(token)) { "Malformed screenshot viewport contract" }
            val (view, width, height, scale) = match.destructured
            val expected = ScreenshotViewport(width.toInt(), height.toInt(), scale.toInt())
            require(expected in supportedViewports && view !in this) { "Unsupported or duplicate screenshot viewport" }
            put(view, expected)
        }
    }
}

// The contract is immutable for this JVM invocation, even for large galleries.
internal val requestedScreenshotViewports: Map<String, ScreenshotViewport>? by lazy {
    System.getenv("TRIPVENTORY_SCREENSHOT_VIEWPORTS")?.let(::parseScreenshotViewportContract)
}
