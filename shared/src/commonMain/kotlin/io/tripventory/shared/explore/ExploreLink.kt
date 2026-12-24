package io.tripventory.shared.explore

import io.tripventory.shared.api.DetourWorthiness
import io.tripventory.shared.api.SightRanking
import io.tripventory.shared.api.SightScoreDimension
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.journey.GpxCodec
import io.tripventory.shared.journey.GpxWaypoint
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.math.pow
import kotlin.math.round

/**
 * Public, stateless Explore area link carrying only an explicit map camera and public catalogue filters.
 *
 * Private visit status, Dream Map / Want state, personal place ID lists (Hunts), account IDs, and
 * device location metadata are never encoded in a public area link.
 */
data class ExploreAreaLink(
    val center: GeoPoint,
    val zoom: Double,
    val filter: ExploreFilter = ExploreFilter(),
    val sort: ExploreSort = ExploreSort.PROMINENCE,
) {
    init {
        require(center.isValid) { "Area link center must be a valid WGS-84 coordinate" }
        require(zoom.isFinite() && zoom in ExploreLinkCodec.MIN_ZOOM..ExploreLinkCodec.MAX_ZOOM) {
            "Area link zoom must be between ${ExploreLinkCodec.MIN_ZOOM} and ${ExploreLinkCodec.MAX_ZOOM}"
        }
    }
}

/** Result of building a public Explore area link with privacy guards enforced. */
sealed interface ExploreAreaLinkBuildResult {
    data class Ready(
        val link: ExploreAreaLink,
        val hash: String,
        val url: String?,
        val strippedPrivateCriteria: Boolean,
    ) : ExploreAreaLinkBuildResult

    /** Returned when the map centre came from device location and the user has not explicitly confirmed sharing it. */
    data object RequiresLocationCenterConfirmation : ExploreAreaLinkBuildResult

    /** Returned when camera coordinates or zoom are invalid. */
    data object InvalidCamera : ExploreAreaLinkBuildResult

    /** The resulting link cannot be parsed within the public length bound. */
    data object TooLong : ExploreAreaLinkBuildResult
}

/** Codec and strict validator for public Explore area links (`#/explore?lat=...&lon=...&z=...`). */
object ExploreLinkCodec {
    const val MIN_ZOOM: Double = 1.0
    const val MAX_ZOOM: Double = 20.0
    const val MAX_LINK_LENGTH: Int = 2048
    const val MAX_PARAMS: Int = 32
    const val MAX_FACET_VALUES: Int = 20
    const val MAX_QUERY_TEXT_LENGTH: Int = 120

    private val iso3Pattern = Regex("^[A-Z]{3}$")
    private val continentPattern = Regex("^[A-Z]{2}$")
    private val codePattern = Regex("^[A-Z0-9_]{1,48}$")
    private val safeOriginPattern = Regex("^https?://[A-Za-z0-9.-]+(?::[0-9]{1,5})?(?:/[A-Za-z0-9._~/-]*)?$")
    private val forbiddenSchemes = listOf("javascript:", "data:", "vbscript:", "file:")
    private const val HEX = "0123456789ABCDEF"

    /** True when the active filter or sort includes user-specific criteria that will be stripped from a public link. */
    fun hasPrivateCriteria(filter: ExploreFilter, sort: ExploreSort): Boolean =
        filter.status != ExploreStatusFilter.ALL ||
            filter.ids.isNotEmpty() ||
            filter.autoVisitModes.isNotEmpty() ||
            sort == ExploreSort.DATE_INKED ||
            sort == ExploreSort.DATE_WANTED

    /** Removes all private/personal criteria and normalizes public catalogue filters to safe bounds. */
    fun sanitizeFilter(filter: ExploreFilter): ExploreFilter {
        val cleanQuery = filter.queryText
            ?.let(::stripControlChars)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.take(MAX_QUERY_TEXT_LENGTH)
        val cleanMinScore = filter.minimumScoreHundredths?.takeIf { it in 0..1000 }
        val cleanDimension = filter.minimumScoreDimension?.takeIf { cleanMinScore != null }
        val cleanTop = filter.topScoreCount?.takeIf { it in SightRanking.supportedSizes }
        val cleanMonth = filter.bestInMonth?.takeIf { it in 1..12 }
        return ExploreFilter(
            status = ExploreStatusFilter.ALL,
            unescoKinds = filter.unescoKinds,
            categories = filter.categories.map { it.trim().uppercase() }
                .filter { codePattern.matches(it) }.sorted().take(MAX_FACET_VALUES).toSet(),
            rarities = filter.rarities,
            setCodes = filter.setCodes.map { it.trim().uppercase() }
                .filter { codePattern.matches(it) }.sorted().take(MAX_FACET_VALUES).toSet(),
            countryIso3 = filter.countryIso3.map { it.trim().uppercase() }
                .filter { iso3Pattern.matches(it) }.sorted().take(MAX_FACET_VALUES).toSet(),
            continentCodes = filter.continentCodes.map { it.trim().uppercase() }
                .filter { continentPattern.matches(it) }.sorted().take(MAX_FACET_VALUES).toSet(),
            queryText = cleanQuery,
            autoVisitModes = emptySet(),
            onlyUnmapped = false,
            minimumScoreHundredths = cleanMinScore,
            minimumScoreDimension = cleanDimension,
            topScoreCount = cleanTop,
            ids = emptySet(),
            bestInMonth = cleanMonth,
            detourLevels = filter.detourLevels,
            stepFreeOnly = filter.stepFreeOnly,
            excludeHighCrowdRisk = filter.excludeHighCrowdRisk,
        )
    }

