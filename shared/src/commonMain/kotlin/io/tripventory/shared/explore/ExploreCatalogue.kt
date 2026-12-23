package io.tripventory.shared.explore

import io.tripventory.shared.api.ExploreMetadata
import io.tripventory.shared.api.PlaceSnapshotDto
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.explore.autovisit.VisitModeResolver
import io.tripventory.shared.explore.autovisit.VisitPlaceFacts
import io.tripventory.shared.explore.autovisit.VisitProfile

/** Legacy snapshots remain searchable, but cannot supply a complete map edition. */
class ExploreCatalogue private constructor(
    val version: String,
    val places: List<ExplorePlace>,
    /** Reviewed profiles of places whose effective mode is not `OFF`, from the same snapshot (TV-819). */
    val visitProfiles: Map<String, VisitProfile> = emptyMap()
) {
    val index = ExploreIndex(places)

    /** Editorial subjects enrich discovery without changing the validated visit edition or its profiles. */
    fun withDiscoveryPlaces(places: List<ExplorePlace>): ExploreCatalogue =
        ExploreCatalogue(version, places, visitProfiles)

    /** Profile lookup for the on-device detector; absent means the place cannot be detected. */
    fun visitProfile(placeId: String): VisitProfile? = visitProfiles[placeId]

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
            val profiles = mutableMapOf<String, VisitProfile>()
            val places = snapshot.places.mapNotNull { row ->
                if (row.entityType != "ATTRACTION" || row.lifecycleStatus != "ACTIVE" || row.explore?.cataloguePublished == false) return@mapNotNull null
                val meta = row.explore ?: return null
                if (meta.aliasConflict || !ids.add(row.geoEntityId)) return null
                val profile = meta.visitProfile
                val mode = if (profile == null) AutoVisitMode.OFF else
                    effectiveMode(row.geoEntityId, row.lifecycleStatus, row.categoryCode, meta, profileVersion, profile)
                if (mode != AutoVisitMode.OFF && profile != null) profiles[row.geoEntityId] = profile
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
                    publishedScore = meta.publishedScore,
                    experience = meta.experience
                )
            }
            return ExploreCatalogue(snapshot.version, places, profiles)
        }

        /**
         * Enforce both the server maximum and local qualification. Missing, stale or invalid profiles are `OFF`.
         */
        private fun effectiveMode(
            id: String,
            lifecycle: String,
            category: String?,
            meta: ExploreMetadata,
            profileVersion: String?,
            profile: VisitProfile
        ): AutoVisitMode {
            val server = AutoVisitMode.entries.firstOrNull { it.name == meta.autoVisit } ?: return AutoVisitMode.OFF
            if (server == AutoVisitMode.OFF || profileVersion.isNullOrBlank() || profileVersion != meta.profileVersion) return AutoVisitMode.OFF
            val facts = VisitPlaceFacts(id, lifecycle, category, meta.unescoKind, meta.countryIso3s.size, meta.componentCount)
            // The resolver already applies the server cap; use its result, never enum ordering.
            return VisitModeResolver.resolve(profile, facts, visitClass = null, classCap = server).mode
        }
    }
}
