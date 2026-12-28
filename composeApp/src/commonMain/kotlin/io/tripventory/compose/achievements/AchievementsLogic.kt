package io.tripventory.compose.achievements

import io.tripventory.compose.UiTextAchievements
import io.tripventory.shared.api.AchievementFamilyDto
import io.tripventory.shared.api.AchievementTierDto
import io.tripventory.shared.domain.RarityTier

/** Collection domains shown in the Rarity Vault. */
internal enum class VaultDomain(val labelKey: String) {
    COUNTRIES(UiTextAchievements.DOMAIN_COUNTRIES),
    AIRPORTS(UiTextAchievements.DOMAIN_AIRPORTS),
    LANDMARKS(UiTextAchievements.DOMAIN_LANDMARKS),
    CAPITALS(UiTextAchievements.DOMAIN_CAPITALS),
    AIRCRAFT(UiTextAchievements.DOMAIN_AIRCRAFT),
    FLIGHTS(UiTextAchievements.DOMAIN_FLIGHTS),
    AIRLINES(UiTextAchievements.DOMAIN_AIRLINES)
}

/** One trophy: a tier of one Achievement family. */
internal data class Trophy(val family: AchievementFamilyDto, val tier: AchievementTierDto) {
    val key: String get() = AchievementsLogic.unlockKey(family.familyId, tier.tier)
}

/** A Vault highlight: the best unlocked tier of a family, or a family holding the `VAULTED` mark. */
internal data class TrophyFamilyGroup(val primary: Trophy, val others: List<Trophy>)

internal data class VaultEntry(val family: AchievementFamilyDto, val tier: RarityTier, val vaulted: Boolean)

internal enum class CabinetProgress(val labelKey: String) {
    ALL(UiTextAchievements.FILTER_ALL),
    EARNED("achievements.filter_earned"),
    IN_PROGRESS("achievements.filter_in_progress"),
}

/** Pure read-time derivations over `GET /api/v1/achievements`; nothing here is stored (`RV-01`). */
internal object AchievementsLogic {
    private const val VAULTED_FAMILY = "vaulted_time_traveller"
    /** `Epic..Mythic` unlocks raise a toast and qualify for the Vault. */
    private val HIGHLIGHT_FROM = RarityTier.EPIC