    /** Strips personal-history sort orders (`DATE_INKED`, `DATE_WANTED`) to the public default. */
    fun sanitizeSort(sort: ExploreSort): ExploreSort = when (sort) {
        ExploreSort.DATE_INKED, ExploreSort.DATE_WANTED -> ExploreSort.PROMINENCE
        else -> sort
    }

    /**
     * Builds a public Explore area link, enforcing deliberate confirmation whenever the map centre
     * was derived from device location.
     */
    fun build(
        center: GeoPoint,
        zoom: Double,
        filter: ExploreFilter = ExploreFilter(),
        sort: ExploreSort = ExploreSort.PROMINENCE,
        isLocationDerivedCenter: Boolean = false,
        locationCenterConfirmed: Boolean = false,
        webBaseUrl: String? = null,
    ): ExploreAreaLinkBuildResult {
        if (!center.isValid || !zoom.isFinite() || zoom !in MIN_ZOOM..MAX_ZOOM) {
            return ExploreAreaLinkBuildResult.InvalidCamera
        }
        if (isLocationDerivedCenter && !locationCenterConfirmed) {
            return ExploreAreaLinkBuildResult.RequiresLocationCenterConfirmation
        }
        val cleanFilter = sanitizeFilter(filter)
        val cleanSort = sanitizeSort(sort)
        val link = ExploreAreaLink(
            center = center.normalized(),
            zoom = zoom,
            filter = cleanFilter,
            sort = cleanSort,
        )
        val hash = encodeHash(link)
        val normalizedOrigin = webBaseUrl?.trim()?.trimEnd('/')?.takeIf { safeOriginPattern.matches(it) }
        val url = normalizedOrigin?.let { "$it/$hash" }
        if ((url ?: hash).length > MAX_LINK_LENGTH) return ExploreAreaLinkBuildResult.TooLong
        return ExploreAreaLinkBuildResult.Ready(
            link = link,
            hash = hash,
            url = url,
            strippedPrivateCriteria = hasPrivateCriteria(filter, sort),
        )
    }

    /** Encodes [link] as an app route hash (`#/explore?lat=...&lon=...&z=...`). */
    fun encodeHash(link: ExploreAreaLink): String = "#/explore?${encodeQuery(link)}"

    /** Encodes [link] as a deterministic public query string (no leading `?`). */
    fun encodeQuery(link: ExploreAreaLink): String {
        val cleanFilter = sanitizeFilter(link.filter)
        val cleanSort = sanitizeSort(link.sort)
        val params = ArrayList<Pair<String, String>>()
        params += "lat" to GpxCodec.formatCoordinate(link.center.lat, 5)
        params += "lon" to GpxCodec.formatCoordinate(Geodesic.normalizeLon(link.center.lon), 5)
        params += "z" to GpxCodec.formatCoordinate(link.zoom, 2)
        if (cleanFilter.unescoKinds.isNotEmpty()) {
            params += "unesco" to cleanFilter.unescoKinds.map { it.name }.sorted().joinToString(",")
        }
        if (cleanFilter.categories.isNotEmpty()) {
            params += "cat" to cleanFilter.categories.sorted().joinToString(",")
        }
        if (cleanFilter.rarities.isNotEmpty()) {
            params += "rarity" to cleanFilter.rarities.map { it.name }.sorted().joinToString(",")
        }
        if (cleanFilter.setCodes.isNotEmpty()) {
            params += "set" to cleanFilter.setCodes.sorted().joinToString(",")
        }
        if (cleanFilter.countryIso3.isNotEmpty()) {
            params += "country" to cleanFilter.countryIso3.sorted().joinToString(",")
        }
        if (cleanFilter.continentCodes.isNotEmpty()) {
            params += "continent" to cleanFilter.continentCodes.sorted().joinToString(",")
        }
        cleanFilter.queryText?.let { q ->
            params += "q" to percentEncode(q)
        }
        cleanFilter.minimumScoreHundredths?.let { score ->
            params += "minScore" to score.toString()
            cleanFilter.minimumScoreDimension?.let { dim ->
                params += "scoreDim" to dim.name
            }
        }
        cleanFilter.topScoreCount?.let { top ->
            params += "top" to top.toString()
        }
        cleanFilter.bestInMonth?.let { month ->
            params += "month" to month.toString()
        }
        if (cleanFilter.detourLevels.isNotEmpty()) {
            params += "detour" to cleanFilter.detourLevels.map { it.name }.sorted().joinToString(",")
        }
        if (cleanFilter.stepFreeOnly) {
            params += "stepFree" to "1"
        }
        if (cleanFilter.excludeHighCrowdRisk) {
            params += "noCrowds" to "1"
        }
        if (cleanSort != ExploreSort.PROMINENCE) {
            params += "sort" to cleanSort.name
        }
        return params.joinToString("&") { (k, v) -> "$k=$v" }
    }

