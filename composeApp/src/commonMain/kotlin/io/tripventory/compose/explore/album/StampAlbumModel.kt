package io.tripventory.compose.explore.album

import io.tripventory.shared.api.PrivacyScopeDto
import io.tripventory.shared.api.PrivacySettingsResponseDto
import io.tripventory.shared.api.PrivacyVisibilityDto
import io.tripventory.shared.explore.Counts
import io.tripventory.shared.explore.EvidencePrecision
import io.tripventory.shared.explore.ExploreCatalogue
import io.tripventory.shared.explore.ExploreFilter
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.ExploreQuery
import io.tripventory.shared.explore.ExploreSort
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.ExploreStatusFilter
import io.tripventory.shared.explore.InkState
import io.tripventory.shared.explore.PlaceEvidence

/** Browsing dimension of a Stamp Album page (`TV-828`). Never creates a new GeoEntity or region type. */
internal enum class AlbumScopeKind(val routeSegment: String) {
    SET("set"),
    CONTINENT("continent"),
    COUNTRY("country");

    companion object {
        fun fromSegment(segment: String?): AlbumScopeKind? = when (segment?.lowercase()) {
            "set" -> SET
            "continent" -> CONTINENT
            "country" -> COUNTRY
            else -> null
        }
    }
}

/** Identifies one Stamp Album page by its browsing dimension and canonical code. */
internal data class AlbumScope(
    val kind: AlbumScopeKind,
    val code: String,
) {
    val normalizedCode: String = code.trim().uppercase()

    /** Builds the exact [ExploreFilter] used by [io.tripventory.shared.explore.ExploreIndex] for this page. */
    fun toExploreFilter(
        queryText: String? = null,
        status: ExploreStatusFilter = ExploreStatusFilter.ALL,
    ): ExploreFilter = when (kind) {
        AlbumScopeKind.SET -> ExploreFilter(
            setCodes = setOf(normalizedCode),
            queryText = queryText,
            status = status,
        )
        AlbumScopeKind.CONTINENT -> ExploreFilter(
            continentCodes = setOf(normalizedCode),
            queryText = queryText,
            status = status,
        )
        AlbumScopeKind.COUNTRY -> ExploreFilter(
            countryIso3 = setOf(normalizedCode),
            queryText = queryText,
            status = status,
        )
    }
}

/** Visual presentation mode for an album page: Stamp Grid or TV-336-style List. */
internal enum class AlbumDisplayMode { ALBUM, LIST }

/**
 * Descriptive progress milestones for Collection Passport / Stamp Album pages (`TV-828`).
 * Purely descriptive — never awards points or TP.
 */
internal enum class AlbumMilestone(val percent: Int) {
    QUARTER(25),
    HALF(50),
    THREE_QUARTERS(75),
    ALMOST_COMPLETE(90),
    COMPLETE(100);

    companion object {
        /**
         * Highest reached descriptive milestone. `COMPLETE` (100%) requires `total > 0 && inked == total`
         * so near-complete pages never falsely claim 100% or a Gold Seal.
         */
        fun highestFor(inked: Int, total: Int): AlbumMilestone? {
            if (total <= 0 || inked <= 0) return null
            if (inked >= total) return COMPLETE
            val pct = albumProgressPercent(inked, total)
            return when {
                pct >= 90 -> ALMOST_COMPLETE
                pct >= 75 -> THREE_QUARTERS
                pct >= 50 -> HALF
                pct >= 25 -> QUARTER
                else -> null
            }
        }

        fun reachedFor(inked: Int, total: Int): Set<AlbumMilestone> {
            val highest = highestFor(inked, total) ?: return emptySet()
            return entries.filter { it.ordinal <= highest.ordinal }.toSet()
        }
    }
}

/** One stamp tile or member row on a Stamp Album page. */
internal data class AlbumStampItem(
    val place: ExplorePlace,
    val inkState: InkState,
    val postmarkDate: String?,
    val isTransboundary: Boolean,
) {
    val isInked: Boolean get() = inkState == InkState.INKED || inkState == InkState.GO_AGAIN
}

