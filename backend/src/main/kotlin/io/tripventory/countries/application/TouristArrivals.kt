package io.tripventory.countries.application

import io.tripventory.shared.resources.Utf8Properties

/**
 * Estimated international tourist arrivals per year of every catalogue country, from `catalogue/tourist-arrivals.properties`.
 * Rounded editorial estimates used to rank countries by rarity; they are not official statistics and never influence counting.
 */
internal object TouristArrivals {
    private const val RESOURCE = "catalogue/tourist-arrivals.properties"

    private val estimates: Map<String, Long> by lazy {
        val stream = checkNotNull(TouristArrivals::class.java.classLoader.getResourceAsStream(RESOURCE)) { "Missing $RESOURCE" }
        Utf8Properties.parseStrict(String(stream.use { it.readBytes() }, Charsets.UTF_8))
            .mapValues { (key, value) -> requireNotNull(value.trim().toLongOrNull()?.takeIf { it >= 0 }) { "Bad arrivals for $key: $value" } }
    }

    /**
     * The estimate for a country: the curated map key first (so Saba or England get their own figure even if they carry their
     * parent's ISO code), then the ISO alpha-2 code; null when none is known.
     */
    fun of(isoAlpha2: String?, mapKey: String?): Long? =
        mapKey?.let { estimates[it.uppercase()] } ?: isoAlpha2?.let { estimates[it.uppercase()] }

    fun keys(): Set<String> = estimates.keys
}