    private val domainByFamily = mapOf(
        "un193" to VaultDomain.COUNTRIES, "iso249" to VaultDomain.COUNTRIES, "extended_atlas" to VaultDomain.COUNTRIES,
        "border_crosser" to VaultDomain.COUNTRIES, "polar_hemispheres" to VaultDomain.COUNTRIES,
        "airport_rarity" to VaultDomain.AIRPORTS, "vaulted_time_traveller" to VaultDomain.AIRPORTS, "mega_hubs" to VaultDomain.AIRPORTS,
        "extreme_approaches" to VaultDomain.AIRPORTS, "remote_islands" to VaultDomain.AIRPORTS,
        "unesco" to VaultDomain.LANDMARKS, "world_icons" to VaultDomain.LANDMARKS, "islands_nature" to VaultDomain.LANDMARKS,
        "high_altitude" to VaultDomain.LANDMARKS, "equatorial_belt" to VaultDomain.LANDMARKS,
        "capitals" to VaultDomain.CAPITALS, "top_cities" to VaultDomain.CAPITALS,
        "fleet_collector" to VaultDomain.AIRCRAFT,
        "flight_timeline" to VaultDomain.FLIGHTS,
        "airport_atlas" to VaultDomain.AIRPORTS,
        "route_odyssey" to VaultDomain.FLIGHTS,
        "airline_passport" to VaultDomain.AIRLINES,
        "carrier_world" to VaultDomain.AIRLINES,
        "carrier_heritage" to VaultDomain.AIRLINES,
        "carrier_choices" to VaultDomain.AIRLINES,
        "aircraft_diversity" to VaultDomain.AIRCRAFT,
        "aircraft_lineages" to VaultDomain.AIRCRAFT,
        "aircraft_makers" to VaultDomain.AIRCRAFT,
        "propeller_heritage" to VaultDomain.AIRCRAFT,
        "classic_aircraft" to VaultDomain.AIRCRAFT,
        "flight_calendar" to VaultDomain.FLIGHTS,
        "flight_years" to VaultDomain.FLIGHTS,
        "continent_af" to VaultDomain.COUNTRIES,
        "continent_as" to VaultDomain.COUNTRIES,
        "continent_eu" to VaultDomain.COUNTRIES,
        "continent_na" to VaultDomain.COUNTRIES,
        "continent_sa" to VaultDomain.COUNTRIES,
        "continent_oc" to VaultDomain.COUNTRIES,
        "airport_completion_pl" to VaultDomain.AIRPORTS,
        "airport_completion_nl" to VaultDomain.AIRPORTS,
        "metro_explorer" to VaultDomain.AIRPORTS,
        "flight_distance" to VaultDomain.FLIGHTS,
        "year_of_discovery" to VaultDomain.COUNTRIES,
        "continental_weave" to VaultDomain.FLIGHTS,
        "domestic_window" to VaultDomain.FLIGHTS,
        "parallel_paths" to VaultDomain.FLIGHTS,
        "thread_of_years" to VaultDomain.COUNTRIES,
        "decades_of_discovery" to VaultDomain.COUNTRIES,
        "country_portrait" to VaultDomain.COUNTRIES,
        "beyond_the_capital" to VaultDomain.COUNTRIES,
        "four_chapters" to VaultDomain.LANDMARKS,
        "local_lens" to VaultDomain.LANDMARKS,
        "many_doors" to VaultDomain.COUNTRIES,
        "islands_by_sea" to VaultDomain.LANDMARKS,
        "sky_secrets" to VaultDomain.LANDMARKS,
        "waymarked_world" to VaultDomain.LANDMARKS,
        "roads_with_a_name" to VaultDomain.LANDMARKS,
        "gateway_constellation" to VaultDomain.AIRPORTS,
        "cabin_under_50" to VaultDomain.AIRCRAFT,
        "cabin_under_100" to VaultDomain.AIRCRAFT,
        "cabin_under_25" to VaultDomain.AIRCRAFT,
        "cabin_under_15" to VaultDomain.AIRCRAFT,
        "first_airbus" to VaultDomain.AIRCRAFT,
        "first_boeing" to VaultDomain.AIRCRAFT,
        "first_embraer" to VaultDomain.AIRCRAFT,
        "first_dhc" to VaultDomain.AIRCRAFT,
        "first_atr" to VaultDomain.AIRCRAFT,
        "first_bombardier" to VaultDomain.AIRCRAFT,
        "first_mcdonnell_douglas" to VaultDomain.AIRCRAFT,
        "first_cessna" to VaultDomain.AIRCRAFT,
        "first_fokker" to VaultDomain.AIRCRAFT,
        "first_saab" to VaultDomain.AIRCRAFT,
        "first_beechcraft" to VaultDomain.AIRCRAFT,
        "first_bae_systems" to VaultDomain.AIRCRAFT,
        "cabin_under_5" to VaultDomain.AIRCRAFT,
    )

    fun unlockKey(familyId: String, tier: RarityTier): String = "$familyId:${tier.name}"

    /** Unknown families fall back to Landmarks so a new catalogue family still shows up. */
    fun domainOf(familyId: String): VaultDomain = domainByFamily[familyId] ?: VaultDomain.LANDMARKS

