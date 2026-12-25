package io.tripventory.shared.earth

import io.tripventory.shared.explore.GeoBounds
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sinh
import kotlin.time.Instant

enum class EarthImageryEndpoint(
    private val sourceId: String,
    private val layer: String,
    private val matrixOrder: String,
    private val networkDestination: String,
    internal val maximumMatrixZoom: Int,
) {
    NASA_GIBS(
        sourceId = "nasa-gibs-blue-marble",
        layer = "BlueMarble_NextGeneration",
        matrixOrder = "GoogleMapsCompatible_Level8",
        networkDestination = "gibs.earthdata.nasa.gov",
        maximumMatrixZoom = 8,
    ),
    GUGIK_WMTS(
        sourceId = "gugik-orto-standard",
        layer = "ORTOFOTOMAPA",
        matrixOrder = "EPSG:3857",
        networkDestination = "mapy.geoportal.gov.pl",
        maximumMatrixZoom = 19,
    ),
    PNOA_WMTS(
        sourceId = "ign-pnoa-ma",
        layer = "OI.OrthoimageCoverage",
        matrixOrder = "EPSG:3857",
        networkDestination = "www.ign.es",
        maximumMatrixZoom = 19,
    );

    internal fun matches(descriptor: EarthImageryDescriptor): Boolean =
        descriptor.sourceId == sourceId &&
            descriptor.layer == layer &&
            descriptor.matrixOrder == matrixOrder &&
            descriptor.networkDestination == networkDestination

    /** Exact advertised matrix identifier, distinct from the matrix set. */
    internal fun matrixId(zoom: Int): String? =
        if (zoom !in 0..maximumMatrixZoom) null
        else if (this == GUGIK_WMTS) "EPSG:3857:$zoom" else zoom.toString()

    internal fun supportsTile(tile: EarthImageryTile): Boolean {
        if (matrixId(tile.zoom) == null || tile.density != "1x") return false
        if (this != GUGIK_WMTS) return true
        // Only levels with exact clipped matrix limits in the review are known.
        // This provider remains disabled; do not infer missing regional limits.
        val (cols, rows) = when (tile.zoom) {
            0 -> 0L..0L to 0L..0L
            1 -> 1L..1L to 0L..0L
            17 -> 70_565L..74_530L to 41_531L..45_061L
            18 -> 141_131L..149_061L to 83_063L..90_122L
            19 -> 282_263L..298_123L to 166_126L..180_245L
            else -> return false
        }
        return tile.x in cols && tile.y in rows
    }
}

/** Only an issued selection can reach this private URL builder. */
private fun buildTileUrl(endpoint: EarthImageryEndpoint, request: EarthImageryRequest): String {
    val matrixId = requireNotNull(endpoint.matrixId(request.zoom))
    if (endpoint == EarthImageryEndpoint.NASA_GIBS) {
        return "https://gibs.earthdata.nasa.gov/wmts/epsg3857/best/" +
            "${request.layer}/default/${request.matrix}/$matrixId/${request.y}/${request.x}.jpeg"
    }
    val base = when (endpoint) {
        EarthImageryEndpoint.GUGIK_WMTS -> "https://mapy.geoportal.gov.pl/wss/service/PZGIK/ORTO/WMTS/StandardResolution"
        EarthImageryEndpoint.PNOA_WMTS -> "https://www.ign.es/wmts/pnoa-ma"
        EarthImageryEndpoint.NASA_GIBS -> error("NASA uses REST")
    }
    return "$base?SERVICE=WMTS&REQUEST=GetTile&VERSION=1.0.0&LAYER=${request.layer}" +
        "&STYLE=default&TILEMATRIXSET=${request.matrix}&TILEMATRIX=$matrixId" +
        "&TILEROW=${request.y}&TILECOL=${request.x}&FORMAT=image/jpeg"
}

data class EarthImageryTile(
    val zoom: Int,
    val x: Long,
    val y: Long,
    val density: String,
    val style: String,
) {
    init {
        require(zoom in 0..MAX_ZOOM)
        val tileCount = 1L shl zoom
        require(x in 0 until tileCount)
        require(y in 0 until tileCount)
        require(density.isNotBlank())
        require(style == "default")
    }

    companion object {
        const val MAX_ZOOM = 62
    }
}

data class EarthImagerySource(
    val descriptor: EarthImageryDescriptor,
    val endpoint: EarthImageryEndpoint,
    val minimumZoom: Int,
    val maximumZoom: Int,
) {
    init {
        require(minimumZoom >= 0)
        require(maximumZoom >= minimumZoom)
        require(maximumZoom <= endpoint.maximumMatrixZoom)
        require(endpoint.matches(descriptor))
        require(descriptor.crs == "EPSG:3857")
    }
}

sealed interface EarthImagerySelection {
    /** Read-only view of a registry-issued authorization; not a constructible/copyable data class. */
    sealed interface Online : EarthImagerySelection {
        val endpoint: EarthImageryEndpoint
        val decision: EarthImageryDecision.Allowed
    }

