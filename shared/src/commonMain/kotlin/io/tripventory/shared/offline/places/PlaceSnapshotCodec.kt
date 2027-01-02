package io.tripventory.shared.offline.places

import io.tripventory.shared.api.ExploreMetadata
import io.tripventory.shared.api.ExploreEdition
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import io.tripventory.shared.api.PlaceSnapshotDto
import io.tripventory.shared.api.PlaceSnapshotEntryDto

/**
 * Compact, deterministic text form of the place snapshot for [io.tripventory.shared.offline.store.ChunkedLocalStore].
 *
 * Line 1: `TVPL4<TAB>version<TAB>count<TAB>edition JSON` (`\N` without one); then one tab-separated line per place
 * (16 columns, including optional Explore and localized-name JSON). TVPL1-3 predate the city names: they remain
 * readable offline, and [isCurrent] makes the next sync download a complete copy.
 * `\N` is null; `\\`, `\t`, `\n`, and `\r` escape separators inside text. [decode] is strict and returns null
 * for anything malformed so a damaged local copy is never half-used.
 */
object PlaceSnapshotCodec {
    private const val MAGIC = "TVPL4"
    private const val FIELD_COUNT = 16
    private const val NULL = "\\N"
    private val NAMES = MapSerializer(String.serializer(), String.serializer())
    private val LEGACY = setOf("TVPL3", "TVPL2", "TVPL1")
    private val ALLOWED_TYPES = setOf("TERRITORIAL_UNIT", "CITY", "ATTRACTION", "AIRPORT", "TRANSPORT_HUB")

    fun encode(snapshot: PlaceSnapshotDto): String = buildString {
        append(MAGIC).append('\t').append(escape(snapshot.version)).append('\t').append(snapshot.places.size)
        append('\t').append(snapshot.exploreEdition?.let { escape(Json.encodeToString(ExploreEdition.serializer(), it)) } ?: NULL)
        append('\n')
        snapshot.places.forEach { p ->
            listOf(
                p.geoEntityId,
                p.entityType,
                p.name,
                p.countryName,
                p.countryIso3,
                p.lifecycleStatus,
                p.latitude?.toString(),
                p.longitude?.toString(),
                p.categoryCode,
                p.rarityTier,
                p.withinCityBoundaryParentId,
                p.parentCountryIds.joinToString(","),
                p.worldSetCodes.joinToString(","),
                p.searchRank?.toString(),
                p.explore?.encoded(),
                p.localizedNames.takeIf { it.isNotEmpty() }?.let { Json.encodeToString(NAMES, it) }
            ).joinTo(this, "\t") { it?.let(::escape) ?: NULL }
            append('\n')
        }
    }

    /** False for a readable copy in an older format, which lacks fields the server already sends. */
    fun isCurrent(text: String): Boolean = text.startsWith("$MAGIC\t")

    fun decode(text: String): PlaceSnapshotDto? {
        val lines = text.split('\n')
        if (lines.isEmpty()) return null
        val header = lines[0].split('\t')
        val format = header[0]
        if (format != MAGIC && format !in LEGACY) return null
        val withEdition = format == MAGIC || format == "TVPL3"
        if (header.size != (if (withEdition) 4 else 3)) return null
        val columns = when (format) { MAGIC -> FIELD_COUNT; "TVPL1" -> 14; else -> 15 }
        val edition = if (withEdition && header[3] != NULL) {
            val json = unescape(header[3]) ?: return null
            try { Json.decodeFromString<ExploreEdition>(json) } catch (_: IllegalArgumentException) { return null }
        } else null
        val version = unescape(header[1]) ?: return null
        val count = header[2].toIntOrNull()?.takeIf { it >= 0 } ?: return null
        val rows = lines.drop(1).let { if (it.lastOrNull() == "") it.dropLast(1) else it }
        if (rows.size != count) return null
        val places = rows.map { decodeRow(it, columns) ?: return null }
        return PlaceSnapshotDto(version, places, edition)
    }

    private fun decodeRow(line: String, columns: Int): PlaceSnapshotEntryDto? {
        val raw = line.split('\t')
        if (raw.size != columns) return null
        val f = raw.map { if (it == NULL) null else (unescape(it) ?: return null) }
        val id = f[0]?.takeIf(String::isNotBlank) ?: return null
        val entityType = f[1]?.takeIf { it in ALLOWED_TYPES } ?: return null
        val name = f[2]?.takeIf(String::isNotBlank) ?: return null
        val lifecycleStatus = f[5]?.takeIf(String::isNotBlank) ?: return null
        val latitude = f[6]?.let { it.toDoubleOrNull()?.takeIf(Double::isFinite) ?: return null }
        val longitude = f[7]?.let { it.toDoubleOrNull()?.takeIf(Double::isFinite) ?: return null }
        val searchRank = f[13]?.let { it.toLongOrNull() ?: return null }
        return PlaceSnapshotEntryDto(
            geoEntityId = id,
            entityType = entityType,
            name = name,
            countryName = f[3],
            countryIso3 = f[4],
            lifecycleStatus = lifecycleStatus,
            latitude = latitude,
            longitude = longitude,
            categoryCode = f[8],
            rarityTier = f[9],
            withinCityBoundaryParentId = f[10],
            parentCountryIds = f[11]?.split(',')?.filter(String::isNotEmpty) ?: emptyList(),
            worldSetCodes = f[12]?.split(',')?.filter(String::isNotEmpty) ?: emptyList(),
            searchRank = searchRank,
            explore = f.getOrNull(14)?.let { json ->
                try { Json.decodeFromString<ExploreMetadata>(json) } catch (_: IllegalArgumentException) { return null }
            },
            localizedNames = f.getOrNull(15)?.let { json ->
                try { Json.decodeFromString(NAMES, json) } catch (_: IllegalArgumentException) { return null }
            }.orEmpty()
        )
    }

    private fun escape(value: String): String = buildString(value.length) {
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
                out.append(c)
                i++
                continue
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