    /** Highlights per domain: families whose highest unlocked tier is `Epic` or better, plus any unlocked `VAULTED` family. Unresolved families are skipped (unknown, not zero). */
    fun vault(families: List<AchievementFamilyDto>): Map<VaultDomain, List<VaultEntry>> =
        families.filter { it.resolved }.mapNotNull { family ->
            val best = family.tiers.filter { it.unlocked }.maxByOrNull { it.tier.ordinal }?.tier ?: return@mapNotNull null
            val vaulted = family.familyId == VAULTED_FAMILY
            if (vaulted || best >= HIGHLIGHT_FROM) VaultEntry(family, best, vaulted) else null
        }.groupBy { domainOf(it.family.familyId) }
            .mapValues { (_, entries) -> entries.sortedByDescending { it.tier.ordinal } }

    /** Every tier of every resolved family, highest tier first; [filter] keeps one tier. */
    fun cabinet(families: List<AchievementFamilyDto>, filter: RarityTier?, progress: CabinetProgress = CabinetProgress.ALL): List<Trophy> =
        families.filter { it.resolved }
            .flatMap { family -> family.tiers.map { Trophy(family, it) } }
            .filter { filter == null || it.tier.tier == filter }
            .filter {
                when (progress) {
                    CabinetProgress.ALL -> true
                    CabinetProgress.EARNED -> it.tier.unlocked
                    CabinetProgress.IN_PROGRESS -> !it.tier.unlocked && (it.family.collected ?: 0) > 0
                }
            }
            .sortedWith(compareByDescending<Trophy> { it.tier.unlocked }.thenByDescending { it.tier.tier.ordinal })

    /** Keep every filtered tier reachable; display the highest earned tier or the next unearned milestone first, sorted closest-to-unlock. */
    fun cabinetGroups(trophies: List<Trophy>): List<TrophyFamilyGroup> = trophies
        .groupBy { it.family.familyId }
        .values.map { tiers ->
            val primary = tiers.filter { it.tier.unlocked }.maxByOrNull { it.tier.tier.ordinal }
                ?: tiers.minWithOrNull(compareBy<Trophy> { it.tier.threshold }.thenBy { it.tier.tier.ordinal })!!
            TrophyFamilyGroup(primary, tiers.filterNot { it.key == primary.key }.sortedBy { it.tier.tier.ordinal })
        }
        .sortedWith(
            compareByDescending<TrophyFamilyGroup> { it.primary.tier.unlocked }
                .thenByDescending { group ->
                    if (group.primary.tier.unlocked) group.primary.tier.tier.ordinal.toDouble()
                    else {
                        val collected = group.primary.family.collected ?: 0
                        val threshold = group.primary.tier.threshold
                        if (threshold > 0) (collected.toDouble() / threshold).coerceIn(0.0, 1.0) else 0.0
                    }
                }
                .thenBy { it.primary.tier.threshold }
                .thenBy { it.primary.family.familyId }
        )

    fun untrackedCount(families: List<AchievementFamilyDto>): Int = families.count { !it.resolved }

    private fun trackedKey(familyId: String) = "tracked:$familyId"

    /** The baseline to remember: every unlocked tier plus a marker per tracked family, so a family that starts being tracked later is not announced retroactively. */
    fun unlockedKeys(families: List<AchievementFamilyDto>): Set<String> =
        families.filter { it.resolved }.flatMap { f ->
            f.tiers.filter { it.unlocked }.map { unlockKey(f.familyId, it.tier) } + trackedKey(f.familyId)
        }.toSet()

    /**
     * `Epic..Mythic` trophies unlocked since [seen]. A null [seen] (first ever load) announces nothing:
     * it only seeds the baseline so existing history does not flood the user with toasts.
     */
    fun newHighUnlocks(seen: Set<String>?, families: List<AchievementFamilyDto>): List<Trophy> {
        if (seen == null) return emptyList()
        return families.filter { it.resolved && trackedKey(it.familyId) in seen }.flatMap { f -> f.tiers.map { Trophy(f, it) } }
            .filter { it.tier.unlocked && it.tier.tier >= HIGHLIGHT_FROM && it.key !in seen }
            .sortedByDescending { it.tier.tier.ordinal }
    }
}
