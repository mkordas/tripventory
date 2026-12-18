package io.tripventory.shared.explore

import io.tripventory.shared.api.PlaceSnapshotDto
import io.tripventory.shared.domain.RarityTier

/** Legacy snapshots remain searchable, but cannot supply a complete map edition. */
class ExploreCatalogue private constructor(val version: String, val places: List<ExplorePlace>) {
    val index = ExploreIndex(places)

    companion object {
        /** A complete edition has every official reference exactly once, with its exact category. */
        fun hasCompleteEdition(snapshot: PlaceSnapshotDto): Boolean {
            val edition = snapshot.exploreEdition ?: return false
            if (edition.unescoKindsByRef.isEmpty() || edition.activeAttractionCount <= 0) return false
            if (edition.unescoKindsByRef.values.any { raw -> UnescoKind.entries.none { it.name == raw } }) return false
            val active = snapshot.places.filter {
                it.entityType == "ATTRACTION" && it.lifecycleStatus == "ACTIVE" && it.explore?.cataloguePublished != false
            }
            if (active.size != edition.activeAttractionCount || active.map { it.geoEntityId }.toSet().size != active.size) return false
            val attractionRows = snapshot.places.filter { it.entityType == "ATTRACTION" }
            if (attractionRows.map { it.geoEntityId }.toSet().size != attractionRows.size) return false
            val byId = attractionRows.associateBy { it.geoEntityId }
            for ((code, ids) in edition.curatedIdsBySet) {
                if (ids.isEmpty() || ids.toSet().size != ids.size) return false
                if (ids.any { id -> byId[id]?.let { code in it.worldSetCodes } != true }) return false
            }
            val actual = mutableMapOf<String, String>()
            for (row in active) {
                val meta = row.explore ?: return false
                if (meta.aliasConflict) return false
                val ref = meta.unescoRef
                if (ref != null && ref in edition.unescoKindsByRef) {
                    if ("WORLD_UNESCO" !in row.worldSetCodes) return false
                    val kind = meta.unescoKind ?: return false
                    if (actual.put(ref, kind) != null) return false
                } else if (meta.unescoKind != null) return false
            }
            return actual == edition.unescoKindsByRef
        }

        fun from(
            snapshot: PlaceSnapshotDto,
            locale: String,
            expectedVersion: String = snapshot.version,
            profileVersion: String? = null
        ): ExploreCatalogue? {
            if (snapshot.version != expectedVersion || !hasCompleteEdition(snapshot)) return null
            val language = locale.substringBefore('-').substringBefore('_').lowercase()
            val ids = mutableSetOf<String>()
            val places = snapshot.places.mapNotNull { row ->
                if (row.entityType != "ATTRACTION" || row.lifecycleStatus != "ACTIVE" || row.explore?.cataloguePublished == false) return@mapNotNull null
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
                    continentCodes = meta.continentCodes,
                    setCodes = row.worldSetCodes,
                    artKey = meta.artKey,
                    componentCount = meta.componentCount,
                    componentPoints = meta.componentPoints.map { GeoPoint(it.lat, it.lon) },
                    autoVisit = mode,
                    publishedScore = meta.publishedScore
                )
            }
            return ExploreCatalogue(snapshot.version, places)
        }
    }
}