    /**
     * Parses a public area link from a full URL, hash (`#/explore?...`), or query string (`lat=...&lon=...&z=...`).
     * Returns `null` on oversized, malformed, out-of-range, or injection-tainted input.
     * Unknown or private query keys (e.g. `status`, `ids`, `userId`, `token`) are silently ignored.
     */
    fun parse(raw: String): ExploreAreaLink? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_LINK_LENGTH) return null
        if (containsControlChars(trimmed)) return null
        val lower = trimmed.lowercase()
        if (forbiddenSchemes.any { lower.startsWith(it) || lower.contains("#$it") }) return null

        val query = extractQuery(trimmed) ?: return null
        return parseQuery(query)
    }

    /** Parses only the query portion (`lat=...&lon=...&z=...`) of an Explore area link. */
    fun parseQuery(query: String): ExploreAreaLink? {
        if (query.isEmpty() || query.length > MAX_LINK_LENGTH || containsControlChars(query)) return null
        val pairs = query.split('&').filter { it.isNotEmpty() }
        if (pairs.isEmpty() || pairs.size > MAX_PARAMS) return null

        var lat: Double? = null
        var lon: Double? = null
        var zoom: Double? = null
        val unescoKinds = LinkedHashSet<UnescoKind>()
        val categories = LinkedHashSet<String>()
        val rarities = LinkedHashSet<RarityTier>()
        val setCodes = LinkedHashSet<String>()
        val countries = LinkedHashSet<String>()
        val continents = LinkedHashSet<String>()
        var queryText: String? = null
        var minScore: Int? = null
        var scoreDim: SightScoreDimension? = null
        var topScore: Int? = null
        var bestInMonth: Int? = null
        val detourLevels = LinkedHashSet<DetourWorthiness>()
        var stepFree = false
        var noCrowds = false
        var sort = ExploreSort.PROMINENCE

        for (pair in pairs) {
            val eq = pair.indexOf('=')
            if (eq <= 0) return null
            val key = pair.substring(0, eq)
            val rawValue = pair.substring(eq + 1)
            when (key) {
                "lat" -> {
                    if (lat != null) return null
                    val parsed = rawValue.toDoubleOrNull()?.takeIf { it.isFinite() && it in -90.0..90.0 } ?: return null
                    lat = parsed
                }
                "lon" -> {
                    if (lon != null) return null
                    val parsed = rawValue.toDoubleOrNull()?.takeIf { it.isFinite() && it in -180.0..180.0 } ?: return null
                    lon = parsed
                }
                "z" -> {
                    if (zoom != null) return null
                    val parsed = rawValue.toDoubleOrNull()?.takeIf { it.isFinite() && it in MIN_ZOOM..MAX_ZOOM } ?: return null
                    zoom = parsed
                }
                "unesco" -> {
                    val items = splitFacet(rawValue) ?: return null
                    for (item in items) {
                        val kind = UnescoKind.entries.firstOrNull { it.name.equals(item, ignoreCase = true) } ?: return null
                        unescoKinds += kind
                    }
                }
                "cat" -> {
                    val items = splitFacet(rawValue) ?: return null
                    for (item in items) {
                        val code = item.uppercase()
                        if (!codePattern.matches(code)) return null
                        categories += code
                    }
                }
                "rarity" -> {
                    val items = splitFacet(rawValue) ?: return null
                    for (item in items) {
                        val tier = RarityTier.entries.firstOrNull { it.name.equals(item, ignoreCase = true) } ?: return null
                        rarities += tier
                    }
                }
                "set" -> {
                    val items = splitFacet(rawValue) ?: return null
                    for (item in items) {
                        val code = item.uppercase()
                        if (!codePattern.matches(code)) return null
                        setCodes += code
                    }
                }
                "country" -> {
                    val items = splitFacet(rawValue) ?: return null
                    for (item in items) {
                        val code = item.uppercase()
                        if (!iso3Pattern.matches(code)) return null
                        countries += code
                    }
                }
                "continent" -> {
                    val items = splitFacet(rawValue) ?: return null
                    for (item in items) {
                        val code = item.uppercase()
                        if (!continentPattern.matches(code)) return null
                        continents += code
                    }
                }
                "q" -> {
                    if (queryText != null) return null
                    val decoded = percentDecode(rawValue) ?: return null
                    if (containsControlChars(decoded) || decoded.length > MAX_QUERY_TEXT_LENGTH) return null
                    val trimmedText = decoded.trim()
                    if (trimmedText.isEmpty()) return null
                    queryText = trimmedText
                }
                "minScore" -> {
                    if (minScore != null) return null
                    minScore = rawValue.toIntOrNull()?.takeIf { it in 0..1000 } ?: return null
                }
                "scoreDim" -> {
                    if (scoreDim != null) return null
                    scoreDim = SightScoreDimension.entries.firstOrNull { it.name.equals(rawValue, ignoreCase = true) } ?: return null
                }
                "top" -> {
                    if (topScore != null) return null
                    topScore = rawValue.toIntOrNull()?.takeIf { it in SightRanking.supportedSizes } ?: return null
                }
                "month" -> {
                    if (bestInMonth != null) return null
                    bestInMonth = rawValue.toIntOrNull()?.takeIf { it in 1..12 } ?: return null
                }
                "detour" -> {
                    val items = splitFacet(rawValue) ?: return null
                    for (item in items) {
                        val level = DetourWorthiness.entries.firstOrNull { it.name.equals(item, ignoreCase = true) } ?: return null
                        detourLevels += level
                    }
                }
                "stepFree" -> {
                    stepFree = when (rawValue) {
                        "1", "true" -> true
                        "0", "false" -> false
                        else -> return null
                    }
                }
                "noCrowds" -> {
                    noCrowds = when (rawValue) {
                        "1", "true" -> true
                        "0", "false" -> false
                        else -> return null
                    }
                }
                "sort" -> {
                    val parsed = ExploreSort.entries.firstOrNull { it.name.equals(rawValue, ignoreCase = true) } ?: return null
                    // Personal sort values are never honored from public links.
                    sort = sanitizeSort(parsed)
                }
                // Unknown or private parameters (status, ids, userId, account, token, want, been, origin, etc.)
                // are intentionally ignored so public links can never inject or reflect private state.
                else -> Unit
            }
        }

        val finalLat = lat ?: return null
        val finalLon = lon ?: return null
        val finalZoom = zoom ?: return null
        val filter = sanitizeFilter(
            ExploreFilter(
                status = ExploreStatusFilter.ALL,
                unescoKinds = unescoKinds,
                categories = categories,
                rarities = rarities,
                setCodes = setCodes,
                countryIso3 = countries,
                continentCodes = continents,
                queryText = queryText,
                minimumScoreHundredths = minScore,
                minimumScoreDimension = scoreDim.takeIf { minScore != null },
                topScoreCount = topScore,
                bestInMonth = bestInMonth,
                detourLevels = detourLevels,
                stepFreeOnly = stepFree,
                excludeHighCrowdRisk = noCrowds,
            )
        )
        return ExploreAreaLink(
            center = GeoPoint(finalLat, finalLon).normalized(),
            zoom = finalZoom,
            filter = filter,
            sort = sort,
        )
    }

    private fun extractQuery(input: String): String? {
        val fragment = when {
            input.startsWith("http://", ignoreCase = true) || input.startsWith("https://", ignoreCase = true) -> {
                val hashIdx = input.indexOf('#')
                if (hashIdx < 0) return null
                input.substring(hashIdx + 1)
            }
            input.startsWith("#") -> input.removePrefix("#")
            input.startsWith("/") -> input
            else -> return input.removePrefix("?")
        }
        val path = fragment.substringBefore('?').trim('/')
        val query = fragment.substringAfter('?', "")
        if (query.isEmpty()) return null
        val segments = path.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty() || !segments[0].equals("explore", ignoreCase = true)) return null
        if (segments.size > 2) return null
        if (segments.size == 2 && !segments[1].equals("map", ignoreCase = true)) return null
        return query
    }

    private fun splitFacet(raw: String): List<String>? {
        if (raw.isEmpty()) return null
        val parts = raw.split(',')
        if (parts.size > MAX_FACET_VALUES || parts.any { it.isEmpty() }) return null
        return parts
    }

    private fun containsControlChars(text: String): Boolean =
        text.any { it.code < 0x20 || it.code == 0x7F }

    private fun stripControlChars(text: String): String =
        text.filterNot { it.code < 0x20 || it.code == 0x7F }

    internal fun percentEncode(text: String): String = buildString {
        for (byte in text.encodeToByteArray()) {
            val c = byte.toInt() and 0xFF
            val unreserved = c in 'A'.code..'Z'.code || c in 'a'.code..'z'.code || c in '0'.code..'9'.code ||
                c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code
            if (unreserved) append(c.toChar()) else append('%').append(HEX[c shr 4]).append(HEX[c and 0xF])
        }
    }

    internal fun percentDecode(encoded: String): String? {
        val out = ArrayList<Byte>(encoded.length)
        var i = 0
        while (i < encoded.length) {
            val ch = encoded[i]
            if (ch == '%') {
                if (i + 2 >= encoded.length) return null
                val hi = hexDigit(encoded[i + 1]) ?: return null
                val lo = hexDigit(encoded[i + 2]) ?: return null
                out += ((hi shl 4) or lo).toByte()
                i += 3
            } else if (ch == '+') {
                out += ' '.code.toByte()
                i++
            } else {
                for (b in ch.toString().encodeToByteArray()) out += b
                i++
            }
        }
        return runCatching { out.toByteArray().decodeToString(throwOnInvalidSequence = true) }.getOrNull()
    }

    private fun hexDigit(c: Char): Int? = when (c) {
        in '0'..'9' -> c - '0'
        in 'A'..'F' -> c - 'A' + 10
        in 'a'..'f' -> c - 'a' + 10
        else -> null
    }
}