/** Country-grouped slice of a set or continent album page. */
internal data class AlbumCountryGroup(
    val iso3: String,
    val items: List<AlbumStampItem>,
    val inkedCount: Int,
    val totalCount: Int,
)

/** Floor progress without presenting any genuinely inked page as empty or almost complete as 100%. */
internal fun albumProgressPercent(inked: Int, total: Int): Int = when {
    total <= 0 || inked <= 0 -> 0
    inked >= total -> 100
    else -> ((inked.toLong() * 100) / total).toInt().coerceAtMost(99)
}

internal fun albumProgressLabel(inked: Int, total: Int): String {
    val percent = albumProgressPercent(inked, total)
    return if (inked > 0 && total > 0 && percent == 0) "<1%" else "$percent%"
}

/** Summary row for the Album hub and Completed Showcase. */
internal data class AlbumPageSummary(
    val scope: AlbumScope,
    val inked: Int,
    val total: Int,
    val want: Int,
    val isComplete: Boolean,
    val highestMilestone: AlbumMilestone?,
    val coverPlace: ExplorePlace?,
) {
    val fraction: Float get() = if (total <= 0) 0f else (inked.toFloat() / total).coerceIn(0f, 1f)
    val percent: Int get() = albumProgressPercent(inked, total)
}

/** Complete data model for one Stamp Album page, backed directly by [ExploreCatalogue.index]. */
internal data class StampAlbumPageData(
    val scope: AlbumScope,
    val catalogueEdition: String,
    val inked: Int,
    val total: Int,
    val want: Int,
    val isComplete: Boolean,
    val highestMilestone: AlbumMilestone?,
    val reachedMilestones: Set<AlbumMilestone>,
    val items: List<AlbumStampItem>,
    val filteredItems: List<AlbumStampItem>,
    val countryGroups: List<AlbumCountryGroup>,
    val coverPlace: ExplorePlace?,
) {
    val fraction: Float get() = if (total <= 0) 0f else (inked.toFloat() / total).coerceIn(0f, 1f)
    val percent: Int get() = albumProgressPercent(inked, total)
}

/**
 * Privacy policy evaluation for exporting/sharing a Stamp Album 9:16 card (`OD-07` fail-closed `ONLY_ME`).
 */
internal data class AlbumSharePolicy(
    val visibility: PrivacyVisibilityDto,
    val canShareExternally: Boolean,
    val allowPostmarkDates: Boolean,
) {
    companion object {
        fun evaluate(settings: PrivacySettingsResponseDto?): AlbumSharePolicy {
            val wrappedScope = settings?.scopes?.firstOrNull { it.scope == PrivacyScopeDto.WRAPPED_SUMMARY }
            val visibility = wrappedScope?.visibility ?: PrivacyVisibilityDto.ONLY_ME
            val externalAllowed = visibility == PrivacyVisibilityDto.SHARE_LINK_SNAPSHOT
            return AlbumSharePolicy(
                visibility = visibility,
                canShareExternally = externalAllowed,
                allowPostmarkDates = externalAllowed,
            )
        }
    }
}

/**
 * Redacted, coordinate-free data payload passed to the 9:16 Studio renderer.
 * Deliberately excludes `lat`, `lon`, `componentPoints`, user IDs, and private notes.
 */
internal data class StampAlbumShareTile(
    val placeName: String,
    val artKey: String?,
    val categoryCode: String?,
    val inkState: InkState,
    val postmarkDate: String?,
)

internal data class StampAlbumSharePayload(
    val scopeKind: AlbumScopeKind,
    val scopeCode: String,
    val title: String,
    val subtitle: String,
    val inked: Int,
    val total: Int,
    val percent: Int,
    val isComplete: Boolean,
    val milestoneLabel: String?,
    val catalogueEdition: String,
    val includeDates: Boolean,
    val tiles: List<StampAlbumShareTile>,
)

/**
 * Pure KMP Stamp Album engine (`TV-828`).
 *
 * All page counts and member lists are computed through [ExploreCatalogue.index] using the exact
 * same [ExploreFilter] so counts always equal the index for the same filter.
 * Transboundary places appear on each of their countries' pages and count once in global totals.
 */