    data object InstalledArt : EarthImagerySelection
}

private class AuthorizedOnline(
    override val endpoint: EarthImageryEndpoint,
    override val decision: EarthImageryDecision.Allowed,
) : EarthImagerySelection.Online

object EarthRegistry {
    private val reviewedSources: List<EarthImagerySource> = listOf(
        EarthImagerySource(
            descriptor = EarthImageryDescriptor(
                sourceId = "nasa-gibs-blue-marble",
                edition = "2026-12-25",
                authoritativeUrl = "https://gibs.earthdata.nasa.gov/wmts/epsg3857/best/1.0.0/WMTSCapabilities.xml",
                accessedAt = Instant.parse("2026-12-25T01:14:11Z"),
                layer = "BlueMarble_NextGeneration",
                crs = "EPSG:3857",
                matrixOrder = "GoogleMapsCompatible_Level8",
                coverage = GeoBounds(-85.051129, -180.0, 85.051129, 180.0),
                nativeMetersPerPixel = 611.496,
                acquisitionInterval = "2004",
                credit = "NASA's Global Imagery Browse Services (GIBS), part of NASA's Earth Science Data " +
                    "and Information System (ESDIS); Blue Marble: Next Generation — NASA Earth Observatory",
                networkDestination = "gibs.earthdata.nasa.gov",
                attributionRequired = true,
                rateLimit = "Unknown; client cap 4; >1,000,000 tiles/24h requires coordination",
                imageryKind = EarthImageryKind.SATELLITE,
                permissions = EarthImageryPermissions(),
                editionExpiresAt = null,
            ),
            endpoint = EarthImageryEndpoint.NASA_GIBS,
            minimumZoom = 5,
            maximumZoom = 8,
        ),
        EarthImagerySource(
            descriptor = EarthImageryDescriptor(
                sourceId = "gugik-orto-standard",
                edition = "2026-12-24",
                authoritativeUrl = "https://mapy.geoportal.gov.pl/wss/service/PZGIK/ORTO/WMTS/" +
                    "StandardResolution?SERVICE=WMTS&REQUEST=GetCapabilities",
                accessedAt = Instant.parse("2026-12-24T00:00:00Z"),
                layer = "ORTOFOTOMAPA",
                crs = "EPSG:3857",
                matrixOrder = "EPSG:3857",
                coverage = GeoBounds(48.8, 13.8, 55.0, 24.4),
                nativeMetersPerPixel = 0.299,
                acquisitionInterval = null,
                credit = "Źródło: Główny Urząd Geodezji i Kartografii (geoportal.gov.pl)",
                networkDestination = "mapy.geoportal.gov.pl",
                attributionRequired = true,
                rateLimit = "Unknown",
                imageryKind = EarthImageryKind.AERIAL,
                permissions = EarthImageryPermissions(
                    sampling3d = EarthImageryPermissionStatus.DENIED,
                    disk = EarthImageryPermissionStatus.DENIED,
                    region = EarthImageryPermissionStatus.DENIED,
                    modifiedVideo = EarthImageryPermissionStatus.DENIED,
                ),
                editionExpiresAt = null,
            ),
            endpoint = EarthImageryEndpoint.GUGIK_WMTS,
            minimumZoom = 0,
            maximumZoom = 19,
        ),
        EarthImagerySource(
            descriptor = EarthImageryDescriptor(
                sourceId = "ign-pnoa-ma",
                edition = "review-2026-12-25",
                authoritativeUrl = "https://www.ign.es/wmts/pnoa-ma?request=GetCapabilities&service=WMTS",
                accessedAt = Instant.parse("2026-12-25T00:00:00Z"),
                layer = "OI.OrthoimageCoverage",
                crs = "EPSG:3857",
                matrixOrder = "EPSG:3857",
                coverage = GeoBounds(38.27, -0.57, 38.36, -0.47),
                nativeMetersPerPixel = 0.25,
                acquisitionInterval = null, // June 2024 verified only at the two researched points.
                credit = "CC BY 4.0 scne.es",
                networkDestination = "www.ign.es",
                attributionRequired = true,
                rateLimit = "Unknown",
                imageryKind = EarthImageryKind.AERIAL,
                permissions = EarthImageryPermissions(
                    display = EarthImageryPermissionStatus.ALLOWED,
                    sampling3d = EarthImageryPermissionStatus.DENIED,
                    memory = EarthImageryPermissionStatus.ALLOWED,
                    disk = EarthImageryPermissionStatus.DENIED,
                    region = EarthImageryPermissionStatus.DENIED,
                    modifiedVideo = EarthImageryPermissionStatus.DENIED,
                ),
                // Viewing rights are documented, but the mutable live edition has no proven
                // validity end. Fail closed until an explicit reviewed expiry is established.
                editionExpiresAt = null,
            ),
            endpoint = EarthImageryEndpoint.PNOA_WMTS,
            minimumZoom = 0,
            maximumZoom = 19,
        ),
    )