/** Supported local export formats for Dream Map / Been places (never hosted). */
enum class ExploreExportFormat(val extension: String, val mimeType: String) {
    GPX("gpx", "application/gpx+xml"),
    KML("kml", "application/vnd.google-earth.kml+xml"),
    GEOJSON("geojson", "application/geo+json"),
}

/** Which personal place subset to include in a local export. */
enum class ExploreExportScope(val fileSlug: String) {
    /** Places with an active open Want (`WANT` or `GO_AGAIN`). */
    DREAM_MAP("dream-map"),
    /** Collected places (`INKED` or `GO_AGAIN`). */
    BEEN("been"),
    /** Union of Dream Map and Been places. */
    BOTH("atlas-places"),
}

/** Privacy and format options for local Dream Map / Been export. */
data class ExploreExportOptions(
    val scope: ExploreExportScope = ExploreExportScope.DREAM_MAP,
    val format: ExploreExportFormat = ExploreExportFormat.GPX,
    val includeStatus: Boolean = true,
    /** Dates are excluded by default so exports do not leak personal travel timelines unless opted in. */
    val includeDates: Boolean = false,
    /** When true, coordinates are rounded to 2 decimal places (~1.1 km) instead of exact 6 decimals. */
    val approximateCoordinates: Boolean = false,
) {
    val coordinateDecimals: Int get() = if (approximateCoordinates) 2 else 6
}

