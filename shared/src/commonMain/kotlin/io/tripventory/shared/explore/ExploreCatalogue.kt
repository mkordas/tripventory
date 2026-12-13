package io.tripventory.shared.explore

import io.tripventory.shared.api.PlaceSnapshotDto
import io.tripventory.shared.domain.RarityTier

/** Legacy snapshots remain searchable, but cannot supply a complete map edition. */
class ExploreCatalogue private constructor(val version: String, val places: List<ExplorePlace>) {
    val index = ExploreIndex(places)

    companion object {
        fun from(
            snapshot: PlaceSnapshotDto,
            locale: String,
            expectedVersion: String = snapshot.version,
            profileVersion: String? = null
        ): ExploreCatalogue? {
            if (snapshot.version != expectedVersion) return null
            val language = locale.substringBefore('-').substringBefore('_').lowercase()
            val ids = mutableSetOf<String>()
            val places = snapshot.places.mapNotNull { row ->
                if (row.entityType != "ATTRACTION" || row.lifecycleStatus != "ACTIVE") return@mapNotNull null
                val meta = row.explore ?: return null
                if (meta.aliasConflict || !ids.add(row.geoEntityId)) return null
                val mode = AutoVisitMode.entries.firstOrNull {
                    !profileVersion.isNullOrBlank() && profileVersion == meta.profileVersion && it.name == meta.autoVisit
                } ?: AutoVisitMode.OFF
                ExplorePlace(
                    id = row.geoEntityId,
                    name = meta.localizedNames[language]?.takeIf { it.isNotBlank() } ?: row.name,
                    lat = row.latitude,
                    lon = row.longitude,
                    categoryCode = row.categoryCode,
                    unescoKind = UnescoKind.entries.firstOrNull { it.name == meta.unescoKind },
                    rarity = RarityTier.entries.firstOrNull { it.name == row.rarityTier },
                    prominence = meta.prominence,
                    countryIso3 = meta.countryIso3s,
                    setCodes = row.worldSetCodes,
                    artKey = meta.artKey,
                    componentCount = meta.componentCount,
                    componentPoints = meta.componentPoints.map { GeoPoint(it.lat, it.lon) },
                    autoVisit = mode
                )
            }
            return ExploreCatalogue(snapshot.version, places)
        }
    }
}
