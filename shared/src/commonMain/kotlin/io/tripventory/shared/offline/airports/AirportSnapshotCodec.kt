package io.tripventory.shared.offline.airports

import io.tripventory.shared.api.AirportSnapshotDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.PublishedSightScore
import kotlinx.serialization.json.Json

/**
 * Compact, deterministic text form of the airport snapshot used for local storage (a few hundred KB for ~9k airports).
 *
 * Line 1: `TVAP5<TAB>version<TAB>count<TAB>scoreCoverage(1/0)`; then one tab-separated line per airport. `\N` is null, `\\`, `\t`, `\n` and `\r`
 * escape the separators inside text. TVAP4 (17 columns, no score), TVAP3 (16 columns, no elevation), TVAP2 (12 columns, no rarity v2) and TVAP1 (10 columns, no passenger figures) copies are still readable. TVAP4 appends `elevationMeters`, TVAP5 the published score as JSON. [decode] is strict and returns null for anything malformed, so a damaged copy is never half-used.
 */
object AirportSnapshotCodec {
    private const val MAGIC = "TVAP5"
    private const val TVAP4 = "TVAP4"
    private const val TVAP3 = "TVAP3"
    private const val TVAP2 = "TVAP2"
    private const val TVAP1 = "TVAP1"
    private val FIELD_COUNTS = mapOf(MAGIC to 18, TVAP4 to 17, TVAP3 to 16, TVAP2 to 12, TVAP1 to 10)

    fun encode(snapshot: AirportSnapshotDto): String = buildString {
        append(MAGIC).append('\t').append(escape(snapshot.version)).append('\t').append(snapshot.airports.size)
            .append('\t').append(if (snapshot.publishedScoresAvailable) '1' else '0').append('\n')
        snapshot.airports.forEach { a ->
            listOf(
                a.geoEntityId, a.iataCode, a.icaoCode, a.name, a.cityName, a.countryName,
                a.latitude?.toString(), a.longitude?.toString(), a.timeZoneId, a.lifecycleStatus,
                a.annualPassengers?.toString(), a.passengersYear?.toString(),
                a.rarityTier, if (a.isVaulted) "1" else "0", a.aviationTraits.joinToString(","), a.rarityExplanation,
                a.elevationMeters?.toString(),
                a.score?.let { Json.encodeToString(PublishedSightScore.serializer(), it) }
            ).joinTo(this, "\t") { it?.let(::escape) ?: NULL }
            append('\n')
        }
    }

    /** False for a readable older copy, which lacks columns this client stores. */
    fun isCurrentFormat(text: String): Boolean {
        val header = text.substringBefore('\n').split('\t')
        return header.size == 4 && header[0] == MAGIC && header[3] in setOf("0", "1")
    }

    fun decode(text: String): AirportSnapshotDto? {
        val lines = text.split('\n')
        if (lines.isEmpty()) return null
        val header = lines[0].split('\t')
        if (header.size < 3 || header[0] !in FIELD_COUNTS) return null
        // Legacy copies, including the first unmarked TVAP5 preview, cannot assert a missing score.
        val publishedScoresAvailable = when {
            header.size == 3 -> false
            header.size == 4 && header[0] == MAGIC -> when (header[3]) {
                "1" -> true
                "0" -> false
                else -> return null
            }
            else -> return null
        }
        val fields = FIELD_COUNTS.getValue(header[0])
        val version = unescape(header[1]) ?: return null
        val count = header[2].toIntOrNull()?.takeIf { it >= 0 } ?: return null
        val rows = lines.drop(1).let { if (it.lastOrNull() == "") it.dropLast(1) else it }
        if (rows.size != count) return null
        val airports = rows.map { decodeRow(it, fields) ?: return null }
        return AirportSnapshotDto(version, airports, publishedScoresAvailable)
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
            passengersYear = f.getOrNull(11)?.let { it.toIntOrNull() ?: return null },
            rarityTier = f.getOrNull(12),
            isVaulted = when (f.getOrNull(13)) { null, "0" -> false; "1" -> true; else -> return null },
            aviationTraits = f.getOrNull(14)?.split(',')?.filter { it.isNotEmpty() } ?: emptyList(),
            rarityExplanation = f.getOrNull(15),
            elevationMeters = f.getOrNull(16)?.let { it.toIntOrNull() ?: return null },
            score = f.getOrNull(17)?.let { decodeScore(it) ?: return null }
        )
    }

    private fun decodeScore(value: String): PublishedSightScore? =
        // Serialization and the DTO's own `require` checks both report an IllegalArgumentException.
        try {
            Json.decodeFromString(PublishedSightScore.serializer(), value)
        } catch (_: IllegalArgumentException) {
            null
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