internal object StampAlbumEngine {
    /** Canonical M49-derived continent codes from `continents-m49.json` (TV-395). */
    val CANONICAL_CONTINENTS: List<String> = listOf("EU", "AS", "NA", "SA", "AF", "OC", "AN")

    /** Canonical curated sets ordered for Collection Passport discovery. */
    val CANONICAL_SETS: List<String> = listOf(
        "WORLD_UNESCO",
        "WORLD_ICONS_250",
        "TOP_1000_SIGHTS",
        "WORLD_ISLANDS",
        "WORLD_NATIONAL_PARKS",
        "WORLD_PEAKS_VOLCANOES",
        "WORLD_WATERFALLS",
        "WORLD_CAVES",
        "WORLD_DESERTS",
        "WORLD_RIVERS_LONGEST_100",
        "WORLD_RIVERS_BEAUTIFUL",
        "WORLD_LAKES_LARGEST_100",
        "WORLD_LAKES_BEAUTIFUL",
    )

    /** Deduplicated global totals across the catalogue (each transboundary place counts once). */
    fun globalTotals(catalogue: ExploreCatalogue, state: ExploreState): Counts =
        catalogue.index.query(ExploreQuery(), state).counts

    /** True when the catalogue contains at least one transboundary place spanning 2+ countries. */
    fun hasTransboundaryPlaces(catalogue: ExploreCatalogue): Boolean =
        catalogue.places.any { it.countryIso3.distinct().size > 1 }

    /** Formats a postmark date strictly from active qualifying evidence (never creation/import time). */
    fun postmarkDateFor(
        placeId: String,
        state: ExploreState,
        monthShortName: (Int) -> String = ::defaultShortMonth,
    ): String? {
        val active = state.evidencesByPlace[placeId].orEmpty()
            .filter { it.active && it.placeId == placeId }
        if (active.isEmpty()) return null
        val dated = active
            .filter { it.precision != EvidencePrecision.UNKNOWN && it.latestKnownDate != null }
            .maxWithOrNull(compareBy<PlaceEvidence> { it.latestKnownDate }.thenBy { it.evidenceId })
            ?: return null
        val date = dated.latestKnownDate ?: return null
        return when (dated.precision) {
            EvidencePrecision.EXACT_INSTANT,
            EvidencePrecision.EXACT_DAY,
            EvidencePrecision.DATE_RANGE,
            -> date.toString()
            EvidencePrecision.MONTH -> "${monthShortName(date.monthNumber)} ${date.year}"
            EvidencePrecision.YEAR -> date.year.toString()
            EvidencePrecision.UNKNOWN -> null
        }
    }

    /** Builds one complete Stamp Album page directly from [ExploreCatalogue.index]. */
    fun buildPage(
        catalogue: ExploreCatalogue,
        state: ExploreState,
        scope: AlbumScope,
        searchQuery: String = "",
        statusFilter: ExploreStatusFilter = ExploreStatusFilter.ALL,
        sort: ExploreSort = ExploreSort.PROMINENCE,
        monthShortName: (Int) -> String = ::defaultShortMonth,
    ): StampAlbumPageData {
        val baseResult = catalogue.index.query(
            ExploreQuery(filter = scope.toExploreFilter(), sort = sort),
            state,
        )
        val trimmedQuery = searchQuery.trim().takeIf(String::isNotEmpty)
        val filteredResult = if (trimmedQuery == null && statusFilter == ExploreStatusFilter.ALL) {
            baseResult
        } else {
            catalogue.index.query(
                ExploreQuery(
                    filter = scope.toExploreFilter(queryText = trimmedQuery, status = statusFilter),
                    sort = sort,
                ),
                state,
            )
        }

        fun toItem(id: String): AlbumStampItem? {
            val place = catalogue.index.findById(id) ?: return null
            val inkState = if (place.canRecordVisit) state.inkStateOf(place.id) else InkState.GHOST
            val isInked = inkState == InkState.INKED || inkState == InkState.GO_AGAIN
            val postmark = if (isInked) postmarkDateFor(place.id, state, monthShortName) else null
            return AlbumStampItem(
                place = place,
                inkState = inkState,
                postmarkDate = postmark,
                isTransboundary = place.countryIso3.map { it.trim().uppercase() }.filter(String::isNotEmpty).distinct().size > 1,
            )
        }

        val allItems = baseResult.ids.mapNotNull(::toItem)
        val filteredItems = if (filteredResult === baseResult) allItems else filteredResult.ids.mapNotNull(::toItem)
        val total = baseResult.counts.total
        val inked = baseResult.counts.been
        val want = baseResult.counts.want
        val isComplete = total > 0 && inked == total

        return StampAlbumPageData(
            scope = scope,
            catalogueEdition = catalogue.version,
            inked = inked,
            total = total,
            want = want,
            isComplete = isComplete,
            highestMilestone = AlbumMilestone.highestFor(inked, total),
            reachedMilestones = AlbumMilestone.reachedFor(inked, total),
            items = allItems,
            filteredItems = filteredItems,
            countryGroups = groupByCountry(filteredItems, scope),
            coverPlace = selectCoverPlace(allItems),
        )
    }