    /** Copy for inspection; callers cannot mutate the canonical allowlist. */
    val reviewed: List<EarthImagerySource> get() = reviewedSources.toList()

    fun select(
        use: EarthImageryUse,
        requestedArea: GeoBounds,
        tile: EarthImageryTile,
        now: Instant,
    ): EarthImagerySelection = selectFromSources(use, requestedArea, tile, now, reviewedSources)

    /** Test seam for synthetic overlapping descriptors; not exposed to the Compose loader. */
    internal fun selectFromSources(
        use: EarthImageryUse,
        requestedArea: GeoBounds,
        tile: EarthImageryTile,
        now: Instant,
        sources: List<EarthImagerySource>,
    ): EarthImagerySelection {
        // All reviewed online grids have at most level 19; reject before any arithmetic.
        if (tile.zoom > 19 || tile.density != "1x") return EarthImagerySelection.InstalledArt
        val footprint = tileFootprint(tile)
        val centerLatitude = (footprint.south + footprint.north) / 2.0
        val edgeLatitude = maxOf(abs(footprint.south), abs(footprint.north))
        val selected = sources.asSequence()
            .filter { tile.zoom in it.minimumZoom..it.maximumZoom && it.endpoint.supportsTile(tile) }
            .filter { now >= it.descriptor.accessedAt && !isOverzoom(it, tile.zoom, edgeLatitude) }
            .mapNotNull { source ->
                val request = request(source, tile)
                // First validate the caller's visible area, then the actual tile's complete
                // network footprint. A small authorized viewport is not a tile authorization.
                val areaDecision = EarthPolicy.resolve(source.descriptor, request, use, requestedArea, now)
                if (areaDecision !is EarthImageryDecision.Allowed) return@mapNotNull null
                if (!footprint.intersects(requestedArea)) return@mapNotNull null
                val decision = EarthPolicy.resolve(source.descriptor, request, use, footprint, now)
                    as? EarthImageryDecision.Allowed ?: return@mapNotNull null
                source to decision
            }
            .sortedWith(
                compareBy<Pair<EarthImagerySource, EarthImageryDecision.Allowed>> {
                    nativeGroundMetersPerPixel(it.first, centerLatitude)
                }
                    .thenByDescending { it.second.descriptor.acquisitionInterval.orEmpty() }
                    .thenBy { it.second.descriptor.sourceId },
            )
            .firstOrNull()

        return selected?.let { (source, decision) ->
            AuthorizedOnline(source.endpoint, decision)
        } ?: EarthImagerySelection.InstalledArt
    }

    /** Recheck expiry when consumed; a retained selection cannot outlive its reviewed edition. */
    fun tileUrl(selection: EarthImagerySelection.Online, now: Instant): String? {
        val issued = selection as? AuthorizedOnline ?: return null
        val descriptor = issued.decision.descriptor
        val expiry = descriptor.editionExpiresAt ?: return null
        if (now < descriptor.accessedAt || now >= expiry) return null
        return buildTileUrl(issued.endpoint, issued.decision.request)
    }

    /** These reviewed Web Mercator grids use the global origin/256px numbering.
     * Regional limits are checked before this calculation; no regional coordinate is rebased.
     */
    private fun tileFootprint(tile: EarthImageryTile): GeoBounds {
        val count = (1L shl tile.zoom).toDouble()
        fun longitude(col: Long) = col / count * 360.0 - 180.0
        fun latitude(row: Long) = atan(sinh(PI * (1.0 - 2.0 * row / count))) * 180.0 / PI
        return GeoBounds(latitude(tile.y + 1), longitude(tile.x), latitude(tile.y), longitude(tile.x + 1))
    }

    private fun request(source: EarthImagerySource, tile: EarthImageryTile): EarthImageryRequest =
        EarthImageryRequest(
            sourceId = source.descriptor.sourceId,
            edition = source.descriptor.edition,
            layer = source.descriptor.layer,
            matrix = source.descriptor.matrixOrder,
            zoom = tile.zoom,
            x = tile.x,
            y = tile.y,
            density = tile.density,
            style = tile.style,
        )

    // NASA/GUGiK reports state projected equatorial scale; PNOA states ground
    // resolution in Alicante. Normalize them before comparing different sources.
    private fun nativeGroundMetersPerPixel(source: EarthImagerySource, latitude: Double): Double =
        source.descriptor.nativeMetersPerPixel * if (source.endpoint == EarthImageryEndpoint.PNOA_WMTS) {
            1.0
        } else {
            cos(latitude * PI / 180.0)
        }

    private fun isOverzoom(source: EarthImagerySource, zoom: Int, latitude: Double): Boolean {
        val requestedGroundMetersPerPixel =
            40_075_016.686 / (256.0 * (1L shl zoom)) * cos(latitude * PI / 180.0)
        return requestedGroundMetersPerPixel * 2.0 < nativeGroundMetersPerPixel(source, latitude)
    }
}
