package io.tripventory.shared.offline.airports

import io.tripventory.shared.domain.RarityTier

/** Physical or operational facts about an airport that make it more remarkable to visit than its traffic suggests. */
enum class AviationTrait(val promotesTier: Boolean) {
    HIGH_ELEVATION(true),
    SHORT_RUNWAY(true),
    UNUSUAL_SURFACE(true),

    /** Notable approach (steep, mountain, curved...). Shown to the user but never changes the tier. */
    SPECIAL_APPROACH(false)
}

/** Why an airport got its tier (or none); stable codes so every client explains the result the same way, in its own language. */
enum class AirportRarityExplanation {
    /** Scheduled service is explicitly absent: a general-aviation field is not a collectible commercial airport. */
    NOT_COMMERCIAL,
    NO_PASSENGER_FIGURE,
    CLOSED_NOT_VAULTED,
    VAULTED_HISTORIC,
    PASSENGER_BASE,
    /** Rarity from the 2 x enplanement heuristic: never a verified passenger count. */
    ESTIMATED_PASSENGER_BASE,
    /** Estimated passenger base plus the hub cap; the estimate is never hidden by the cap. */
    ESTIMATED_HUB_CAPPED,
    /** Estimated passenger base plus an extremity promotion. */
    ESTIMATED_EXTREMITY_PROMOTED,
    /** Estimated passenger base, hub cap, then extremity promotion. */
    ESTIMATED_HUB_CAPPED_EXTREMITY_PROMOTED,
    HUB_CAPPED,
    EXTREMITY_PROMOTED,
    HUB_CAPPED_EXTREMITY_PROMOTED,
    /** A reported zero is not missing data and must not earn a rarity tier. */
    ZERO_PASSENGERS
}

/** Everything AirportRarity v2 reads. `null` always means unknown, which never demotes or promotes an airport. */
data class AirportRarityInputs(
    val lifecycleStatus: String,
    /** Verified total passengers. Never a boarding count. */
    val annualPassengers: Long? = null,
    val scheduledService: Boolean? = null,
    val within150kmMajorHub: Boolean? = null,
    val elevationMeters: Int? = null,
    /** Length of the longest open runway, in metres; a low value means an extreme short-runway airport. */
    val shortestCommercialRunwayMeters: Int? = null,
    val unusualSurfaceCode: String? = null,
    val specialApproachCode: String? = null,
    val vaultedHistoricTier: RarityTier? = null,
    /** FAA-style boardings (enplanements). Used only as an explicit 2x estimate when no total passenger figure exists. */
    val annualEnplanements: Long? = null
)

/** [tier] is null when the airport has no rarity (not commercial, no figure, closed and not vaulted). */
data class AirportRarityAssessment(
    val tier: RarityTier?,
    val isVaulted: Boolean,
    val traits: Set<AviationTrait>,
    val explanationCode: AirportRarityExplanation,
    /** True when the passenger base is an estimate (2 x enplanements), never a verified total. */
    val passengerFigureEstimated: Boolean = false
)

/**
 * Explainable commercial-airport rarity (FP-01): Commercial Gate -> Passenger Base -> 150 km Hub Cap at RARE ->
 * +1 Extremity Promotion; a permanently closed commercial icon is VAULTED with its stored historic tier instead.
 * Pure and deterministic, so it can be derived on the server for the snapshot or on the device from the same inputs.
 *
 * Limit: the cap uses hub proximity only. The same-landmass exemption needs a landmass dataset the catalogue does not carry yet.
 */
object AirportRarityV2 {
    const val HIGH_ELEVATION_METERS = 2_400
    const val SHORT_RUNWAY_METERS = 1_000
    private val HUB_CAP = RarityTier.RARE

    /** Each boarding is one passenger's departure; arrivals roughly match it, so the estimate is 2 x enplanements. */
    const val ESTIMATED_PASSENGERS_PER_ENPLANEMENT = 2L

    fun estimatedPassengers(boardings: Long): Long = boardings * ESTIMATED_PASSENGERS_PER_ENPLANEMENT

    fun traitsOf(inputs: AirportRarityInputs): Set<AviationTrait> = buildSet {
        if (inputs.elevationMeters != null && inputs.elevationMeters >= HIGH_ELEVATION_METERS) add(AviationTrait.HIGH_ELEVATION)
        if (inputs.shortestCommercialRunwayMeters != null && inputs.shortestCommercialRunwayMeters <= SHORT_RUNWAY_METERS) add(AviationTrait.SHORT_RUNWAY)
        if (!inputs.unusualSurfaceCode.isNullOrBlank()) add(AviationTrait.UNUSUAL_SURFACE)
        if (!inputs.specialApproachCode.isNullOrBlank()) add(AviationTrait.SPECIAL_APPROACH)
    }

    fun assess(inputs: AirportRarityInputs): AirportRarityAssessment {
        val traits = traitsOf(inputs)
        if (inputs.lifecycleStatus != "ACTIVE") {
            val vault = inputs.vaultedHistoricTier
            return if (inputs.lifecycleStatus == "CLOSED" && vault != null) {
                AirportRarityAssessment(vault, true, traits, AirportRarityExplanation.VAULTED_HISTORIC)
            } else {
                AirportRarityAssessment(null, false, traits, AirportRarityExplanation.CLOSED_NOT_VAULTED)
            }
        }
        // A positive verified commercial enplanement count is itself evidence of commercial service, even when OurAirports
        // leaves scheduled_service=no. Without one (or with a zero count), an unscheduled field stays general aviation.
        val hasCommercialBoardings = (inputs.annualEnplanements ?: 0L) > 0L
        if (inputs.scheduledService == false && !hasCommercialBoardings) {
            return AirportRarityAssessment(null, false, traits, AirportRarityExplanation.NOT_COMMERCIAL)
        }
        // A verified total always wins. Otherwise an explicit estimate: total is about two passengers per boarding.
        val estimated = inputs.annualPassengers == null && inputs.annualEnplanements != null
        val passengers = inputs.annualPassengers ?: inputs.annualEnplanements?.let { estimatedPassengers(it) }
        if (passengers == 0L) {
            return AirportRarityAssessment(null, false, traits, AirportRarityExplanation.ZERO_PASSENGERS, estimated)
        }
        val base = AirportRarity.of(passengers)?.tier
            ?: return AirportRarityAssessment(null, false, traits, AirportRarityExplanation.NO_PASSENGER_FIGURE)

        val capped = inputs.within150kmMajorHub == true && base > HUB_CAP
        val afterCap = if (capped) HUB_CAP else base
        val promoted = traits.any { it.promotesTier } && afterCap != RarityTier.MYTHIC
        val tier = if (promoted) RarityTier.entries[afterCap.ordinal + 1] else afterCap
        val code = when {
            estimated && capped && promoted -> AirportRarityExplanation.ESTIMATED_HUB_CAPPED_EXTREMITY_PROMOTED
            estimated && capped -> AirportRarityExplanation.ESTIMATED_HUB_CAPPED
            estimated && promoted -> AirportRarityExplanation.ESTIMATED_EXTREMITY_PROMOTED
            estimated -> AirportRarityExplanation.ESTIMATED_PASSENGER_BASE
            capped && promoted -> AirportRarityExplanation.HUB_CAPPED_EXTREMITY_PROMOTED
            capped -> AirportRarityExplanation.HUB_CAPPED
            promoted -> AirportRarityExplanation.EXTREMITY_PROMOTED
            else -> AirportRarityExplanation.PASSENGER_BASE
        }
        return AirportRarityAssessment(tier, false, traits, code, estimated)
    }
}