    /** Lists all discoverable album pages for [kind], including zero-member continents/countries. */
    fun listPages(
        catalogue: ExploreCatalogue,
        state: ExploreState,
        kind: AlbumScopeKind,
        extraCountryIso3s: Collection<String> = emptyList(),
    ): List<AlbumPageSummary> {
        val codes: List<String> = when (kind) {
            AlbumScopeKind.SET -> {
                val dynamic = catalogue.places
                    .flatMap { it.setCodes }
                    .map { it.trim().uppercase() }
                    .filter(String::isNotEmpty)
                    .distinct()
                val canon = (CANONICAL_SETS + dynamic).distinct()
                // The historic UNESCO alias is a second label for the same collection only when its exact members match.
                val unesco = catalogue.index.query(ExploreQuery(filter = ExploreFilter(setCodes = setOf("WORLD_UNESCO"))), state).ids.toSet()
                val alias = catalogue.index.query(ExploreQuery(filter = ExploreFilter(setCodes = setOf("UNESCO_SITES"))), state).ids.toSet()
                canon.filterNot { it == "UNESCO_SITES" && unesco == alias }
            }
            AlbumScopeKind.CONTINENT -> {
                val dynamic = catalogue.places
                    .flatMap { it.continentCodes }
                    .map { it.trim().uppercase() }
                    .filter(String::isNotEmpty)
                    .distinct()
                (CANONICAL_CONTINENTS + dynamic).distinct()
            }
            AlbumScopeKind.COUNTRY -> {
                val fromCatalogue = catalogue.places
                    .flatMap { it.countryIso3 }
                    .map { it.trim().uppercase() }
                    .filter(String::isNotEmpty)
                val fromExtra = extraCountryIso3s
                    .map { it.trim().uppercase() }
                    .filter { it.length == 3 }
                (fromCatalogue + fromExtra).distinct()
            }
        }

        val summaries = codes.map { code ->
            val scope = AlbumScope(kind, code)
            val result = catalogue.index.query(ExploreQuery(filter = scope.toExploreFilter()), state)
            val total = result.counts.total
            val inked = result.counts.been
            val want = result.counts.want
            val cover = result.ids.asSequence()
                .mapNotNull { catalogue.index.findById(it) }
                .let { seq ->
                    seq.firstOrNull { !it.artKey.isNullOrBlank() && state.inkStateOf(it.id).let { s -> s == InkState.INKED || s == InkState.GO_AGAIN } }
                        ?: seq.firstOrNull { !it.artKey.isNullOrBlank() }
                        ?: seq.firstOrNull()
                }
            AlbumPageSummary(
                scope = scope,
                inked = inked,
                total = total,
                want = want,
                isComplete = total > 0 && inked == total,
                highestMilestone = AlbumMilestone.highestFor(inked, total),
                coverPlace = cover,
            )
        }

        return when (kind) {
            AlbumScopeKind.SET -> summaries
            AlbumScopeKind.CONTINENT -> summaries
            AlbumScopeKind.COUNTRY -> summaries.sortedWith(
                compareByDescending<AlbumPageSummary> { it.isComplete }
                    .thenByDescending { it.inked }
                    .thenByDescending { it.total }
                    .thenBy { it.scope.normalizedCode }
            )
        }
    }

