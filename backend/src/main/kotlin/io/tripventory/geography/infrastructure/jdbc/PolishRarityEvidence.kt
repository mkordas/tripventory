package io.tripventory.geography.infrastructure.jdbc

import io.tripventory.shared.offline.airports.AirportRarityV2
import io.tripventory.shared.domain.PlaceRarity
import io.tripventory.shared.domain.PlaceRarityBasis
import io.tripventory.shared.domain.PlaceRarityInputs
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.offline.airports.AirportRarityExplanation
import io.tripventory.shared.offline.airports.AirportRarityInputs
import java.text.NumberFormat
import java.util.Locale

/** Localized explanations are derived from the same catalogue facts, never translated by parsing English prose. */
internal object PolishRarityEvidence {
    fun count(value: Long): String = NumberFormat.getIntegerInstance(Locale.forLanguageTag("pl-PL")).format(value)

    private fun tierName(tier: RarityTier): String = when (tier) {
        RarityTier.COMMON -> "popularna"
        RarityTier.UNCOMMON -> "nieczęsta"
        RarityTier.RARE -> "rzadka"
        RarityTier.EPIC -> "epicka"
        RarityTier.LEGENDARY -> "legendarna"
        RarityTier.MYTHIC -> "mityczna"
    }

    fun place(inputs: PlaceRarityInputs, basis: PlaceRarityBasis): String {
        if (basis == PlaceRarityBasis.CITED_VISITORS) {
            return "odwiedzający rocznie: ${count(requireNotNull(inputs.annualVisitors))} (źródło: ${inputs.visitorsSource.orEmpty().trim()})"
        }
        val reasons = buildList {
            inputs.countryRarity?.let {
                add(if (inputs.spansCountries) "miejsce w kilku krajach, najłatwiej dostępny ma rzadkość: ${tierName(it)}"
                    else "rzadkość kraju: ${tierName(it)}")
            }
            inputs.nearestHubKm?.takeIf { it.isFinite() && it >= 0 }?.let {
                add("około ${count(it.toLong())} km od najbliższego dużego lotniska")
            }
            if ((inputs.elevationMeters ?: Int.MIN_VALUE) > PlaceRarity.HIGH_ELEVATION_METERS) {
                add("wysokość powyżej ${count(PlaceRarity.HIGH_ELEVATION_METERS.toLong())} m")
            }
            if (inputs.isRoadlessIsland) add("wyspa bez dojazdu drogowego")
        }
        return reasons.joinToString("; ").ifEmpty { "znane dane o dostępności nie zwiększają rzadkości" }
    }

    fun airport(inputs: AirportRarityInputs, explanation: AirportRarityExplanation): String {
        val total = inputs.annualPassengers
        val boardings = inputs.annualEnplanements
        val passengers = when {
            total != null -> "pasażerowie rocznie: ${count(total)}"
            boardings != null -> "szacunek ${count(AirportRarityV2.estimatedPassengers(boardings))} pasażerów rocznie na podstawie ${count(boardings)} pasażerów odprawionych do odlotu (liczba niezweryfikowana)"
            else -> "brak danych o liczbie pasażerów"
        }
        return when (explanation) {
            AirportRarityExplanation.VAULTED_HISTORIC -> "zamknięte lotnisko komercyjne, które zachowuje historyczny poziom rzadkości"
            AirportRarityExplanation.HUB_CAPPED -> "$passengers; rzadkość ograniczona do poziomu Rzadka przez duże lotnisko w promieniu 150 km"
            AirportRarityExplanation.ESTIMATED_HUB_CAPPED -> "$passengers; rzadkość ograniczona do poziomu Rzadka przez duże lotnisko w promieniu 150 km"
            AirportRarityExplanation.EXTREMITY_PROMOTED -> "$passengers; poziom podwyższony o jeden ze względu na wyjątkowe warunki fizyczne"
            AirportRarityExplanation.ESTIMATED_EXTREMITY_PROMOTED -> "$passengers; poziom podwyższony o jeden ze względu na wyjątkowe warunki fizyczne"
            AirportRarityExplanation.HUB_CAPPED_EXTREMITY_PROMOTED -> "$passengers; poziom ograniczony przez duże lotnisko w promieniu 150 km, następnie podwyższony o jeden ze względu na wyjątkowe warunki fizyczne"
            AirportRarityExplanation.ESTIMATED_HUB_CAPPED_EXTREMITY_PROMOTED -> "$passengers; poziom ograniczony przez duże lotnisko w promieniu 150 km, następnie podwyższony o jeden ze względu na wyjątkowe warunki fizyczne"
            else -> passengers
        }
    }
}
