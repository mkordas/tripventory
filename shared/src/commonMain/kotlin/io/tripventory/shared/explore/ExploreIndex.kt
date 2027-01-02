package io.tripventory.shared.explore

import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.experience.isPeakIn
import io.tripventory.shared.flight.journey.FlightJourneyEngine
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Pure, client-side Explore index over the local curated place snapshot (`EXPLORE_ARCHITECTURE.md#catalogue-index`).
 *
 * - Filtering, sorting, clustering, counting, radius (`within`) and corridor (`along`) queries
 *   execute locally with zero network calls and zero duplicate evaluators.
 * - Pre-sorted by `(prominence, id)` with precomputed Web-Mercator coordinates.
 *   Device-specific performance budgets require measurement on reference Android.
 * - Serial properties match when their primary point or any verified component point lies inside
 *   the viewport, choosing one deterministic visible anchor for the counting node and exposing
 *   other components strictly as non-counting [ComponentMarker]s.
 */
class ExploreIndex(
    places: List<ExplorePlace>,
    private val cellSizeDp: Double = DEFAULT_CELL_SIZE_DP,
    private val minMarkerSpacingDp: Double = DEFAULT_MIN_MARKER_SPACING_DP,
) {
    private class IndexedPoint(
        val point: GeoPoint,
        val mx: Double,
        val my: Double,
        val componentIndex: Int = -1,
    )

    private class Entry(
        val place: ExplorePlace,
        val primary: IndexedPoint?,
        val components: List<IndexedPoint>,
        val mappable: Boolean,
        val minLat: Double,
        val maxLat: Double,
    ) {
        val foldedName: String by lazy { ExploreText.fold(place.name) }
        val nameTokens: List<String> by lazy { ExploreText.tokenize(foldedName) }

        /**
         * Deterministic visible anchor for this place in [bounds] (or global scope when null).
         * Returns null when the place is unmapped or has no point inside [bounds].
         */
        fun visibleAnchor(bounds: GeoBounds?): IndexedPoint? {
            if (!mappable) return null
            if (bounds == null) {
                return primary ?: components.firstOrNull()
            }
            if (maxLat < bounds.south || minLat > bounds.north) return null
            if (primary != null && bounds.contains(primary.point.lat, primary.point.lon)) {
                return primary
            }
            for (comp in components) {
                if (bounds.contains(comp.point.lat, comp.point.lon)) {
                    return comp
                }
            }
            return null
        }

        /** All valid points (primary first, then components) for geodesic distance checks. */
        inline fun forEachPoint(action: (GeoPoint) -> Unit) {
            if (primary != null) action(primary.point)
            for (c in components) action(c.point)
        }
    }

    private val entries: Array<Entry>
    private val byId: Map<String, Entry>

    init {
        require(cellSizeDp.isFinite() && cellSizeDp >= 1.0) { "cellSizeDp must be positive" }
        require(minMarkerSpacingDp.isFinite() && minMarkerSpacingDp >= 0.0) { "minMarkerSpacingDp must be non-negative" }

        val deduped = LinkedHashMap<String, ExplorePlace>(places.size * 2)
        for (p in places) {
            require(p.id !in deduped) { "Duplicate Explore place ID: ${p.id}" }
            deduped[p.id] = p.copy(
                countryIso3 = p.countryIso3.toList(),
                setCodes = p.setCodes.toList(),
                componentPoints = p.componentPoints.toList(),
                continentCodes = p.continentCodes.toList(),
                aliases = p.aliases.toList(),
            )
        }

        val built = ArrayList<Entry>(deduped.size)
        for (p in deduped.values) {
            val primaryPoint = p.primaryPoint
            val indexedPrimary = primaryPoint?.let {
                IndexedPoint(it, Geodesic.mercatorX(it.lon), Geodesic.mercatorY(it.lat))
            }
            val indexedComponents = if (p.componentPoints.isEmpty()) {
                emptyList()
            } else {
                val list = ArrayList<IndexedPoint>(p.componentPoints.size)
                for ((componentIndex, cp) in p.componentPoints.withIndex()) {
                    if (cp.isValid) {
                        list.add(IndexedPoint(cp, Geodesic.mercatorX(cp.lon), Geodesic.mercatorY(cp.lat), componentIndex))
                    }
                }
                list
            }
            val mappable = indexedPrimary != null || indexedComponents.isNotEmpty()
            var minLat = Double.POSITIVE_INFINITY
            var maxLat = Double.NEGATIVE_INFINITY
            if (indexedPrimary != null) {
                minLat = indexedPrimary.point.lat
                maxLat = indexedPrimary.point.lat
            }
            for (c in indexedComponents) {
                if (c.point.lat < minLat) minLat = c.point.lat
                if (c.point.lat > maxLat) maxLat = c.point.lat
            }
            built.add(
                Entry(
                    place = p,
                    primary = indexedPrimary,
                    components = indexedComponents,
                    mappable = mappable,
                    minLat = minLat,
                    maxLat = maxLat,
                )
            )
        }
        // Pre-sort once in canonical prominence order (prominence asc, tie-break id)
        // so default queries and cluster member lists require zero sorting at query time.
        built.sortWith(entryProminenceComparator)
        entries = built.toTypedArray()

        val map = HashMap<String, Entry>(built.size * 2)
        for (e in entries) {
            map[e.place.id] = e
        }
        byId = map
    }

    val size: Int get() = entries.size

    fun findById(id: String): ExplorePlace? = byId[id]?.place

    /** Deterministic visible anchor for [placeId] inside [bounds] (or global scope when null). */
    fun anchorFor(placeId: String, bounds: GeoBounds? = null): GeoPoint? =
        byId[placeId]?.visibleAnchor(bounds)?.point

    /**
     * Filters, sorts and counts matching places for [q] and [state].
     *
     * - At global scope (`q.bounds == null`), `ids` and `counts` include both mapped and unmapped matches.
     * - At viewport scope (`q.bounds != null`), `ids` and `counts` cover mapped matches inside `bounds` only;
     *   unmapped matches are returned separately in `unmappedIds` / `unmappedCounts` and never pinned at `(0, 0)`.
     */
    fun query(q: ExploreQuery, state: ExploreState): ExploreResult {
        val compiledFilter = CompiledFilter(q.filter)
        val hasStatic = compiledFilter.hasStaticConstraints
        val hasStatusFilter = compiledFilter.status != ExploreStatusFilter.ALL
        val onlyUnmapped = q.filter.onlyUnmapped
        val bounds = q.bounds
        val mappedMatched = ArrayList<Entry>()
        val unmappedMatched = ArrayList<Entry>()

        var mappedBeen = 0
        var mappedWant = 0
        var unmappedBeen = 0
        var unmappedWant = 0

        for (entry in entries) {
            if (!entry.mappable) {
                if (hasStatic && !compiledFilter.matchesStatic(entry)) continue
                val inkState = if (entry.place.canRecordVisit) state.inkStateOf(entry.place.id) else InkState.GHOST
                if (hasStatusFilter && !compiledFilter.matchesStatus(inkState, entry.place.canRecordVisit)) continue
                unmappedMatched.add(entry)
                if (inkState == InkState.INKED || inkState == InkState.GO_AGAIN) unmappedBeen++
                if (inkState == InkState.WANT || inkState == InkState.GO_AGAIN) unmappedWant++
                continue
            }

            if (onlyUnmapped) continue
            if (bounds != null && entry.visibleAnchor(bounds) == null) continue
            if (hasStatic && !compiledFilter.matchesStatic(entry)) continue
            val inkState = if (entry.place.canRecordVisit) state.inkStateOf(entry.place.id) else InkState.GHOST
            if (hasStatusFilter && !compiledFilter.matchesStatus(inkState, entry.place.canRecordVisit)) continue

            mappedMatched.add(entry)
            if (inkState == InkState.INKED || inkState == InkState.GO_AGAIN) mappedBeen++
            if (inkState == InkState.WANT || inkState == InkState.GO_AGAIN) mappedWant++
        }

        val mappedCounts = Counts(mappedMatched.size, mappedBeen, mappedWant)
        val unmappedCounts = Counts(unmappedMatched.size, unmappedBeen, unmappedWant)

        val mappedIds = ArrayList<String>(mappedMatched.size)
        val unmappedIds = ArrayList<String>(unmappedMatched.size)
        val globallySortedIds = if (bounds == null && q.sort != ExploreSort.PROMINENCE) {
            // Derive the two subsets from the single global ordering. Distance and state-date
            // keys are expensive; sorting each subset first would compute every key twice.
            val combined = ArrayList<Entry>(mappedMatched.size + unmappedMatched.size)
            combined.addAll(mappedMatched)
            combined.addAll(unmappedMatched)
            sortEntries(combined, q.sort, null, q.origin, state)
            ArrayList<String>(combined.size).apply {
                for (e in combined) {
                    val id = e.place.id
                    add(id)
                    if (e.mappable) mappedIds.add(id) else unmappedIds.add(id)
                }
            }
        } else {
            if (q.sort != ExploreSort.PROMINENCE) {
                sortEntries(mappedMatched, q.sort, bounds, q.origin, state)
                sortEntries(unmappedMatched, q.sort, null, q.origin, state)
            }
            for (e in mappedMatched) mappedIds.add(e.place.id)
            for (e in unmappedMatched) unmappedIds.add(e.place.id)
            null
        }

        return if (bounds == null) {
            // The common single-subset result already has the desired prominence order.
            val combinedIds = globallySortedIds ?: when {
                unmappedIds.isEmpty() -> mappedIds
                mappedIds.isEmpty() -> unmappedIds
                else -> mergeByProminence(mappedMatched, unmappedMatched)
            }
            ExploreResult(
                ids = combinedIds,
                counts = Counts(
                    total = mappedCounts.total + unmappedCounts.total,
                    been = mappedCounts.been + unmappedCounts.been,
                    want = mappedCounts.want + unmappedCounts.want,
                ),
                mappedIds = mappedIds,
                unmappedIds = unmappedIds,
                mappedCounts = mappedCounts,
                unmappedCounts = unmappedCounts,
            )
        } else {
            ExploreResult(
                ids = mappedIds,
                counts = mappedCounts,
                mappedIds = mappedIds,
                unmappedIds = unmappedIds,
                mappedCounts = mappedCounts,
                unmappedCounts = unmappedCounts,
            )
        }
    }

    /**
     * Produces deterministic map nodes (individual [MapNode.Place]s and [MapNode.Cluster]s)
     * for [q], [state] and integer [zoom].
     *
     * Invariant: every ID in `query(q, state).mappedIds` appears in exactly one returned node.
     */
    fun nodes(q: ExploreQuery, state: ExploreState, zoom: Int): List<MapNode> =
        buildNodes(q, state, zoom, cellSizeDp, minMarkerSpacingDp)

    /** Explore uses small unframed glyphs and prioritises illustrated anchors. A cell diagonal is
     * smaller than the marker spacing, so unrelated sites never merge just for sharing a cell.
     * [scale] is how much larger than the integer [zoom] the map is drawn (1 to 2). Spacing follows the
     * drawn map, so a fractional zoom shows every place that fits instead of the previous level's groups. */
    fun discoveryNodes(q: ExploreQuery, state: ExploreState, zoom: Int, scale: Double = 1.0): List<MapNode> {
        val drawn = scale.coerceIn(1.0, 2.0)
        return buildNodes(q, state, zoom, cellSizeDp = 8.0 / drawn, minMarkerSpacingDp = 16.0 / drawn, preferArt = true)
    }

    private fun buildNodes(
        q: ExploreQuery, state: ExploreState, zoom: Int, cellSizeDp: Double, minMarkerSpacingDp: Double,
        preferArt: Boolean = false,
    ): List<MapNode> {
        if (q.filter.onlyUnmapped) return emptyList()
        val z = zoom.coerceIn(0, MAX_ZOOM)
        val worldDp = TILE_SIZE_DP * (1L shl z).toDouble()
        val gridDim = max(1L, (worldDp / cellSizeDp).toLong())

        val compiledFilter = CompiledFilter(q.filter)
        val hasStatic = compiledFilter.hasStaticConstraints
        val bounds = q.bounds
        val cells = HashMap<Pair<Long, Long>, MutableCell>()

        for (entry in entries) {
            if (!entry.mappable) continue
            if (hasStatic && !compiledFilter.matchesStatic(entry)) continue
            val anchor = entry.visibleAnchor(bounds) ?: continue
            val inkState = if (entry.place.canRecordVisit) state.inkStateOf(entry.place.id) else InkState.GHOST
            if (!compiledFilter.matchesStatus(inkState, entry.place.canRecordVisit)) continue

            val px = anchor.mx * worldDp
            val py = anchor.my * worldDp
            val cx = floor(px / cellSizeDp).toLong().coerceIn(0L, gridDim - 1L)
            val cy = floor(py / cellSizeDp).toLong().coerceIn(0L, gridDim - 1L)
            val key = cx to cy

            val member = CellMember(
                entry = entry,
                anchor = anchor.point,
                px = px,
                py = py,
                isBeen = inkState == InkState.INKED || inkState == InkState.GO_AGAIN,
                isWant = inkState == InkState.WANT || inkState == InkState.GO_AGAIN,
            )

            val existing = cells[key]
            if (existing == null) {
                cells[key] = MutableCell(cx = cx, cy = cy, members = mutableListOf(member))
            } else {
                existing.members.add(member)
            }
        }

        if (cells.isEmpty()) return emptyList()

        val priority = if (preferArt) compareBy<CellMember> { it.entry.place.artKey.isNullOrBlank() }
            .then(memberComparator) else memberComparator
        if (preferArt) cells.values.forEach { it.members.sortWith(priority) }

        // Process cells by prominence. Collision checks use exactly the positions
        // emitted below, not a surrogate centroid. A merged group keeps its existing
        // top anchor, so merging cannot introduce a new collision.
        val orderedCells = cells.values.sortedWith { a, b -> priority.compare(a.members[0], b.members[0]) }
        val minSpacingSq = minMarkerSpacingDp * minMarkerSpacingDp
        val binCount = if (minMarkerSpacingDp > 0.0) {
            max(1L, (worldDp / minMarkerSpacingDp).toLong().coerceAtMost(1L shl 30))
        } else {
            1L
        }
        val binWidth = worldDp / binCount
        val bins = HashMap<Pair<Long, Long>, MutableList<RenderMarker>>()
        val accepted = ArrayList<MutableCell>()

        fun bin(px: Double, py: Double): Pair<Long, Long> =
            floor(px / binWidth).toLong().coerceIn(0L, binCount - 1) to
                floor(py / binWidth).toLong().coerceIn(0L, binCount - 1)

        fun addMarkers(cell: MutableCell) {
            for (member in cell.renderedMembers()) {
                bins.getOrPut(bin(member.px, member.py)) { ArrayList() }.add(RenderMarker(cell, member))
            }
        }

        fun removeMarkers(cell: MutableCell) {
            for (member in cell.renderedMembers()) {
                val key = bin(member.px, member.py)
                val markers = bins[key] ?: continue
                markers.removeAll { it.cell === cell }
                if (markers.isEmpty()) bins.remove(key)
            }
        }

        for (cell in orderedCells) {
            cell.expanded = cell.members.size == 1 ||
                (z >= UNCLUSTER_MIN_ZOOM && allFitWithoutOverlap(cell.members, worldDp, minSpacingSq))
            var collision: MutableCell? = null
            if (minSpacingSq > 0.0) {
                for (member in cell.renderedMembers()) {
                    val (bx, by) = bin(member.px, member.py)
                    for (dx in -1L..1L) {
                        val nx = ((bx + dx) % binCount + binCount) % binCount
                        for (dy in -1L..1L) {
                            val ny = by + dy
                            if (ny !in 0L until binCount) continue
                            for (marker in bins[nx to ny].orEmpty()) {
                                if (pixelDistanceSq(member.px, member.py, marker.member.px, marker.member.py, worldDp) < minSpacingSq) {
                                    val previous = collision
                                    if (previous == null || priority.compare(marker.cell.members[0], previous.members[0]) < 0) {
                                        collision = marker.cell
                                    }
                                }
                            }
                        }
                    }
                }
            }
            val winner = collision
            if (winner == null) {
                accepted.add(cell)
                if (minSpacingSq > 0.0) addMarkers(cell)
            } else {
                removeMarkers(winner)
                winner.members.addAll(cell.members)
                winner.expanded = false
                // The first member was processed earlier and remains the most prominent.
                addMarkers(winner)
            }
        }

        val result = ArrayList<MapNode>(accepted.size)
        for (cell in accepted) {
            val members = cell.members
            if (cell.expanded) {
                for (m in members) result.add(MapNode.Place(id = m.entry.place.id, anchor = m.anchor))
                continue
            }
            members.sortWith(priority)
            val top = members[0]
            result.add(
                MapNode.Cluster(
                    key = "$z/${cell.cx}/${cell.cy}",
                    lat = top.anchor.lat,
                    lon = top.anchor.lon,
                    total = members.size,
                    been = members.count { it.isBeen },
                    want = members.count { it.isWant },
                    topPlaceId = top.entry.place.id,
                    bounds = GeoBounds.fromPoints(members.map { it.anchor }),
                    memberIds = members.map { it.entry.place.id },
                    isOverlap = z >= UNCLUSTER_MIN_ZOOM,
                )
            )
        }

        return result
    }

    /**
     * Exposes non-counting detail markers for additional visible components of serial places
     * matching [q] and [state]. Never counts as a second collectible.
     */
    fun componentMarkers(q: ExploreQuery, state: ExploreState): List<ComponentMarker> {
        if (q.filter.onlyUnmapped) return emptyList()
        val compiledFilter = CompiledFilter(q.filter)
        val bounds = q.bounds
        val out = ArrayList<ComponentMarker>()
        for (entry in entries) {
            if (entry.components.isEmpty()) continue
            if (!compiledFilter.matchesStatic(entry)) continue
            val anchor = entry.visibleAnchor(bounds) ?: continue
            val inkState = if (entry.place.canRecordVisit) state.inkStateOf(entry.place.id) else InkState.GHOST
            if (!compiledFilter.matchesStatus(inkState, entry.place.canRecordVisit)) continue
            appendExtraComponents(entry, anchor, bounds, out)
        }
        return out
    }

    /** Non-counting detail markers for one serial place inside [bounds] (or global scope when null). */
    fun componentMarkersForPlace(placeId: String, bounds: GeoBounds? = null): List<ComponentMarker> {
        val entry = byId[placeId] ?: return emptyList()
        if (entry.components.isEmpty()) return emptyList()
        val anchor = entry.visibleAnchor(bounds) ?: return emptyList()
        val out = ArrayList<ComponentMarker>(entry.components.size)
        appendExtraComponents(entry, anchor, bounds, out)
        return out
    }

    /**
     * Geodesic radius query around [center] within [radiusM] meters (inclusive).
     * Each matching place appears at most once (using its closest verified point),
     * ordered by ascending distance then id.
     */
    fun within(center: GeoPoint, radiusM: Double): List<Hit> {
        if (!center.isValid || !radiusM.isFinite() || radiusM < 0.0) return emptyList()
        val latMarginDeg = (radiusM / Geodesic.EARTH_RADIUS_M) * 180.0 / kotlin.math.PI + 1e-9
        val minLat = (center.lat - latMarginDeg).coerceAtLeast(-90.0)
        val maxLat = (center.lat + latMarginDeg).coerceAtMost(90.0)

        val hits = ArrayList<Hit>()
        for (entry in entries) {
            if (!entry.mappable) continue
            if (entry.maxLat < minLat || entry.minLat > maxLat) continue

            var bestDist = Double.POSITIVE_INFINITY
            var bestPoint: GeoPoint? = null
            entry.forEachPoint { pt ->
                val d = Geodesic.distanceMeters(center, pt)
                if (d < bestDist) {
                    bestDist = d
                    bestPoint = pt
                }
            }
            val matched = bestPoint
            if (matched != null && bestDist <= radiusM) {
                hits.add(
                    Hit(
                        placeId = entry.place.id,
                        distanceMeters = bestDist,
                        initialBearingDegrees = Geodesic.initialBearingDegrees(center, matched),
                        matchedPoint = matched,
                    )
                )
            }
        }
        hits.sortWith(compareBy<Hit> { it.distanceMeters }.thenBy { it.placeId })
        return hits
    }

    /**
     * Bounded-memory nearest query. It scans the already-loaded index but retains at most [limit] hits,
     * deterministic by distance then ID.
     */
    fun nearest(
        center: GeoPoint,
        radiusM: Double,
        limit: Int,
        filter: (ExplorePlace) -> Boolean = { true },
    ): List<Hit> {
        require(limit >= 0) { "limit must be non-negative" }
        if (!center.isValid || !radiusM.isFinite() || radiusM < 0.0 || limit == 0) return emptyList()

        val kept = ArrayList<Hit>(min(limit, 16))
        val latMarginDeg = (radiusM / Geodesic.EARTH_RADIUS_M) * 180.0 / kotlin.math.PI + 1e-9
        val minLat = (center.lat - latMarginDeg).coerceAtLeast(-90.0)
        val maxLat = (center.lat + latMarginDeg).coerceAtMost(90.0)
        for (entry in entries) {
            if (!entry.mappable || !filter(entry.place)) continue
            if (entry.maxLat < minLat || entry.minLat > maxLat) continue

            var bestDist = Double.POSITIVE_INFINITY
            var bestPoint: GeoPoint? = null
            entry.forEachPoint { pt ->
                val distance = Geodesic.distanceMeters(center, pt)
                if (distance < bestDist) {
                    bestDist = distance
                    bestPoint = pt
                }
            }
            val matched = bestPoint ?: continue
            if (bestDist > radiusM) continue
            val hit = Hit(
                placeId = entry.place.id,
                distanceMeters = bestDist,
                initialBearingDegrees = Geodesic.initialBearingDegrees(center, matched),
                matchedPoint = matched,
            )
            if (kept.size < limit) {
                insertNearest(kept, hit)
            } else {
                val worst = kept.last()
                if (compareBy<Hit> { it.distanceMeters }.thenBy { it.placeId }.compare(hit, worst) < 0) {
                    kept.removeAt(kept.lastIndex)
                    insertNearest(kept, hit)
                }
            }
        }
        return kept
    }

    private fun insertNearest(kept: MutableList<Hit>, hit: Hit) {
        var index = 0
        while (index < kept.size &&
            compareBy<Hit> { it.distanceMeters }.thenBy { it.placeId }.compare(kept[index], hit) <= 0
        ) {
            index++
        }
        kept.add(index, hit)
    }

    /**
     * Geodesic corridor query along a polyline [path] with half-width [halfWidthM] meters (inclusive).
     * Handles antimeridian-crossing segments via 3D unit-vector spherical arc distance.
     * Each matching place appears at most once (closest verified point to the closest segment).
     */
    fun along(path: List<GeoPoint>, halfWidthM: Double): List<Hit> {
        if (path.size == 1) {
            if (!path[0].isValid || !halfWidthM.isFinite() || halfWidthM < 0.0) return emptyList()
            return within(path[0], halfWidthM)
        }
        return corridorPasses(
            path, halfWidthM, preferEarlierPass = false,
            comparator = compareBy<Hit> { it.distanceMeters }.thenBy { it.placeId },
        ) { id, distance, bearing, point, _, _, _ -> Hit(id, distance, bearing, point) }
    }

    /**
     * Geodesic corridor query that also reports exact route-relative pass data.
     * The side offset is positive to the right of the local forward course.
     */
    fun passesAlong(path: List<GeoPoint>, halfWidthM: Double): List<PassHit> =
        corridorPasses(
            FlightJourneyEngine.resolveAmbiguousPreviewPath(path), halfWidthM, preferEarlierPass = true,
            comparator = compareBy<PassHit> { it.distanceMeters }.thenBy { it.placeId },
            makeHit = ::PassHit,
        )

    private inline fun <T> corridorPasses(
        path: List<GeoPoint>,
        halfWidthM: Double,
        preferEarlierPass: Boolean,
        comparator: Comparator<T>,
        makeHit: (String, Double, Double, GeoPoint, Double, Double, Boolean) -> T,
    ): List<T> {
        // Invalid fixes must not bridge two unrelated segments into a fabricated route.
        if (path.any { !it.isValid }) return emptyList()
        val validPath = path
        if (validPath.isEmpty() || !halfWidthM.isFinite() || halfWidthM < 0.0) return emptyList()
        if (validPath.size == 1) {
            return within(validPath[0], halfWidthM).map {
                makeHit(it.placeId, it.distanceMeters, it.initialBearingDegrees, it.matchedPoint, 0.0, 0.0, false)
            }
        }

        // Legacy along() only needs the original closest-point hit; avoid all
        // route-relative distance and course calculations on that existing hot path.
        val segmentDistances = if (preferEarlierPass) DoubleArray(validPath.lastIndex) {
            Geodesic.previewSegmentDistanceMeters(validPath[it], validPath[it + 1])
        } else null
        val cumulativeDistances = segmentDistances?.let { distances ->
            DoubleArray(validPath.size).also { cumulative ->
                for (i in distances.indices) cumulative[i + 1] = cumulative[i] + distances[i]
            }
        }

        // Endpoint latitudes do not bound great-circle arcs. Scan all mapped entries.
        val hits = ArrayList<T>()
        for (entry in entries) {
            if (!entry.mappable) continue

            var bestDistance = Double.POSITIVE_INFINITY
            var bestPoint: GeoPoint? = null
            var bestPathPoint: GeoPoint? = null
            var bestSegmentIndex = -1
            var bestAlong = Double.POSITIVE_INFINITY

            entry.forEachPoint { pt ->
                for (i in 0 until validPath.lastIndex) {
                    val (closestOnSeg, dist) = Geodesic.closestPointOnSegment(pt, validPath[i], validPath[i + 1])
                    val tied = preferEarlierPass && abs(dist - bestDistance) <= 1e-6
                    if (dist < bestDistance || tied) {
                        val along = if (cumulativeDistances != null && segmentDistances != null) {
                            cumulativeDistances[i] +
                                Geodesic.distanceMeters(validPath[i], closestOnSeg).coerceIn(0.0, segmentDistances[i])
                        } else 0.0
                        if (!tied || along < bestAlong) {
                            bestDistance = dist
                            bestPoint = pt
                            bestPathPoint = closestOnSeg
                            bestSegmentIndex = i
                            bestAlong = along
                        }
                    }
                }
            }

            val matched = bestPoint
            val from = bestPathPoint
            if (matched == null || from == null || bestDistance > halfWidthM || bestSegmentIndex < 0) continue
            val distanceAlong = bestAlong
            val bearing = Geodesic.initialBearingDegrees(from, matched)
            val total = cumulativeDistances?.lastOrNull() ?: 0.0
            val offset = if (segmentDistances != null && total > 0.0) {
                val course = localCourse(validPath, segmentDistances, bestSegmentIndex, from)
                val relative = FlightJourneyEngine.signedAngleDelta(course, bearing)
                val angularDistance = bestDistance / Geodesic.EARTH_RADIUS_M
                val crossTrack = sin(angularDistance) * sin(relative * PI / 180.0)
                Geodesic.EARTH_RADIUS_M * asin(crossTrack.coerceIn(-1.0, 1.0))
            } else 0.0
            hits.add(
                makeHit(entry.place.id, bestDistance, bearing, matched, distanceAlong, offset,
                    distanceAlong > 1e-6 && distanceAlong < total - 1e-6)
            )
        }
        hits.sortWith(comparator)
        return hits
    }

    private fun localCourse(
        path: List<GeoPoint>,
        segmentDistances: DoubleArray,
        segmentIndex: Int,
        point: GeoPoint,
    ): Double {
        val length = segmentDistances[segmentIndex]
        if (length > 0.0) {
            val distance = Geodesic.distanceMeters(path[segmentIndex], point).coerceIn(0.0, length)
            // The start of this segment uses its own course; at a junction use the next leg.
            if (distance < length - 1e-6) {
                return interpolateCourse(path[segmentIndex], path[segmentIndex + 1], distance / length)
            }
        }
        var outgoing = if (length == 0.0) segmentIndex else segmentIndex + 1
        while (outgoing < path.lastIndex && segmentDistances[outgoing] == 0.0) outgoing++
        if (outgoing < path.lastIndex) {
            return interpolateCourse(path[outgoing], path[outgoing + 1], 0.0)
        }
        var incoming = segmentIndex
        while (incoming >= 0 && segmentDistances[incoming] == 0.0) incoming--
        if (incoming >= 0) {
            return interpolateCourse(path[incoming], path[incoming + 1], 1.0)
        }
        return 0.0
    }

    private fun interpolateCourse(from: GeoPoint, to: GeoPoint, fraction: Double): Double =
        FlightJourneyEngine.interpolateGreatCircle(
            GeoCoordinate(from.lat, from.lon),
            GeoCoordinate(to.lat, to.lon),
            fraction,
        ).second

    private fun appendExtraComponents(
        entry: Entry,
        anchor: IndexedPoint,
        bounds: GeoBounds?,
        out: MutableList<ComponentMarker>,
    ) {
        for (i in entry.components.indices) {
            val comp = entry.components[i]
            if (comp === anchor) continue
            if (comp.point == anchor.point) continue
            if (bounds != null && !bounds.contains(comp.point.lat, comp.point.lon)) continue
            out.add(ComponentMarker(placeId = entry.place.id, componentIndex = comp.componentIndex, point = comp.point))
        }
    }

    private fun sortEntries(
        list: MutableList<Entry>,
        sort: ExploreSort,
        bounds: GeoBounds?,
        origin: GeoPoint?,
        state: ExploreState,
    ) {
        if (list.size <= 1) return
        when (sort) {
            ExploreSort.PROMINENCE -> {
                list.sortWith(entryProminenceComparator)
            }
            ExploreSort.DISTANCE -> {
                val validOrigin = origin?.takeIf { it.isValid }
                if (validOrigin == null) {
                    list.sortWith(entryProminenceComparator)
                } else {
                    val dists = HashMap<String, Double>(list.size * 2)
                    for (e in list) {
                        var nearest = Double.POSITIVE_INFINITY
                        e.forEachPoint { point ->
                            if (bounds == null || bounds.contains(point)) {
                                nearest = min(nearest, Geodesic.distanceMeters(validOrigin, point))
                            }
                        }
                        dists[e.place.id] = nearest
                    }
                    list.sortWith(
                        compareBy<Entry> { dists[it.place.id] ?: Double.POSITIVE_INFINITY }
                            .thenBy { it.place.prominence }
                            .thenBy { it.place.id }
                    )
                }
            }
            ExploreSort.RARITY -> {
                list.sortWith(
                    compareBy<Entry> { raritySortKey(it.place.rarity) }
                        .thenBy { it.place.prominence }
                        .thenBy { it.place.id }
                )
            }
            ExploreSort.NAME -> {
                list.sortWith(compareBy<Entry> { it.foldedName }.thenBy { it.place.id })
            }
            ExploreSort.DATE_INKED -> {
                val dates = HashMap<String, Long>(list.size * 2)
                for (e in list) {
                    val d = state.project(e.place.id).latestInkedDate
                    dates[e.place.id] = d?.toEpochDays() ?: Long.MIN_VALUE
                }
                list.sortWith(
                    compareByDescending<Entry> { dates[it.place.id] ?: Long.MIN_VALUE }
                        .thenBy { it.place.prominence }
                        .thenBy { it.place.id }
                )
            }
            ExploreSort.SCORE, ExploreSort.SCORE_WOW, ExploreSort.SCORE_UNIQUE,
            ExploreSort.SCORE_SIGNIFICANCE, ExploreSort.SCORE_ATMOSPHERE, ExploreSort.SCORE_EXPERIENCE -> {
                list.sortWith(
                    compareByDescending<Entry> { it.place.publishedScore?.score?.orderedValue(sort.scoreDimension) ?: -1 }
                        .thenBy { it.place.id }
                )
            }
            ExploreSort.DATE_WANTED -> {
                val dates = HashMap<String, Long>(list.size * 2)
                for (e in list) {
                    val d = state.project(e.place.id).openWantedOn
                    dates[e.place.id] = d?.toEpochDays() ?: Long.MIN_VALUE
                }
                list.sortWith(
                    compareByDescending<Entry> { dates[it.place.id] ?: Long.MIN_VALUE }
                        .thenBy { it.place.prominence }
                        .thenBy { it.place.id }
                )
            }
        }
    }

    private class CellMember(
        val entry: Entry,
        val anchor: GeoPoint,
        val px: Double,
        val py: Double,
        val isBeen: Boolean,
        val isWant: Boolean,
    )

    private class MutableCell(
        val cx: Long,
        val cy: Long,
        val members: MutableList<CellMember>,
    ) {
        var expanded: Boolean = false

        fun renderedMembers(): List<CellMember> = if (expanded) members else listOf(members[0])
    }

    private class RenderMarker(val cell: MutableCell, val member: CellMember)

    private fun mergeByProminence(
        a: List<Entry>,
        b: List<Entry>,
    ): List<String> {
        val out = ArrayList<String>(a.size + b.size)
        var i = 0
        var j = 0
        while (i < a.size && j < b.size) {
            val pa = a[i].place
            val pb = b[j].place
            val cmp = pa.prominence.compareTo(pb.prominence).let { if (it != 0) it else pa.id.compareTo(pb.id) }
            if (cmp <= 0) {
                out.add(pa.id)
                i++
            } else {
                out.add(pb.id)
                j++
            }
        }
        while (i < a.size) out.add(a[i++].place.id)
        while (j < b.size) out.add(b[j++].place.id)
        return out
    }

    private class CompiledFilter(filter: ExploreFilter) {
        val status = filter.status
        val unescoKinds = filter.unescoKinds
        val categories = filter.categories.mapNotNull { it.trim().uppercase().takeIf(String::isNotEmpty) }.toSet()
        val rarities = filter.rarities
        val setCodes = filter.setCodes.mapNotNull { it.trim().uppercase().takeIf(String::isNotEmpty) }.toSet()
        val countries = filter.countryIso3.mapNotNull { it.trim().uppercase().takeIf(String::isNotEmpty) }.toSet()
        val continents = filter.continentCodes.mapNotNull { it.trim().uppercase().takeIf(String::isNotEmpty) }.toSet()
        val autoVisitModes = filter.autoVisitModes
        val minimumScore = filter.minimumScoreHundredths
        val minimumScoreDimension = filter.minimumScoreDimension
        val topScoreCount = filter.topScoreCount
        val ids = filter.ids
        val bestInMonth = filter.bestInMonth
        val detourLevels = filter.detourLevels
        val stepFreeOnly = filter.stepFreeOnly
        val excludeHighCrowdRisk = filter.excludeHighCrowdRisk
        val queryTokens = filter.queryText?.let { ExploreText.tokenize(ExploreText.fold(it)) }?.takeIf { it.isNotEmpty() }

        val hasStaticConstraints: Boolean =
            unescoKinds.isNotEmpty() ||
                categories.isNotEmpty() ||
                rarities.isNotEmpty() ||
                setCodes.isNotEmpty() ||
                countries.isNotEmpty() ||
                continents.isNotEmpty() ||
                autoVisitModes.isNotEmpty() ||
                minimumScore != null ||
                topScoreCount != null ||
                ids.isNotEmpty() ||
                bestInMonth != null ||
                detourLevels.isNotEmpty() ||
                stepFreeOnly ||
                excludeHighCrowdRisk ||
                queryTokens != null

        fun matchesStatic(entry: Entry): Boolean {
            if (!hasStaticConstraints) return true
            val p = entry.place
            if (ids.isNotEmpty() && p.id !in ids) return false
            if (unescoKinds.isNotEmpty() && (p.unescoKind == null || p.unescoKind !in unescoKinds)) return false
            if (categories.isNotEmpty() && (p.categoryCode == null || p.categoryCode.trim().uppercase() !in categories)) return false
            if (rarities.isNotEmpty() && (p.rarity == null || p.rarity !in rarities)) return false
            if (setCodes.isNotEmpty() && p.setCodes.none { it.trim().uppercase() in setCodes }) return false
            if (countries.isNotEmpty() && p.countryIso3.none { it.trim().uppercase() in countries }) return false
            if (continents.isNotEmpty() && p.continentCodes.none { it.trim().uppercase() in continents }) return false
            if (autoVisitModes.isNotEmpty() && p.autoVisit !in autoVisitModes) return false
            if (minimumScore != null &&
                (p.publishedScore?.score?.orderedValue(minimumScoreDimension) ?: -1) < minimumScore * 100) return false
            if (topScoreCount != null) {
                val score = p.publishedScore ?: return false
                if (!score.officialRank || score.rankedCount < topScoreCount || score.ordinal > topScoreCount) return false
            }
            if (bestInMonth != null && p.experience?.isPeakIn(bestInMonth) != true) return false
            if (detourLevels.isNotEmpty() && p.experience?.detourWorthiness?.let { it in detourLevels } != true) return false
            if (stepFreeOnly && p.experience?.stepFreeAccessible != true) return false
            if (excludeHighCrowdRisk && p.experience?.highCrowdRisk == true) return false
            if (queryTokens != null && !matchesText(entry, queryTokens)) return false
            return true
        }

        fun matchesStatus(inkState: InkState, canRecordVisit: Boolean): Boolean = when {
            !canRecordVisit -> status == ExploreStatusFilter.ALL
            else -> matchesCollectibleStatus(inkState)
        }

        private fun matchesCollectibleStatus(inkState: InkState): Boolean = when (status) {
            ExploreStatusFilter.ALL -> true
            ExploreStatusFilter.NOT_BEEN -> inkState == InkState.GHOST || inkState == InkState.WANT
            ExploreStatusFilter.WANT -> inkState == InkState.WANT || inkState == InkState.GO_AGAIN
            ExploreStatusFilter.BEEN -> inkState == InkState.INKED || inkState == InkState.GO_AGAIN
            ExploreStatusFilter.GO_AGAIN -> inkState == InkState.GO_AGAIN
        }

        private fun matchesText(entry: Entry, tokens: List<String>): Boolean {
            for (token in tokens) {
                val hitName = entry.nameTokens.any { it.startsWith(token) } || entry.foldedName.contains(token)
                val upperToken = token.uppercase()
                val hitCountry = entry.place.countryIso3.any { it.trim().uppercase().startsWith(upperToken) }
                if (!hitName && !hitCountry && entry.place.aliases.none { ExploreText.fold(it).contains(token) }) return false
            }
            return true
        }
    }

    companion object {
        const val DEFAULT_CELL_SIZE_DP: Double = 64.0
        const val DEFAULT_MIN_MARKER_SPACING_DP: Double = 28.0
        const val UNCLUSTER_MIN_ZOOM: Int = 15
        const val MAX_ZOOM: Int = 22

        private const val TILE_SIZE_DP: Double = 256.0

        private val entryProminenceComparator = Comparator<Entry> { a, b ->
            val pCmp = a.place.prominence.compareTo(b.place.prominence)
            if (pCmp != 0) pCmp else a.place.id.compareTo(b.place.id)
        }

        private val memberComparator = Comparator<CellMember> { a, b ->
            val pCmp = a.entry.place.prominence.compareTo(b.entry.place.prominence)
            if (pCmp != 0) pCmp else a.entry.place.id.compareTo(b.entry.place.id)
        }

        private fun pixelDistanceSq(px1: Double, py1: Double, px2: Double, py2: Double, worldDp: Double): Double {
            val rawDx = abs(px1 - px2)
            val dx = min(rawDx, worldDp - rawDx)
            val dy = py1 - py2
            return dx * dx + dy * dy
        }

        private fun allFitWithoutOverlap(
            members: List<CellMember>,
            worldDp: Double,
            minSpacingSq: Double,
        ): Boolean {
            if (minSpacingSq <= 0.0) return true
            for (i in 0 until members.size) {
                val a = members[i]
                for (j in i + 1 until members.size) {
                    val b = members[j]
                    if (pixelDistanceSq(a.px, a.py, b.px, b.py, worldDp) < minSpacingSq) {
                        return false
                    }
                }
            }
            return true
        }

        private fun raritySortKey(rarity: RarityTier?): Int = when (rarity) {
            RarityTier.MYTHIC -> 0
            RarityTier.LEGENDARY -> 1
            RarityTier.EPIC -> 2
            RarityTier.RARE -> 3
            RarityTier.UNCOMMON -> 4
            RarityTier.COMMON -> 5
            null -> 6
        }
    }
}