/** One sanitized place entry in a local export file (carries no account, user, or internal evidence IDs). */
data class ExploreExportPlace(
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val categoryCode: String? = null,
    val unescoKind: UnescoKind? = null,
    val countries: List<String> = emptyList(),
    val status: String? = null,
    val wantedOn: String? = null,
    val inkedOn: String? = null,
)

/** Collected mappable places plus an honest count of unmapped places skipped from geometry export. */
data class ExploreExportCollection(
    val places: List<ExploreExportPlace>,
    val skippedUnmappedCount: Int,
)

/** Ready-to-preview local export artifact; writing only happens after explicit user handoff. */
data class ExploreExportPreview(
    val fileName: String,
    val mimeType: String,
    val format: ExploreExportFormat,
    val scope: ExploreExportScope,
    val exportedCount: Int,
    val skippedUnmappedCount: Int,
    val content: String,
    val previewSnippet: String,
)

/** Local-only GPX 1.1, KML 2.2, and RFC 7946 GeoJSON serializer and roundtrip parser. */
object ExploreExportCodec {
    const val MAX_EXPORT_PLACES: Int = 10_000
    const val MAX_IMPORT_CHARS: Int = 5_000_000
    private const val PREVIEW_MAX_LINES: Int = 20
    private const val PREVIEW_MAX_CHARS: Int = 1_200

    private val prettyJson = Json { prettyPrint = true }
    private val kmlPlacemarkTag = Regex("""<Placemark\b[^>]*>([\s\S]*?)</Placemark>""", RegexOption.IGNORE_CASE)
    private val kmlNameTag = Regex("""<name>\s*([^<]*?)\s*</name>""", RegexOption.IGNORE_CASE)
    private val kmlDescTag = Regex("""<description>\s*([^<]*?)\s*</description>""", RegexOption.IGNORE_CASE)
    private val kmlCoordsTag = Regex("""<coordinates>\s*([^<]*?)\s*</coordinates>""", RegexOption.IGNORE_CASE)

