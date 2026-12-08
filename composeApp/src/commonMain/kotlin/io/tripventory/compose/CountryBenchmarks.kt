package io.tripventory.compose

import androidx.compose.runtime.staticCompositionLocalOf
import io.tripventory.shared.api.CountryItemDto

/**
 * How every catalogue country compares on population and yearly visitors, so a fact bar can say "more than X% of countries"
 * instead of an arbitrary log scale. Built once from the country list and provided to the cards and popups of the Overview.
 */
internal class CountryBenchmarks(populations: List<Long>, visitors: List<Long>) {
    private val sortedPopulations = populations.sorted()
    private val sortedVisitors = visitors.sorted()

    /** Share of countries (0 to 1) with a smaller population; countries with the same figure count half. */
    fun populationShare(value: Long?): Float? = share(sortedPopulations, value)

    fun visitorShare(value: Long?): Float? = share(sortedVisitors, value)

    private fun share(sorted: List<Long>, value: Long?): Float? {
        if (value == null || sorted.size < 2) return null
        val below = sorted.count { it < value }
        val equal = sorted.count { it == value }
        return ((below + equal / 2.0) / sorted.size).toFloat().coerceIn(0f, 1f)
    }

    companion object {
        fun of(countries: List<CountryItemDto>): CountryBenchmarks {
            val unique = countries.distinctBy { it.geoEntityId }
            return CountryBenchmarks(unique.mapNotNull { it.population }, unique.mapNotNull { it.annualVisitors })
        }
    }
}

internal val LocalCountryBenchmarks = staticCompositionLocalOf<CountryBenchmarks?> { null }
