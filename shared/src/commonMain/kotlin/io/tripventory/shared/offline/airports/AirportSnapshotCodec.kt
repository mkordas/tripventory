package io.tripventory.shared.offline.airports

import io.tripventory.shared.api.AirportSnapshotDto
import io.tripventory.shared.api.AirportSnapshotEntryDto

/**
 * Compact, deterministic text form of the airport snapshot used for local storage (a few hundred KB for ~9k airports).
 *
 * Line 1: `TVAP2<TAB>version<TAB>count`; then one tab-separated line per airport. `\N` is null, `\\`, `\t`, `\n` and `\r`
 * escape the separators inside text. TVAP1 copies (10 columns, no passenger figures) are still readable. [decode] is strict and returns null for anything malformed, so a damaged copy is never half-used.
 */
object AirportSnapshotCodec {
    private const val MAGIC = "TVAP2"
    private const val LEGACY_MAGIC = "TVAP1"
    private const val FIELDS = 12
    private const val LEGACY_FIELDS = 10

    fun encode(snapshot: AirportSnapshotDto): String = buildString {
        append(MAGIC).append('\t').append(escape(snapshot.version)).append('\t').append(snapshot.airports.size).append('\n')
        snapshot.airports.forEach { a ->
            listOf(
                a.geoEntityId, a.iataCode, a.icaoCode, a.name, a.cityName, a.countryName,
                a.latitude?.toString(), a.longitude?.toString(), a.timeZoneId, a.lifecycleStatus,
                a.annualPassengers?.toString(), a.passengersYear?.toString()
            ).joinTo(this, "\t") { it?.let(::escape) ?: NULL }
            append('\n')
        }
    }

    fun decode(text: String): AirportSnapshotDto? {
        val lines = text.split('\n')
        if (lines.isEmpty()) return null
        val header = lines[0].split('\t')
        if (header.size != 3 || header[0] != MAGIC && header[0] != LEGACY_MAGIC) return null
        val fields = if (header[0] == MAGIC) FIELDS else LEGACY_FIELDS
        val version = unescape(header[1]) ?: return null
        val count = header[2].toIntOrNull()?.takeIf { it >= 0 } ?: return null
        val rows = lines.drop(1).let { if (it.lastOrNull() == "") it.dropLast(1) else it }
        if (rows.size != count) return null
        val airports = rows.map { decodeRow(it, fields) ?: return null }
        return AirportSnapshotDto(version, airports)
    }

    private fun decodeRow(line: String, fields: Int): AirportSnapshotEntryDto? {
        val raw = line.split('\t')
        if (raw.size != fields) return null
        val f = raw.map { if (it == NULL) null else (unescape(it) ?: return null) }
        val latitude = f[6]?.let { it.toDoubleOrNull() ?: return null }
        val longitude = f[7]?.let { it.toDoubleOrNull() ?: return null }
        return AirportSnapshotEntryDto(
            geoEntityId = f[0] ?: return null,
            iataCode = f[1] ?: return null,
            icaoCode = f[2],
            name = f[3] ?: return null,
            cityName = f[4],
            countryName = f[5],
            latitude = latitude,
            longitude = longitude,
            timeZoneId = f[8],
            lifecycleStatus = f[9] ?: return null,
            annualPassengers = f.getOrNull(10)?.let { it.toLongOrNull() ?: return null },
            passengersYear = f.getOrNull(11)?.let { it.toIntOrNull() ?: return null }
        )
    }

    private const val NULL = "\\N"

    private fun escape(value: String): String = buildString {
        value.forEach {
            when (it) {
                '\\' -> append("\\\\")
                '\t' -> append("\\t")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                else -> append(it)
            }
        }
    }

    private fun unescape(value: String): String? {
        if ('\\' !in value) return value
        val out = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c != '\\') {
                out.append(c); i++; continue
            }
            if (i + 1 >= value.length) return null
            when (value[i + 1]) {
                '\\' -> out.append('\\')
                't' -> out.append('\t')
                'n' -> out.append('\n')
                'r' -> out.append('\r')
                else -> return null
            }
            i += 2
        }
        return out.toString()
    }
}