    /** Collects places matching [options.scope] from the caller's account-scoped [state] and [places]. */
    fun collectPlaces(
        places: List<ExplorePlace>,
        state: ExploreState,
        options: ExploreExportOptions,
    ): ExploreExportCollection {
        val sorted = places.sortedWith(
            compareBy<ExplorePlace> { it.prominence }
                .thenBy { it.name.lowercase() }
                .thenBy { it.id }
        )
        val out = ArrayList<ExploreExportPlace>()
        var skippedUnmapped = 0
        for (place in sorted) {
            val projection = state.project(place.id)
            val included = when (options.scope) {
                ExploreExportScope.DREAM_MAP -> projection.inkState == InkState.WANT || projection.inkState == InkState.GO_AGAIN
                ExploreExportScope.BEEN -> projection.inkState == InkState.INKED || projection.inkState == InkState.GO_AGAIN
                ExploreExportScope.BOTH -> projection.inkState != InkState.GHOST
            }
            if (!included) continue
            val point = place.primaryPoint ?: place.componentPoints.firstOrNull { it.isValid }
            if (point == null) {
                skippedUnmapped++
                continue
            }
            if (out.size >= MAX_EXPORT_PLACES) break
            val decimals = options.coordinateDecimals
            val normalized = point.normalized()
            val statusLabel = if (options.includeStatus) {
                when (projection.inkState) {
                    InkState.WANT -> "WANT"
                    InkState.INKED -> "BEEN"
                    InkState.GO_AGAIN -> "GO_AGAIN"
                    InkState.GHOST -> null
                }
            } else null
            out += ExploreExportPlace(
                name = sanitizeText(place.name),
                latitude = roundToDecimals(normalized.lat, decimals),
                longitude = roundToDecimals(normalized.lon, decimals),
                categoryCode = place.categoryCode?.trim()?.takeIf { it.isNotEmpty() },
                unescoKind = place.unescoKind,
                countries = place.countryIso3.map { it.trim().uppercase() }.filter { it.isNotEmpty() }.distinct(),
                status = statusLabel,
                wantedOn = if (options.includeDates) projection.openWantedOn?.toString() else null,
                inkedOn = if (options.includeDates) projection.latestInkedDate?.toString() else null,
            )
        }
        return ExploreExportCollection(places = out, skippedUnmappedCount = skippedUnmapped)
    }

    /** Generates a complete local export preview (no file is written or uploaded). */
    fun buildExport(
        places: List<ExplorePlace>,
        state: ExploreState,
        options: ExploreExportOptions,
        title: String = defaultDocumentTitle(options.scope),
    ): ExploreExportPreview {
        val collection = collectPlaces(places, state, options)
        val content = serialize(collection.places, options.format, title, options.coordinateDecimals)
        val fileName = "tripventory-${options.scope.fileSlug}.${options.format.extension}"
        return ExploreExportPreview(
            fileName = fileName,
            mimeType = options.format.mimeType,
            format = options.format,
            scope = options.scope,
            exportedCount = collection.places.size,
            skippedUnmappedCount = collection.skippedUnmappedCount,
            content = content,
            previewSnippet = buildPreviewSnippet(content),
        )
    }

    fun defaultDocumentTitle(scope: ExploreExportScope): String = when (scope) {
        ExploreExportScope.DREAM_MAP -> "Tripventory Dream Map"
        ExploreExportScope.BEEN -> "Tripventory Been Places"
        ExploreExportScope.BOTH -> "Tripventory Dream Map & Been"
    }

    fun serialize(
        places: List<ExploreExportPlace>,
        format: ExploreExportFormat,
        title: String,
        decimals: Int = 6,
    ): String {
        require(places.size <= MAX_EXPORT_PLACES) { "Too many places to export (max $MAX_EXPORT_PLACES)" }
        require(decimals in 0..6) { "Coordinate decimals must be between 0 and 6" }
        return when (format) {
            ExploreExportFormat.GPX -> writeGpx(title, places, decimals)
            ExploreExportFormat.KML -> writeKml(title, places, decimals)
            ExploreExportFormat.GEOJSON -> writeGeoJson(title, places, decimals)
        }
    }

    /** GPX 1.1 waypoints serialized via [GpxCodec.writeWaypoints]. */
    fun writeGpx(title: String, places: List<ExploreExportPlace>, decimals: Int = 6): String {
        val waypoints = places.map { place ->
            GpxWaypoint(
                latitude = place.latitude,
                longitude = place.longitude,
                name = place.name,
                description = buildDescription(place),
                type = place.status ?: place.categoryCode,
                symbol = place.unescoKind?.name,
            )
        }
        return GpxCodec.writeWaypoints(name = sanitizeText(title), waypoints = waypoints, decimals = decimals)
    }

    /** Roundtrip parser for GPX 1.1 waypoint exports, delegating XML safety to [GpxCodec.parseWaypoints]. */
    fun parseGpx(xml: String, maxChars: Int = MAX_IMPORT_CHARS): List<ExploreExportPlace> =
        GpxCodec.parseWaypoints(xml, maxChars).waypoints.map { wp ->
            val parsedMeta = parseDescription(wp.description)
            ExploreExportPlace(
                name = wp.name,
                latitude = wp.latitude,
                longitude = wp.longitude,
                categoryCode = parsedMeta.categoryCode,
                unescoKind = wp.symbol?.let { sym -> UnescoKind.entries.firstOrNull { it.name == sym } } ?: parsedMeta.unescoKind,
                countries = parsedMeta.countries,
                status = wp.type?.takeIf { it in setOf("WANT", "BEEN", "GO_AGAIN") } ?: parsedMeta.status,
                wantedOn = parsedMeta.wantedOn,
                inkedOn = parsedMeta.inkedOn,
            )
        }

