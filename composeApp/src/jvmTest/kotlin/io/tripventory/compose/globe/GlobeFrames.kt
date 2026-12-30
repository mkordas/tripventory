package io.tripventory.compose.globe

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.countryLabelRegions
import io.tripventory.compose.motion.host.TravelFilmFrameSource
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.FlightRouteGeometry
import io.tripventory.shared.flight.journey.FlightJourneyEngine
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.time.Instant

/** Synthetic journeys between public airports, drawn by the production renderer. */
internal object GlobeFrames {
    init {
        @OptIn(InternalComposeUiApi::class)
        registerSkikoComposeImplementation()
    }

    val KRK = GeoCoordinate(50.0777, 19.7848)
    val CDG = GeoCoordinate(49.0097, 2.5479)
    val JFK = GeoCoordinate(40.6413, -73.7781)
    val LHR = GeoCoordinate(51.47, -0.4543)
    val AKL = GeoCoordinate(-37.0082, 174.785)
    val LAX = GeoCoordinate(33.9416, -118.4085)
    val HEL = GeoCoordinate(60.3172, 24.9633)
    val NRT = GeoCoordinate(35.772, 140.3929)

    val rings by lazy { GlobeRings.build(WorldMapData.visibleRings()) }
    private val regions by lazy { countryLabelRegions(WorldMapData.visibleRings()) }

    val imagery by lazy { kotlinx.coroutines.runBlocking { checkNotNull(GlobeImagery.load()) } }

    fun sun(iso: String): GlobeVector =
        GlobeVector.of(FlightJourneyEngine.subsolarPoint(Instant.parse(iso).toEpochMilliseconds()))

    /** The production aircraft of [type] in the colours of [airline]. */
    fun actor(type: String, airline: String): io.tripventory.compose.aircraft.AircraftActor = kotlinx.coroutines.runBlocking {
        val studio = checkNotNull(io.tripventory.compose.aircraft.AircraftStudio.open())
        val look = checkNotNull(studio.resolver.of(checkNotNull(studio.resolver.type(type)), airline))
        io.tripventory.compose.aircraft.AircraftCast.prepare(studio, mapOf(type to look)).actors().getValue(type)
    }

    fun journey(from: GeoCoordinate, to: GeoCoordinate, progress: Double, kind: GlobeRouteKind = GlobeRouteKind.ESTIMATED,
                sun: GlobeVector? = null, aircraft: String? = "A320", airline: String = "lot-polish-airlines", labels: Pair<String, String>? = null): GlobeScene {
        val (at, heading) = FlightJourneyEngine.interpolateGreatCircle(from, to, progress)
        fun line(a: GeoCoordinate, b: GeoCoordinate) = FlightRouteGeometry.greatCircle(a, b).map { GlobeVector.of(it) }
        return GlobeScene(
            routes = listOf(GlobeRoute(line(from, at), kind), GlobeRoute(line(at, to), GlobeRouteKind.REMAINING)),
            markers = listOf(
                GlobeMarker(GlobeVector.of(from), GlobeMarkerKind.ORIGIN, labels?.first),
                GlobeMarker(GlobeVector.of(to), GlobeMarkerKind.DESTINATION, labels?.second),
            ),
            aircraft = GlobeAircraft(GlobeVector.of(at), heading, live = kind == GlobeRouteKind.LIVE, actor = aircraft?.let { actor(it, airline) }),
            subsolarPoint = sun,
        )
    }

    fun fitted(scene: GlobeScene, viewport: GlobeViewport): GlobeCameraPose =
        GlobeFraming.fit(scene.routes.flatMap { it.points }, viewport)!!

    fun viewport(width: Int, height: Int, density: Float, top: Int = 0, bottom: Int = 0) = GlobeViewport(
        Size(width * density, height * density),
        Rect(Offset(0f, top * density), Size(width * density, (height - top - bottom) * density)),
    )

    fun render(scene: GlobeScene, pose: GlobeCameraPose, viewport: GlobeViewport, density: Float = 1f, shaders: Boolean = true,
               detail: GlobeDetail = GlobeDetail.FINE, renderer: GlobeRenderer = GlobeRenderer(rings, regions, shaders),
               style: GlobeStyle = GlobeStyle.ATLAS): Image {
        val surface = Surface.makeRasterN32Premul(viewport.size.width.toInt(), viewport.size.height.toInt())
        val d = Density(density, 1f)
        val measurer = TextMeasurer(createFontFamilyResolver(), d, LayoutDirection.Ltr)
        CanvasDrawScope().draw(d, LayoutDirection.Ltr, surface.canvas.asComposeCanvas(), viewport.size) {
            with(renderer) { draw(viewport.view(pose), scene, style.palette, detail, measurer, viewport.safe, style, if (style == GlobeStyle.ATLAS) null else imagery, flags = TravelFilmFrameSource.filmFonts().flags) }
        }
        return surface.makeImageSnapshot()
    }

    fun save(image: Image, name: String) {
        val dir = System.getenv("TRIPVENTORY_GLOBE_FRAMES")?.takeIf { it.isNotBlank() } ?: return
        File(dir).mkdirs()
        File(dir, "$name.png").writeBytes(checkNotNull(image.encodeToData(EncodedImageFormat.PNG)).bytes)
    }
}
