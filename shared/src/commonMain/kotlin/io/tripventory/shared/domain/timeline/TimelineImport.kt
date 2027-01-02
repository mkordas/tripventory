package io.tripventory.shared.domain.timeline

import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** One visit that could go into the account. Days are local days, or null when the file does not tell the zone. */
data class TimelineImportVisit(
    val id: String, val chapter: String, val country: String, val place: TimelinePlace?, val firstDay: Int?, val lastDay: Int?, val month: Int?, val stays: List<String>,
) {
    /** The same visit in another export keeps this name. */
    val key: String get() = "${place?.id ?: country}@${firstDay ?: month ?: "-"}"
}

/**
 * What may be offered for the account. It starts from the corrected facts and not from the film: hiding something in the film
 * or choosing a shorter film changes nothing here. Flights are never made up, and home, work and weekly places stay out.
 */
object TimelineImport {
    /** More would not fit one review of the existing importer. */
    const val MOST = 800

    fun visits(history: TimelineHistory, atlas: TimelineAtlas, edits: TimelineEdits, from: Int?, to: Int?): List<TimelineImportVisit> {
        val facts = TimelineFacts(history, atlas, TimelineEdits(from = from, to = to, answers = edits.answers, splits = edits.splits, joins = edits.joins))
        val byStay = facts.claims.filter { it.evidence == TimelineEvidence.STRONG && it.kind != TimelinePlaceKind.ISLAND }.flatMap { c -> c.stays.map { it.id to c.place } }.groupBy({ it.first }, { it.second })
        // The user-authorized review is separate from public film redaction.
        val proven = facts.allCountries.filter { it.evidence == TimelineEvidence.STRONG }.mapTo(hashSetOf()) { it.key }
        return facts.chapters.flatMap { chapter ->
            val rows = chapter.stays.filter { it.evidence == TimelineEvidence.STRONG && facts.countryKey(it) in proven }
            val placed = rows.flatMap { s -> byStay[s.id].orEmpty().map { it to s } }.groupBy({ it.first }, { it.second })
            val covered = placed.values.flatten().mapNotNullTo(hashSetOf()) { facts.countryKey(it) }
            // A country without a known place inside is offered as the country itself.
            val lands = rows.filter { facts.countryKey(it) !in covered }.groupBy { facts.countryKey(it)!! }
            (placed.flatMap { (place, stays) -> runs(stays).map { visit(chapter, facts.countryKey(it.first())!!, place, it) } } + lands.flatMap { (key, stays) -> runs(stays).map { visit(chapter, key, null, it) } })
        }.sortedWith(compareBy({ it.firstDay ?: Int.MAX_VALUE }, { it.id }))
    }

    /** Stays on the same or the next day are one visit. */
    private fun runs(stays: List<TimelineStay>): List<List<TimelineStay>> {
        val out = mutableListOf<MutableList<TimelineStay>>()
        stays.sortedBy { it.start.epoch }.forEach { s ->
            val last = out.lastOrNull()?.last()
            if (last != null && s.start.epoch - last.end.epoch < 36 * TimelineMoment.HOUR) out.last() += s else out += mutableListOf(s)
        }
        return out
    }

    private fun visit(chapter: TimelineChapter, country: String, place: TimelinePlace?, stays: List<TimelineStay>) =
        TimelineImportVisit("${place?.id ?: country}:${stays.first().id}", chapter.id, country, place, stays.first().start.day, stays.maxBy { it.end.epoch }.end.day, stays.first().month, stays.map { it.id })

    /** Rides that look like a flight without being one on record. They are counted for the person and never saved. */
    fun possibleFlights(history: TimelineHistory, from: Int?, to: Int?): Int = history.legs.count { l ->
        val m = l.start.month ?: TimelineMoment.monthAt(l.start.epoch)
        l.mode == TimelineMode.FLIGHT && (from == null || m >= from) && (to == null || m <= to)
    }

    /**
     * A file of Tripventory's own exchange format with only the chosen visits: name, country, days and the identity of the
     * catalogue. No position of the person, no identifier of Google and no name of the file is in it.
     */
    fun exchange(visits: List<TimelineImportVisit>, name: (String) -> String, country: (String) -> String, title: (List<TimelineImportVisit>) -> String, identities: Boolean = true): String = buildJsonObject {
        put("format", "tripventory"); put("schemaVersion", "1.1")
        putJsonArray("journeys") {
            visits.groupBy { it.chapter }.entries.forEachIndexed { j, (_, rows) ->
                addJsonObject {
                    put("id", "timeline-$j"); put("title", title(rows))
                    span(rows.mapNotNull { it.firstDay }.minOrNull(), rows.mapNotNull { it.lastDay }.maxOrNull())?.let { put("time", it) }
                    putJsonArray("visits") {
                        rows.forEachIndexed { i, v ->
                            addJsonObject {
                                put("id", "timeline-$j-$i")
                                putJsonObject("place") { place(v, name, country, identities) }
                                span(v.firstDay, v.lastDay)?.let { put("time", it) }
                            }
                        }
                    }
                }
            }
        }
    }.toString()

    private fun JsonObjectBuilder.place(v: TimelineImportVisit, name: (String) -> String, country: (String) -> String, identities: Boolean) {
        val p = v.place
        put("name", if (p == null) country(v.country) else name(p.id))
        if (v.country.length in 2..3 && v.country.all { it in 'A'..'Z' }) put("countryCode", v.country)
        put("type", when (p?.kind) { null -> "TERRITORIAL_UNIT"; TimelinePlaceKind.CITY -> "CITY"; else -> "ATTRACTION" })
        if (p == null || !identities) return
        when (p.id.first()) {
            'g' -> putJsonObject("externalIds") { put("geonames", p.id.drop(1)) }
            'u' -> putJsonObject("externalIds") { put("unesco_whc", p.id.drop(1)) }
            's' -> put("catalogueId", "curated:${p.id.drop(1)}")
            else -> Unit
        }
    }

    private fun span(first: Int?, last: Int?): JsonObject? {
        if (first == null) return null
        val end = last?.takeIf { it >= first } ?: first
        return buildJsonObject {
            put("precision", JsonPrimitive(if (end == first) "EXACT_DAY" else "DATE_RANGE"))
            put("semantics", "DURATION")
            put("startsOn", LocalDate.fromEpochDays(first).toString()); put("endsOn", LocalDate.fromEpochDays(end).toString())
        }
    }
}
