package io.tripventory.shared.domain

/** Where a place or city tier came from; [CITED_VISITORS] is a published figure, [ACCESSIBILITY] a derived estimate (RV-03). */
enum class PlaceRarityBasis { CITED_VISITORS, ACCESSIBILITY }

/** A place tier plus the plain-language `because` provenance behind it (Tier B, never a stored fact). */
data class PlaceRarityResult(val tier: RarityTier, val basis: PlaceRarityBasis, val because: String)

/** The catalogue facts a rarity needs. Every field may be unknown; unknowns are never guessed (Tier E). */
data class PlaceRarityInputs(
    val annualVisitors: Long? = null,
    val visitorsSource: String? = null,
    val countryRarity: RarityTier? = null,
    val nearestHubKm: Double? = null,
    val elevationMeters: Int? = null,
    val isRoadlessIsland: Boolean = false,
    /** [countryRarity] is the lowest of several countries; only changes the wording of `because`. */
    val spansCountries: Boolean = false,
)

/**
 * Rarity of an attraction-like place (RV-03). A published, cited annual visitor count decides the tier;
 * a count without a source is ignored. Otherwise the Geographic Accessibility Tier is derived from the parent
 * country's leisure rarity, the distance to the nearest 1M-passenger airport, and altitude / roadless islands.
 * Derived tiers stop at [RarityTier.LEGENDARY]; only a cited count can make a place Mythic.
 */
object PlaceRarity {
    private val citedBands: List<Pair<Long, RarityTier>> = listOf(
        5_000L to RarityTier.MYTHIC,
        25_000L to RarityTier.LEGENDARY,
        100_000L to RarityTier.EPIC,
        500_000L to RarityTier.RARE,
        2_000_000L to RarityTier.UNCOMMON,
    )
    const val HIGH_ELEVATION_METERS = 3_000

    fun of(inputs: PlaceRarityInputs): PlaceRarityResult {
        val visitors = inputs.annualVisitors
        val source = inputs.visitorsSource?.trim().orEmpty()
        if (visitors != null && visitors >= 0 && source.isNotEmpty()) {
            val tier = citedBands.firstOrNull { visitors < it.first }?.second ?: RarityTier.COMMON
            return PlaceRarityResult(tier, PlaceRarityBasis.CITED_VISITORS, "${HumanCount.of(visitors)} visitors a year ($source)")
        }
        return accessibility(inputs)
    }

    private fun accessibility(inputs: PlaceRarityInputs): PlaceRarityResult {
        val reasons = mutableListOf<String>()
        val countryPoints = inputs.countryRarity?.let { (it.ordinal + 1) / 2 } ?: 0
        inputs.countryRarity?.let {
            val rated = it.name.lowercase()
            reasons += if (inputs.spansCountries) "it spans several countries, the most accessible rated $rated"
                else "it is in a country rated $rated"
        }
        val hubPoints = when (val km = inputs.nearestHubKm?.takeIf { it.isFinite() && it >= 0 }) {
            null -> 0
            else -> when {
                km < 50 -> 0
                km < 150 -> 1
                km < 400 -> 2
                else -> 3
            }.also { reasons += "it is about ${km.toLong().grouped()} km from the nearest major airport" }
        }
        var extra = 0
        if ((inputs.elevationMeters ?: Int.MIN_VALUE) > HIGH_ELEVATION_METERS) {
            extra += 1; reasons += "it lies at high altitude (above ${HIGH_ELEVATION_METERS.toLong().grouped()} m)"
        }
        if (inputs.isRoadlessIsland) {
            extra += 1; reasons += "it is an island with no road access"
        }
        val index = (countryPoints + hubPoints + extra).coerceAtMost(RarityTier.LEGENDARY.ordinal)
        val hasAccessibilityData = inputs.countryRarity != null ||
            inputs.nearestHubKm?.let { it.isFinite() && it >= 0 } == true ||
            inputs.elevationMeters != null || inputs.isRoadlessIsland
        val because = when {
            reasons.isNotEmpty() -> reasons.joinNatural()
            hasAccessibilityData -> "known accessibility data does not increase rarity"
            else -> "no visitor figure or accessibility data"
        }
        return PlaceRarityResult(RarityTier.entries[index], PlaceRarityBasis.ACCESSIBILITY, because)
    }
}

/** "a", "a and b", "a, b and c". */
private fun List<String>.joinNatural(): String = when (size) {
    0, 1 -> joinToString("")
    else -> dropLast(1).joinToString(", ") + " and " + last()
}

/** 3000 -> "3,000". */
private fun Long.grouped(): String = toString().reversed().chunked(3).joinToString(",").reversed()