    /** Completed pages (100% inked, non-empty) for the Completed Showcase. */
    fun completedShowcase(
        catalogue: ExploreCatalogue,
        state: ExploreState,
    ): List<AlbumPageSummary> {
        val sets = listPages(catalogue, state, AlbumScopeKind.SET).filter { it.isComplete }
        val continents = listPages(catalogue, state, AlbumScopeKind.CONTINENT).filter { it.isComplete }
        val countries = listPages(catalogue, state, AlbumScopeKind.COUNTRY).filter { it.isComplete }
        return sets + continents + countries
    }

    /** Builds a coordinate-free, privacy-respecting share card payload for [page]. */
    fun buildSharePayload(
        page: StampAlbumPageData,
        title: String,
        subtitle: String,
        milestoneLabel: String?,
        policy: AlbumSharePolicy,
        userHideDates: Boolean = false,
        maxTiles: Int = 12,
    ): StampAlbumSharePayload {
        val showDates = policy.allowPostmarkDates && !userHideDates
        val orderedForCard = page.items.sortedWith(
            compareByDescending<AlbumStampItem> { it.isInked }
                .thenByDescending { it.inkState == InkState.WANT }
                .thenBy { it.place.prominence }
                .thenBy { it.place.id }
        )
        val tiles = orderedForCard.take(maxTiles).map { item ->
            StampAlbumShareTile(
                placeName = item.place.name,
                artKey = item.place.artKey,
                categoryCode = item.place.categoryCode,
                inkState = item.inkState,
                postmarkDate = if (showDates && item.isInked) item.postmarkDate else null,
            )
        }
        return StampAlbumSharePayload(
            scopeKind = page.scope.kind,
            scopeCode = page.scope.normalizedCode,
            title = title,
            subtitle = subtitle,
            inked = page.inked,
            total = page.total,
            percent = page.percent,
            isComplete = page.isComplete,
            milestoneLabel = milestoneLabel,
            catalogueEdition = page.catalogueEdition,
            includeDates = showDates,
            tiles = tiles,
        )
    }

    private fun groupByCountry(items: List<AlbumStampItem>, scope: AlbumScope): List<AlbumCountryGroup> {
        if (items.isEmpty()) return emptyList()
        if (scope.kind == AlbumScopeKind.COUNTRY) {
            return listOf(
                AlbumCountryGroup(
                    iso3 = scope.normalizedCode,
                    items = items,
                    inkedCount = items.count { it.isInked },
                    totalCount = items.size,
                )
            )
        }
        val grouped = LinkedHashMap<String, MutableList<AlbumStampItem>>()
        for (item in items) {
            val codes = item.place.countryIso3
                .map { it.trim().uppercase() }
                .filter(String::isNotEmpty)
                .distinct()
                .ifEmpty { listOf("UNK") }
            for (iso3 in codes) {
                grouped.getOrPut(iso3) { ArrayList() }.add(item)
            }
        }
        return grouped.entries
            .map { (iso3, list) ->
                AlbumCountryGroup(
                    iso3 = iso3,
                    items = list,
                    inkedCount = list.count { it.isInked },
                    totalCount = list.size,
                )
            }
            .sortedWith(compareByDescending<AlbumCountryGroup> { it.inkedCount }.thenByDescending { it.totalCount }.thenBy { it.iso3 })
    }

    private fun selectCoverPlace(items: List<AlbumStampItem>): ExplorePlace? =
        items.firstOrNull { it.isInked && !it.place.artKey.isNullOrBlank() }?.place
            ?: items.firstOrNull { !it.place.artKey.isNullOrBlank() }?.place
            ?: items.firstOrNull()?.place

    private fun defaultShortMonth(month: Int): String = when (month) {
        1 -> "Jan"
        2 -> "Feb"
        3 -> "Mar"
        4 -> "Apr"
        5 -> "May"
        6 -> "Jun"
        7 -> "Jul"
        8 -> "Aug"
        9 -> "Sep"
        10 -> "Oct"
        11 -> "Nov"
        12 -> "Dec"
        else -> month.toString()
    }
}
