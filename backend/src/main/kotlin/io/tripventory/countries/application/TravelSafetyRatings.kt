package io.tripventory.countries.application

import io.tripventory.shared.resources.Utf8Properties

/**
 * The travel safety tier (1 SAFE HAVEN to 7 NO-GO ZONE) of explicitly rated catalogue countries, from `catalogue/travel-safety.properties`.
 * An editorial snapshot of public government advisories: not live data, not official advice, display only.
 */
internal object TravelSafetyRatings {
    private const val RESOURCE = "catalogue/travel-safety.properties"

    private val levels: Map<String, Int> by lazy {
        val stream = checkNotNull(TravelSafetyRatings::class.java.classLoader.getResourceAsStream(RESOURCE)) { "Missing $RESOURCE" }
        Utf8Properties.parseStrict(String(stream.use { it.readBytes() }, Charsets.UTF_8))
            .mapValues { (key, value) -> requireNotNull(value.trim().toIntOrNull()?.takeIf { it in 1..7 }) { "Bad safety level for $key: $value" } }
    }

    /** The tier for a country: the curated map key first, then the ISO alpha-2 code for ordinary ISO countries; otherwise unknown. */
    fun of(isoAlpha2: String?, mapKey: String?): Int? =
        mapKey?.let { levels[it.uppercase()] } ?: isoAlpha2?.let { levels[it.uppercase()] }

    fun keys(): Set<String> = levels.keys
}
