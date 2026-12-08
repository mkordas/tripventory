package io.tripventory.countries.application

import io.tripventory.shared.resources.Utf8Properties

/**
 * Estimated international *leisure* tourist arrivals per year of every catalogue country: the overnight arrivals in
 * `catalogue/tourist-arrivals.properties` times the leisure share in `catalogue/tourist-leisure-share.properties`, so people
 * visiting family, travelling for work, on pilgrimage or crossing the border for the day do not count (this is a travel app).
 * Rounded editorial estimates used to rank countries by rarity; they are not official statistics and never influence counting.
 */
internal object TouristArrivals {
    private const val RESOURCE = "catalogue/tourist-arrivals.properties"

    private const val SHARE_RESOURCE = "catalogue/tourist-leisure-share.properties"
    private const val DEFAULT_SHARE_KEY = "DEFAULT"

    private fun load(resource: String): Map<String, String> {
        val stream = checkNotNull(TouristArrivals::class.java.classLoader.getResourceAsStream(resource)) { "Missing $resource" }
        return Utf8Properties.parseStrict(String(stream.use { it.readBytes() }, Charsets.UTF_8))
    }

    private val arrivals: Map<String, Long> by lazy {
        load(RESOURCE).mapValues { (key, value) -> requireNotNull(value.trim().toLongOrNull()?.takeIf { it >= 0 }) { "Bad arrivals for $key: $value" } }
    }

    /** Leisure share in percent by key; [DEFAULT_SHARE_KEY] applies to countries without a line of their own. */
    private val shares: Map<String, Int> by lazy {
        load(SHARE_RESOURCE).mapValues { (key, value) -> requireNotNull(value.trim().toIntOrNull()?.takeIf { it in 0..100 }) { "Bad leisure share for $key: $value" } }
    }

    private val estimates: Map<String, Long> by lazy {
        val default = checkNotNull(shares[DEFAULT_SHARE_KEY]) { "Missing $DEFAULT_SHARE_KEY in $SHARE_RESOURCE" }
        arrivals.mapValues { (key, total) -> total * (shares[key] ?: default) / 100 }
    }

    /**
     * The estimate for a country: the curated map key first (so Saba or England get their own figure even if they carry their
     * parent's ISO code), then the ISO alpha-2 code; null when none is known.
     */
    fun of(isoAlpha2: String?, mapKey: String?): Long? =
        mapKey?.let { estimates[it.uppercase()] } ?: isoAlpha2?.let { estimates[it.uppercase()] }

    fun keys(): Set<String> = arrivals.keys

    /** Keys of the leisure-share file other than the default, to check each one names a country. */
    fun shareKeys(): Set<String> = shares.keys - DEFAULT_SHARE_KEY
}