    /** KML 2.2 document with safe XML escaping and WGS-84 `lon,lat` coordinate ordering. */
    fun writeKml(title: String, places: List<ExploreExportPlace>, decimals: Int = 6): String {
        require(places.size <= MAX_EXPORT_PLACES) { "Too many places to export (max $MAX_EXPORT_PLACES)" }
        return buildString {
            append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
            append("""<kml xmlns="http://www.opengis.net/kml/2.2">""").append('\n')
            append("  <Document>\n")
            append("    <name>").append(GpxCodec.escapeXml(sanitizeText(title))).append("</name>\n")
            for (place in places) {
                requireValidCoordinates(place.latitude, place.longitude)
                append("    <Placemark>\n")
                append("      <name>").append(GpxCodec.escapeXml(place.name)).append("</name>\n")
                buildDescription(place)?.let { desc ->
                    append("      <description>").append(GpxCodec.escapeXml(desc)).append("</description>\n")
                }
                append("      <Point><coordinates>")
                    .append(GpxCodec.formatCoordinate(place.longitude, decimals))
                    .append(',')
                    .append(GpxCodec.formatCoordinate(place.latitude, decimals))
                    .append("</coordinates></Point>\n")
                append("    </Placemark>\n")
            }
            append("  </Document>\n</kml>\n")
        }
    }

