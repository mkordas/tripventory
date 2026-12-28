package io.tripventory.compose.fingerprint

import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextFingerprint
import io.tripventory.compose.countNounForm
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.shared.api.TravelFingerprintCountryDto
import io.tripventory.shared.api.TravelFingerprintDto
import kotlinx.datetime.LocalDate

/** One ring with the facts that belong to it. */
internal class FingerprintCountry(val facts: TravelFingerprintCountryDto, val name: String, val key: String) {
    /** The earliest possible first day, by which the server orders. */
    val day: LocalDate? = facts.firstFrom?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
}

/** A finished artwork and everything the screens say about it. Building it takes a while, so it happens off the frame. */
internal class TravelFingerprint(val source: TravelFingerprintDto, val layout: FingerprintLayout, val countries: List<FingerprintCountry>) {
    val size: Int get() = countries.size
    val continents: Int = source.countries.mapNotNull { it.continent }.distinct().size
    val undated: Int = countries.count { it.day == null }
    val evenClock = FingerprintClock.even(size)
    /** Null when the records hold too few dates to say how much time passed between two countries. */
    val calendarClock: FingerprintClock? = if (countries.mapNotNull { it.day }.distinct().size < 2) null
        else FingerprintClock.calendar(countries.map { it.day?.toEpochDays()?.toInt() })

    /** Rings at which a continent begins. A single continent is no milestone. */
    val continentStarts: Map<Int, String> = buildMap {
        val seen = hashSetOf<String>()
        countries.forEachIndexed { index, country -> country.facts.continent?.let { if (seen.add(it)) put(index, it) } }
    }.takeIf { it.size > 1 }.orEmpty()

    /** Countries known at the end of each year that added one, oldest first. */
    val years: List<Pair<Int, Int>> = countries.withIndex().mapNotNull { (i, c) -> c.day?.let { it.year to i + 1 } }
        .groupBy({ it.first }, { it.second }).map { (year, counts) -> year to counts.max() }.sortedBy { it.first }

    fun indexOf(entityId: String): Int = countries.indexOfFirst { it.facts.geoEntityId == entityId }

    private var prepared: Pair<FingerprintNews, FingerprintPerformance?>? = null

    /** Made once for the same news. The host asks first, off the frame, because the former piece may have to be laid again. */
    fun performance(news: FingerprintNews): FingerprintPerformance? {
        prepared?.let { (known, performance) -> if (known == news) return performance }
        val newcomers = news.countryIds.map(::indexOf).filter { it >= 0 }.distinct().sorted()
        return (if (newcomers.isEmpty()) null else FingerprintPerformance(FingerprintJoin(layout, newcomers.toIntArray()))).also { prepared = news to it }
    }

    companion object {
        /** The key that finds the outline; a country without any still gets its own ring. */
        fun outlineKey(country: TravelFingerprintCountryDto): String =
            (country.mapKey ?: country.isoAlpha3 ?: country.geoEntityId).uppercase()

        fun of(source: TravelFingerprintDto, rings: Map<String, List<WorldMapRing>>, strings: UiStrings): TravelFingerprint {
            val names = TerritoryNames.allFor(strings.language)
            val countries = source.countries.map { country ->
                val key = outlineKey(country)
                FingerprintCountry(country, names[key] ?: country.name, key)
            }
            val layout = FingerprintLayout.of(countries.map { country ->
                rings[country.key]?.let { FingerprintGeometry.outline(country.key, it) } ?: FingerprintGeometry.placeholder(country.key)
            })
            return TravelFingerprint(source, layout, countries)
        }
    }
}

internal fun UiStrings.fingerprintCountries(count: Int): String =
    text(UiTextFingerprint.COUNTRIES + countNounForm(language.code, count.toLong()), count)

internal fun UiStrings.fingerprintContinents(count: Int): String =
    text(UiTextFingerprint.CONTINENTS + countNounForm(language.code, count.toLong()), count)

/** "133 countries · 6 continents"; a continent is left out when none is known. */
internal fun UiStrings.fingerprintSummary(countries: Int, continents: Int): String =
    if (continents > 0) "${fingerprintCountries(countries)} · ${fingerprintContinents(continents)}" else fingerprintCountries(countries)

internal fun UiStrings.fingerprintSpoken(countries: Int, continents: Int): String =
    text(UiTextFingerprint.SPOKEN, fingerprintCountries(countries), fingerprintContinents(continents))

/** The first visit as the records know it: a day, a span, or not at all. */
internal fun UiStrings.fingerprintFirstVisit(country: TravelFingerprintCountryDto): String {
    val from = country.firstFrom
    val until = country.firstUntil
    return when {
        from == null || until == null -> text(UiTextFingerprint.FIRST_UNKNOWN)
        from == until -> text(UiTextFingerprint.FIRST, date(from))
        else -> text(UiTextFingerprint.FIRST_RANGE, date(from), date(until))
    }
}
