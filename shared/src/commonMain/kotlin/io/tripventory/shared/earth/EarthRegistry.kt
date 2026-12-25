package io.tripventory.shared.earth

import io.tripventory.shared.explore.GeoBounds
import kotlin.time.Instant

enum class EarthImageryEndpoint(
    private val sourceId: String,
    private val layer: String,
    private val matrixOrder: String,
    private val networkDestination: String,
) {
    NASA_GIBS(
        sourceId = "nasa-gibs-blue-marble",
        layer = "BlueMarble_NextGeneration",
        matrixOrder = "GoogleMapsCompatible_Level8",
        networkDestination = "gibs.earthdata.nasa.gov",
    ),
    GUGIK_WMTS(
        sourceId = "gugik-orto-standard",
        layer = "ORTOFOTOMAPA",
        matrixOrder = "EPSG:3857",
        networkDestination = "mapy.geoportal.gov.pl",
    ),
    PNOA_WMTS(
        sourceId = "ign-pnoa-ma",
        layer = "OI.OrthoimageCoverage",
        matrixOrder = "EPSG:3857",
        networkDestination = "www.ign.es",
    );

    internal fun matches(descriptor: EarthImageryDescriptor): Boolean =
        descriptor.sourceId == sourceId &&
            descriptor.layer == layer &&
            descriptor.matrixOrder == matrixOrder &&
            descriptor.networkDestination == networkDestination

    internal fun tileUrl(request: EarthImageryRequest): String = when (this) {
        NASA_GIBS -> buildString {
            append("https://gibs.earthdata.nasa.gov/wmts/epsg3857/best/")
            append(layer)
            append("/default/")
            append(matrixOrder)
            append('/')
            append(request.zoom)
            append('/')
            append(request.y)
            append('/')
            append(request.x)
            append(".jpeg")
        }
        GUGIK_WMTS -> wmtsKvpUrl(
            baseUrl = "https://mapy.geoportal.gov.pl/wss/service/PZGIK/ORTO/WMTS/StandardResolution",
            request = request,
        )
        PNOA_WMTS -> wmtsKvpUrl(
            baseUrl = "https://www.ign.es/wmts/pnoa-ma",
            request = request,
        )
    }

    private fun wmtsKvpUrl(baseUrl: String, request: EarthImageryRequest): String = buildString {
        append(baseUrl)
        append("?SERVICE=WMTS&REQUEST=GetTile&VERSION=1.0.0&LAYER=")
        append(layer)
        append("&STYLE=default&TILEMATRIXSET=")
        append(matrixOrder)
        append("&TILEMATRIX=")
        append(request.zoom)
        append("&TILEROW=")
        append(request.y)
        append("&TILECOL=")
        append(request.x)
        append("&FORMAT=image/jpeg")
    }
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
        require(maximumZoom <= EarthImageryTile.MAX_ZOOM)
        require(endpoint.matches(descriptor))
        require(descriptor.crs == "EPSG:3857")
    }
}

sealed interface EarthImagerySelection {
    data class Online(
        val endpoint: EarthImageryEndpoint,
        val decision: EarthImageryDecision.Allowed,
    ) : EarthImagerySelection

    data object InstalledArt : EarthImagerySelection
}

object EarthRegistry {
    val reviewed: List<EarthImagerySource> = listOf(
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
                edition = "2026-02-16",
                authoritativeUrl = "https://www.ign.es/wmts/pnoa-ma?request=GetCapabilities&service=WMTS",
                accessedAt = Instant.parse("2026-12-25T00:00:00Z"),
                layer = "OI.OrthoimageCoverage",
                crs = "EPSG:3857",
                matrixOrder = "EPSG:3857",
                coverage = GeoBounds(38.27, -0.57, 38.36, -0.47),
                nativeMetersPerPixel = 0.25,
                acquisitionInterval = "2024-06",
                credit = "PNOA 2024 CC-BY 4.0 scne.es",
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
                editionExpiresAt = Instant.DISTANT_FUTURE,
            ),
            endpoint = EarthImageryEndpoint.PNOA_WMTS,
            minimumZoom = 0,
            maximumZoom = 19,
        ),
    )

    fun select(
        use: EarthImageryUse,
        requestedArea: GeoBounds,
        tile: EarthImageryTile,
        now: Instant,
        sources: List<EarthImagerySource> = reviewed,
    ): EarthImagerySelection {
        val selected = sources.asSequence()
            .filter { tile.zoom in it.minimumZoom..it.maximumZoom }
            .filter { !isOverzoom(it.descriptor.nativeMetersPerPixel, tile.zoom) }
            .map { source ->
                source to EarthPolicy.resolve(
                    descriptor = source.descriptor,
                    request = request(source, tile),
                    use = use,
                    requestedArea = requestedArea,
                    now = now,
                )
            }
            .mapNotNull { (source, decision) ->
                if (decision is EarthImageryDecision.Allowed) source to decision else null
            }
            .sortedWith(
                compareBy<Pair<EarthImagerySource, EarthImageryDecision.Allowed>> { it.second.descriptor.nativeMetersPerPixel }
                    .thenByDescending { it.second.descriptor.acquisitionInterval.orEmpty() }
                    .thenBy { it.second.descriptor.sourceId },
            )
            .firstOrNull()

        return selected?.let { (source, decision) ->
            EarthImagerySelection.Online(source.endpoint, decision)
        } ?: EarthImagerySelection.InstalledArt
    }

    fun tileUrl(selection: EarthImagerySelection.Online): String {
        require(selection.endpoint.matches(selection.decision.descriptor))
        return selection.endpoint.tileUrl(selection.decision.request)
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

    private fun isOverzoom(nativeMetersPerPixel: Double, zoom: Int): Boolean {
        val requestedMetersPerPixel = 40_075_016.686 / (256.0 * (1L shl zoom))
        return requestedMetersPerPixel * 2.0 < nativeMetersPerPixel
    }
}