    /** Roundtrip parser for KML 2.2 Placemarks, refusing DTD/ENTITY payloads and oversized XML. */
    fun parseKml(xml: String, maxChars: Int = MAX_IMPORT_CHARS): List<ExploreExportPlace> {
        require(xml.length <= maxChars) { "The KML file exceeds the maximum supported size" }
        require(!xml.contains("<!DOCTYPE", ignoreCase = true) && !xml.contains("<!ENTITY", ignoreCase = true)) {
            "KML files with a DOCTYPE or ENTITY are not accepted"
        }
        require(Regex("""<(?:[A-Za-z_][\w.-]*:)?kml\b""", RegexOption.IGNORE_CASE).containsMatchIn(xml)) {
            "Not a KML file"
        }
        val out = ArrayList<ExploreExportPlace>()
        for (match in kmlPlacemarkTag.findAll(xml)) {
            val body = match.groupValues[1]
            val coordsRaw = kmlCoordsTag.find(body)?.groupValues?.get(1)?.trim() ?: continue
            val parts = coordsRaw.split(',')
            if (parts.size < 2) continue
            val lon = parts[0].trim().toDoubleOrNull() ?: continue
            val lat = parts[1].trim().toDoubleOrNull() ?: continue
            if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) continue
            val name = kmlNameTag.find(body)?.groupValues?.get(1)?.let(GpxCodec::unescapeXml).orEmpty()
            val desc = kmlDescTag.find(body)?.groupValues?.get(1)?.let(GpxCodec::unescapeXml)
            val meta = parseDescription(desc)
            require(out.size < MAX_EXPORT_PLACES) { "Too many placemarks in KML" }
            out += ExploreExportPlace(
                name = name,
                latitude = lat,
                longitude = lon,
                categoryCode = meta.categoryCode,
                unescoKind = meta.unescoKind,
                countries = meta.countries,
                status = meta.status,
                wantedOn = meta.wantedOn,
                inkedOn = meta.inkedOn,
            )
        }
        return out
    }

    /** RFC 7946 GeoJSON FeatureCollection serialized safely via `kotlinx.serialization.json`. */
    fun writeGeoJson(title: String, places: List<ExploreExportPlace>, decimals: Int = 6): String {
        require(places.size <= MAX_EXPORT_PLACES) { "Too many places to export (max $MAX_EXPORT_PLACES)" }
        val root = buildJsonObject {
            put("type", "FeatureCollection")
            put("name", sanitizeText(title))
            put(
                "features",
                buildJsonArray {
                    for (place in places) {
                        requireValidCoordinates(place.latitude, place.longitude)
                        val lon = roundToDecimals(place.longitude, decimals)
                        val lat = roundToDecimals(place.latitude, decimals)
                        add(
                            buildJsonObject {
                                put("type", "Feature")
                                put(
                                    "geometry",
                                    buildJsonObject {
                                        put("type", "Point")
                                        put(
                                            "coordinates",
                                            buildJsonArray {
                                                add(JsonPrimitive(lon))
                                                add(JsonPrimitive(lat))
                                            }
                                        )
                                    }
                                )
                                put(
                                    "properties",
                                    buildJsonObject {
                                        put("name", place.name)
                                        place.status?.let { put("status", it) }
                                        place.categoryCode?.let { put("category", it) }
                                        place.unescoKind?.let { put("unesco", it.name) }
                                        if (place.countries.isNotEmpty()) {
                                            put(
                                                "countries",
                                                buildJsonArray { place.countries.forEach { add(JsonPrimitive(it)) } }
                                            )
                                        }
                                        place.wantedOn?.let { put("wantedOn", it) }
                                        place.inkedOn?.let { put("inkedOn", it) }
                                    }
                                )
                            }
                        )
                    }
                }
            )
        }
        return prettyJson.encodeToString(JsonObject.serializer(), root) + "\n"
    }

    /** Roundtrip parser for RFC 7946 GeoJSON FeatureCollection Point exports. */
    fun parseGeoJson(jsonText: String, maxChars: Int = MAX_IMPORT_CHARS): List<ExploreExportPlace> {
        require(jsonText.length <= maxChars) { "The GeoJSON file exceeds the maximum supported size" }
        val root = Json.parseToJsonElement(jsonText).jsonObject
        require(root["type"]?.jsonPrimitive?.contentOrNull == "FeatureCollection") { "Not a GeoJSON FeatureCollection" }
        val features = root["features"]?.jsonArray ?: return emptyList()
        require(features.size <= MAX_EXPORT_PLACES) { "Too many features in GeoJSON" }
        val out = ArrayList<ExploreExportPlace>(features.size)
        for (element in features) {
            val feature = element as? JsonObject ?: continue
            val geometry = feature["geometry"] as? JsonObject ?: continue
            if (geometry["type"]?.jsonPrimitive?.contentOrNull != "Point") continue
            val coords = geometry["coordinates"] as? JsonArray ?: continue
            if (coords.size < 2) continue
            val lon = coords[0].jsonPrimitive.doubleOrNull ?: continue
            val lat = coords[1].jsonPrimitive.doubleOrNull ?: continue
            if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) continue
            val props = feature["properties"] as? JsonObject
            val countries = (props?.get("countries") as? JsonArray)
                ?.mapNotNull { it.jsonPrimitive.contentOrNull?.takeIf(String::isNotBlank) }
                .orEmpty()
            out += ExploreExportPlace(
                name = props?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty(),
                latitude = lat,
                longitude = lon,
                categoryCode = props?.get("category")?.jsonPrimitive?.contentOrNull,
                unescoKind = props?.get("unesco")?.jsonPrimitive?.contentOrNull?.let { code ->
                    UnescoKind.entries.firstOrNull { it.name == code }
                },
                countries = countries,
                status = props?.get("status")?.jsonPrimitive?.contentOrNull,
                wantedOn = props?.get("wantedOn")?.jsonPrimitive?.contentOrNull,
                inkedOn = props?.get("inkedOn")?.jsonPrimitive?.contentOrNull,
            )
        }
        return out
    }

    private fun buildDescription(place: ExploreExportPlace): String? {
        val parts = ArrayList<String>()
        place.status?.let { parts += "status=$it" }
        place.categoryCode?.let { parts += "category=$it" }
        place.unescoKind?.let { parts += "unesco=${it.name}" }
        if (place.countries.isNotEmpty()) parts += "countries=${place.countries.joinToString(",")}"
        place.wantedOn?.let { parts += "wantedOn=$it" }
        place.inkedOn?.let { parts += "inkedOn=$it" }
        return parts.takeIf { it.isNotEmpty() }?.joinToString("; ")
    }

    private data class ParsedDescription(
        val status: String? = null,
        val categoryCode: String? = null,
        val unescoKind: UnescoKind? = null,
        val countries: List<String> = emptyList(),
        val wantedOn: String? = null,
        val inkedOn: String? = null,
    )

    private fun parseDescription(desc: String?): ParsedDescription {
        if (desc.isNullOrBlank()) return ParsedDescription()
        var status: String? = null
        var category: String? = null
        var unesco: UnescoKind? = null
        var countries: List<String> = emptyList()
        var wantedOn: String? = null
        var inkedOn: String? = null
        for (part in desc.split(';')) {
            val trimmed = part.trim()
            val eq = trimmed.indexOf('=')
            if (eq <= 0) continue
            val k = trimmed.substring(0, eq).trim()
            val v = trimmed.substring(eq + 1).trim()
            if (v.isEmpty()) continue
            when (k) {
                "status" -> status = v
                "category" -> category = v
                "unesco" -> unesco = UnescoKind.entries.firstOrNull { it.name == v }
                "countries" -> countries = v.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                "wantedOn" -> wantedOn = v
                "inkedOn" -> inkedOn = v
            }
        }
        return ParsedDescription(status, category, unesco, countries, wantedOn, inkedOn)
    }

    private fun buildPreviewSnippet(content: String): String {
        val lines = content.lineSequence().take(PREVIEW_MAX_LINES).joinToString("\n")
        val clipped = if (lines.length > PREVIEW_MAX_CHARS) lines.take(PREVIEW_MAX_CHARS) else lines
        val truncated = clipped.length < content.trimEnd().length
        return if (truncated) "$clipped\n..." else clipped
    }

    private fun requireValidCoordinates(lat: Double, lon: Double) {
        require(lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0) {
            "Invalid WGS-84 coordinates"
        }
    }

    private fun roundToDecimals(value: Double, decimals: Int): Double {
        val factor = 10.0.pow(decimals)
        val rounded = round(value * factor) / factor
        return if (rounded == -0.0) 0.0 else rounded
    }

    private fun sanitizeText(text: String): String =
        text.filterNot { (it.code < 0x20 && it != '\t' && it != '\n' && it != '\r') || it == '\uFFFE' || it == '\uFFFF' }
}
