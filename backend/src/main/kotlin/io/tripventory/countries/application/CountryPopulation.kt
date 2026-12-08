package io.tripventory.countries.application

import io.tripventory.shared.resources.Utf8Properties

/**
 * Estimated population of every catalogue country, from `catalogue/country-population.properties`. Rounded editorial figures for
 * display on the country card; they are not official statistics and never influence counting.
 */
internal object CountryPopulation {
    private const val RESOURCE = "catalogue/country-population.properties"

    private val figures: Map<String, Long> by lazy {
        val stream = checkNotNull(CountryPopulation::class.java.classLoader.getResourceAsStream(RESOURCE)) { "Missing $RESOURCE" }
        Utf8Properties.parseStrict(String(stream.use { it.readBytes() }, Charsets.UTF_8))
            .mapValues { (key, value) -> requireNotNull(value.trim().toLongOrNull()?.takeIf { it >= 0 }) { "Bad population for $key: $value" } }
    }

    /** The figure for a country: the curated map key first, then the ISO alpha-2 code; null when none is known. */
    fun of(isoAlpha2: String?, mapKey: String?): Long? =
        mapKey?.let { figures[it.uppercase()] } ?: isoAlpha2?.let { figures[it.uppercase()] }

    fun keys(): Set<String> = figures.keys
}
