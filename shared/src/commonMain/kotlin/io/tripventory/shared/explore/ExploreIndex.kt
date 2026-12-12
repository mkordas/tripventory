package io.tripventory.shared.explore

import io.tripventory.shared.domain.RarityTier
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pure, client-side Explore index over the local curated place snapshot (`EXPLORE_ARCHITECTURE.md#catalogue-index`).
 *
 * - Filtering, sorting, clustering, counting, radius (`within`) and corridor (`along`) queries
 *   execute locally with zero network calls and zero duplicate evaluators.
 * - Pre-sorted by `(prominence, id)` with precomputed Web-Mercator coordinates so 20,000 places
 *   build well under 50 ms and `query` + `nodes` complete well under 8 ms.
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
    )

    private class Entry(
        val place: ExplorePlace,
        val primary: IndexedPoint?,
        val components: List<IndexedPoint>,
        val mappable: Boolean,
        val minLat: Double,
        val maxLat: Double,
    ) {
        private var cachedFoldedName: String? = null
        private var cachedNameTokens: List<String>? = null

        val foldedName: String
            get() = cachedFoldedName ?: foldAscii(place.name).also { cachedFoldedName = it }

        val nameTokens: List<String>
            get() = cachedNameTokens ?: tokenize(foldedName).also { cachedNameTokens = it }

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
        require(cellSizeDp > 0.0) { "cellSizeDp must be positive" }
        require(minMarkerSpacingDp >= 0.0) { "minMarkerSpacingDp must be non-negative" }

        val deduped = LinkedHashMap<String, ExplorePlace>(places.size * 2)
        for (p in places) {
            deduped[p.id] = p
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
                for (cp in p.componentPoints) {
                    if (cp.isValid) {
                        list.add(IndexedPoint(cp, Geodesic.mercatorX(cp.lon), Geodesic.mercatorY(cp.lat)))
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
                val inkState = state.inkStateOf(entry.place.id)
                if (hasStatusFilter && !compiledFilter.matchesStatus(inkState)) continue
                unmappedMatched.add(entry)
                if (inkState == InkState.INKED || inkState == InkState.GO_AGAIN) unmappedBeen++
                if (inkState == InkState.WANT || inkState == InkState.GO_AGAIN) unmappedWant++
                continue
            }

            if (onlyUnmapped) continue
            if (bounds != null && entry.visibleAnchor(bounds) == null) continue
            if (hasStatic && !compiledFilter.matchesStatic(entry)) continue
            val inkState = state.inkStateOf(entry.place.id)
            if (hasStatusFilter && !compiledFilter.matchesStatus(inkState)) continue

            mappedMatched.add(entry)
            if (inkState == InkState.INKED || inkState == InkState.GO_AGAIN) mappedBeen++
            if (inkState == InkState.WANT || inkState == InkState.GO_AGAIN) mappedWant++
        }

        val mappedCounts = Counts(mappedMatched.size, mappedBeen, mappedWant)
        val unmappedCounts = Counts(unmappedMatched.size, unmappedBeen, unmappedWant)

        if (q.sort != ExploreSort.PROMINENCE) {
            sortEntries(mappedMatched, q.sort, bounds, q.origin, state)
            sortEntries(unmappedMatched, q.sort, null, q.origin, state)
        }

        val mappedIds = ArrayList<String>(mappedMatched.size).apply {
            for (e in mappedMatched) add(e.place.id)
        }
        val unmappedIds = ArrayList<String>(unmappedMatched.size).apply {
            for (e in unmappedMatched) add(e.place.id)
        }

        return if (bounds == null) {
            val combinedIds = if (q.sort == ExploreSort.PROMINENCE) {
                mergeByProminence(mappedMatched, unmappedMatched)
            } else {
                val combined = ArrayList<Entry>(mappedMatched.size + unmappedMatched.size)
                combined.addAll(mappedMatched)
                combined.addAll(unmappedMatched)
                sortEntries(combined, q.sort, null, q.origin, state)
                ArrayList<String>(combined.size).apply {
                    for (e in combined) add(e.place.id)
                }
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
    fun nodes(q: ExploreQuery, state: ExploreState, zoom: Int): List<MapNode> {
        if (q.filter.onlyUnmapped) return emptyList()
        val z = zoom.coerceIn(0, MAX_ZOOM)
        val worldDp = TILE_SIZE_DP * (1L shl z).toDouble()
        val gridDim = max(1L, (worldDp / cellSizeDp).toLong())

        val compiledFilter = CompiledFilter(q.filter)
        val hasStatic = compiledFilter.hasStaticConstraints
        val bounds = q.bounds
        val cells = HashMap<Long, MutableCell>()

        for (entry in entries) {
            if (!entry.mappable) continue
            if (hasStatic && !compiledFilter.matchesStatic(entry)) continue
            val anchor = entry.visibleAnchor(bounds) ?: continue
            val inkState = state.inkStateOf(entry.place.id)
            if (!compiledFilter.matchesStatus(inkState)) continue

            val px = anchor.mx * worldDp
            val py = anchor.my * worldDp
            val cx = floor(px / cellSizeDp).toLong().coerceIn(0L, gridDim - 1L)
            val cy = floor(py / cellSizeDp).toLong().coerceIn(0L, gridDim - 1L)
            val key = packCellKey(cx, cy)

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
                cells[key] = MutableCell(cx = cx, cy = cy, packedKey = key, members = mutableListOf(member))
            } else {
                existing.members.add(member)
            }
        }

        if (cells.isEmpty()) return emptyList()

        // Because `entries` is already sorted by (prominence, id), every cell's `members` list
        // is already sorted by (prominence, id) with `members[0]` as `topPlaceId`.
        val orderedCells = ArrayList<MutableCell>(cells.values)
        for (cell in orderedCells) {
            cell.recomputeRepresentative()
        }
        orderedCells.sortWith(compareBy<MutableCell> { it.topProminence }.thenBy { it.topId })

        // Merge colliding adjacent grid cells (including across the antimeridian) into the
        // more prominent cell so markers never hide each other across a cell boundary.
        val activeCells = HashMap<Long, MutableCell>(orderedCells.size * 2)
        for (cell in orderedCells) {
            activeCells[cell.packedKey] = cell
        }

        val minSpacingSq = minMarkerSpacingDp * minMarkerSpacingDp
        if (minSpacingSq > 0.0) {
            for (cell in orderedCells) {
                if (activeCells[cell.packedKey] !== cell) continue
                for (dx in -1L..1L) {
                    val nx = ((cell.cx + dx) % gridDim + gridDim) % gridDim
                    for (dy in -1L..1L) {
                        if (dx == 0L && dy == 0L) continue
                        val ny = cell.cy + dy
                        if (ny < 0L || ny >= gridDim) continue
                        val neighborKey = packCellKey(nx, ny)
                        val neighbor = activeCells[neighborKey] ?: continue
                        if (neighbor === cell) continue

                        if (pixelDistanceSq(cell.repPx, cell.repPy, neighbor.repPx, neighbor.repPy, worldDp) < minSpacingSq) {
                            cell.members.addAll(neighbor.members)
                            cell.members.sortWith(memberComparator)
                            cell.recomputeRepresentative()
                            activeCells.remove(neighborKey)
                        }
                    }
                }
            }
        }

        val survivingCells = orderedCells.filter { activeCells[it.packedKey] === it }
        val result = ArrayList<MapNode>(survivingCells.size)

        for (cell in survivingCells) {
            val members = cell.members
            if (members.size == 1) {
                val m = members[0]
                result.add(MapNode.Place(id = m.entry.place.id, anchor = m.anchor))
                continue
            }

            if (z >= UNCLUSTER_MIN_ZOOM && allFitWithoutOverlap(members, worldDp, minSpacingSq)) {
                for (m in members) {
                    result.add(MapNode.Place(id = m.entry.place.id, anchor = m.anchor))
                }
                continue
            }

            var been = 0
            var want = 0
            val points = ArrayList<GeoPoint>(members.size)
            val memberIds = ArrayList<String>(members.size)
            for (m in members) {
                if (m.isBeen) been++
                if (m.isWant) want++
                points.add(m.anchor)
                memberIds.add(m.entry.place.id)
            }
            val center = Geodesic.centroid(points)
            val clusterBounds = GeoBounds.fromPoints(points)
            val top = members[0]
            result.add(
                MapNode.Cluster(
                    key = "$z/${cell.cx}/${cell.cy}",
                    lat = center.lat,
                    lon = center.lon,
                    total = members.size,
                    been = been,
                    want = want,
                    topPlaceId = top.entry.place.id,
                    bounds = clusterBounds,
                    memberIds = memberIds,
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
            val inkState = state.inkStateOf(entry.place.id)
            if (!compiledFilter.matchesStatus(inkState)) continue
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
        val latMarginDeg = (radiusM / METERS_PER_DEG_LAT) + 0.1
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
     * Geodesic corridor query along a polyline [path] with half-width [halfWidthM] meters (inclusive).
     * Handles antimeridian-crossing segments via 3D unit-vector spherical arc distance.
     * Each matching place appears at most once (closest verified point to the closest segment).
     */
    fun along(path: List<GeoPoint>, halfWidthM: Double): List<Hit> {
        val validPath = path.filter { it.isValid }
        if (validPath.isEmpty() || !halfWidthM.isFinite() || halfWidthM < 0.0) return emptyList()
        if (validPath.size == 1) return within(validPath[0], halfWidthM)

        val latMarginDeg = (halfWidthM / METERS_PER_DEG_LAT) + 0.2
        var pathMinLat = Double.POSITIVE_INFINITY
        var pathMaxLat = Double.NEGATIVE_INFINITY
        for (pt in validPath) {
            if (pt.lat < pathMinLat) pathMinLat = pt.lat
            if (pt.lat > pathMaxLat) pathMaxLat = pt.lat
        }
        // Great-circle arcs between points at high latitudes can bow slightly poleward,
        // so widen the quick latitude pre-filter conservatively when span is large.
        val southFilter = (pathMinLat - latMarginDeg - 10.0).coerceAtLeast(-90.0)
        val northFilter = (pathMaxLat + latMarginDeg + 10.0).coerceAtMost(90.0)

        val hits = ArrayList<Hit>()
        for (entry in entries) {
            if (!entry.mappable) continue
            if (entry.maxLat < southFilter || entry.minLat > northFilter) continue

            var bestDist = Double.POSITIVE_INFINITY
            var bestPoint: GeoPoint? = null
            var bestPathPoint: GeoPoint? = null

            entry.forEachPoint { pt ->
                for (i in 0 until validPath.lastIndex) {
                    val (closestOnSeg, dist) = Geodesic.closestPointOnSegment(pt, validPath[i], validPath[i + 1])
                    if (dist < bestDist) {
                        bestDist = dist
                        bestPoint = pt
                        bestPathPoint = closestOnSeg
                    }
                }
            }

            val matched = bestPoint
            val from = bestPathPoint
            if (matched != null && from != null && bestDist <= halfWidthM) {
                hits.add(
                    Hit(
                        placeId = entry.place.id,
                        distanceMeters = bestDist,
                        initialBearingDegrees = Geodesic.initialBearingDegrees(from, matched),
                        matchedPoint = matched,
                    )
                )
            }
        }
        hits.sortWith(compareBy<Hit> { it.distanceMeters }.thenBy { it.placeId })
        return hits
    }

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
            out.add(ComponentMarker(placeId = entry.place.id, componentIndex = i, point = comp.point))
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
                        val pt = e.visibleAnchor(bounds)?.point
                        dists[e.place.id] = if (pt != null) Geodesic.distanceMeters(validOrigin, pt) else Double.POSITIVE_INFINITY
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
        val packedKey: Long,
        val members: MutableList<CellMember>,
    ) {
        var topProminence: Int = 0
        var topId: String = ""
        var repPx: Double = 0.0
        var repPy: Double = 0.0

        fun recomputeRepresentative() {
            val top = members[0]
            topProminence = top.entry.place.prominence
            topId = top.entry.place.id
            // Use the top member's pixel coordinates as the stable representative for collision checks.
            repPx = top.px
            repPy = top.py
        }
    }

    private fun mergeByProminence(
        a: List<Entry>,
        b: List<Entry>,
    ): List<String> {
        if (b.isEmpty()) return ArrayList<String>(a.size).apply { for (e in a) add(e.place.id) }
        if (a.isEmpty()) return ArrayList<String>(b.size).apply { for (e in b) add(e.place.id) }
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
        val queryTokens = filter.queryText?.let { tokenize(foldAscii(it)) }?.takeIf { it.isNotEmpty() }

        val hasStaticConstraints: Boolean =
            unescoKinds.isNotEmpty() ||
                categories.isNotEmpty() ||
                rarities.isNotEmpty() ||
                setCodes.isNotEmpty() ||
                countries.isNotEmpty() ||
                continents.isNotEmpty() ||
                autoVisitModes.isNotEmpty() ||
                queryTokens != null

        fun matchesStatic(entry: Entry): Boolean {
            if (!hasStaticConstraints) return true
            val p = entry.place
            if (unescoKinds.isNotEmpty() && (p.unescoKind == null || p.unescoKind !in unescoKinds)) return false
            if (categories.isNotEmpty() && (p.categoryCode == null || p.categoryCode.trim().uppercase() !in categories)) return false
            if (rarities.isNotEmpty() && (p.rarity == null || p.rarity !in rarities)) return false
            if (setCodes.isNotEmpty() && p.setCodes.none { it.trim().uppercase() in setCodes }) return false
            if (countries.isNotEmpty() && p.countryIso3.none { it.trim().uppercase() in countries }) return false
            if (continents.isNotEmpty() && p.continentCodes.none { it.trim().uppercase() in continents }) return false
            if (autoVisitModes.isNotEmpty() && p.autoVisit !in autoVisitModes) return false
            if (queryTokens != null && !matchesText(entry, queryTokens)) return false
            return true
        }

        fun matchesStatus(inkState: InkState): Boolean = when (status) {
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
                if (!hitName && !hitCountry) return false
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
        private const val METERS_PER_DEG_LAT: Double = 111_320.0

        private val entryProminenceComparator = Comparator<Entry> { a, b ->
            val pCmp = a.place.prominence.compareTo(b.place.prominence)
            if (pCmp != 0) pCmp else a.place.id.compareTo(b.place.id)
        }

        private val memberComparator = Comparator<CellMember> { a, b ->
            val pCmp = a.entry.place.prominence.compareTo(b.entry.place.prominence)
            if (pCmp != 0) pCmp else a.entry.place.id.compareTo(b.entry.place.id)
        }

        private fun packCellKey(cx: Long, cy: Long): Long = (cx shl 28) or cy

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

        private fun foldAscii(raw: String): String {
            val sb = StringBuilder(raw.length)
            for (ch in raw.lowercase()) {
                sb.append(
                    when (ch) {
                        'á', 'à', 'â', 'ä', 'ã', 'å', 'ą', 'ā' -> 'a'
                        'ć', 'č', 'ç' -> 'c'
                        'ď', 'đ' -> 'd'
                        'é', 'è', 'ê', 'ë', 'ę', 'ě', 'ē' -> 'e'
                        'í', 'ì', 'î', 'ï', 'ī' -> 'i'
                        'ł' -> 'l'
                        'ń', 'ñ', 'ň' -> 'n'
                        'ó', 'ò', 'ô', 'ö', 'õ', 'ø', 'ō' -> 'o'
                        'ř' -> 'r'
                        'ś', 'š', 'ş' -> 's'
                        'ť' -> 't'
                        'ú', 'ù', 'û', 'ü', 'ů', 'ū' -> 'u'
                        'ý', 'ÿ' -> 'y'
                        'ź', 'ż', 'ž' -> 'z'
                        else -> ch
                    }
                )
            }
            return sb.toString()
        }

        private fun tokenize(folded: String): List<String> {
            val tokens = ArrayList<String>()
            var start = -1
            for (i in folded.indices) {
                val c = folded[i]
                if (c.isLetterOrDigit()) {
                    if (start < 0) start = i
                } else if (start >= 0) {
                    tokens.add(folded.substring(start, i))
                    start = -1
                }
            }
            if (start >= 0) tokens.add(folded.substring(start))
            return tokens
        }
    }
}
