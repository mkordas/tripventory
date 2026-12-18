package io.tripventory.shared.journey

/** A local download label. Only an explicitly supplied trip title can enter the filename. */
fun gpxDownloadName(customTitle: String?): String {
    val stem = buildString {
        var separator = false
        for (char in customTitle.orEmpty()) {
            if (char.isLetterOrDigit()) {
                if (separator && isNotEmpty()) append('-')
                if (length >= 48) break
                append(char)
                if (length >= 48) break
                separator = false
            } else {
                separator = true
            }
        }
    }.trimEnd('-')
    return "tripventory-${stem.ifEmpty { "route" }}.gpx"
}
