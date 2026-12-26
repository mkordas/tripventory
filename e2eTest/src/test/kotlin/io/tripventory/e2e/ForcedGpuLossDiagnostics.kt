package io.tripventory.e2e

/** Skia may try drawing on the deliberately lost context before its replacement frame.
 * Accept only complete, bounded shader dumps from the same local bundle during that interval.
 * No ordinary browser console policy is changed; arbitrary, malformed or later errors fail.
 */
internal object ForcedGpuLossDiagnostics {
    private val sourceLine = Regex("^\\s*(\\d+)\\t.*$")
    private const val MAX_BLOCKS = 8
    private const val MAX_LINES = 256

    data class Entry(val source: String, val text: String)

    fun onlyLostContextShaderDumps(entries: List<Entry>, bundleUrl: String): Boolean {
        if (entries.isEmpty()) return true
        if (entries.any { it.source != bundleUrl } || entries.size > MAX_BLOCKS * (MAX_LINES + 4)) return false
        var position = 0
        var blocks = 0
        while (position < entries.size) {
            if (++blocks > MAX_BLOCKS || entries.getOrNull(position++)?.text != "Shader compilation error" ||
                entries.getOrNull(position++)?.text != "------------------------") return false
            var line = 1
            while (position < entries.size && entries[position].text != "Errors:") {
                val match = sourceLine.matchEntire(entries[position].text) ?: return false
                if (line > MAX_LINES || match.groupValues[1].toIntOrNull() != line) return false
                if (line == 1 && entries[position].text.substringAfter('\t') != "#version 300 es") return false
                line++
                position++
            }
            if (line < 2 || entries.getOrNull(position++)?.text != "Errors:" ||
                entries.getOrNull(position++)?.text != "(unknown error)") return false
        }
        return true
    }
}
