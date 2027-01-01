package io.tripventory.compose.globe

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.map.CountryLabelRegion
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.drawCountryLabels
import io.tripventory.shared.explore.GeoPoint
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/** What the current device and moment can afford. The picture stays the same composition in every tier. */
internal enum class GlobeDetail(val landTolerancePx: Double) {
    /** Settled frames: every visible vertex that can change a pixel. */
    FINE(0.35),
    /** While the camera moves: detail below a pixel is dropped. */
    MOVING(0.9),
    /** While the camera moves on a device that cannot keep up: no coast glow or fine grid until it rests. */
    ECONOMY(2.0),
}

/**
 * Draws one frame from a scene and a view. Holds only reusable buffers and device programs: the same inputs always
 * give the same picture, which is what stills, previews and frame-by-frame export rely on.
 *
 * [draw]'s `free` is the area not covered by overlays; optional names stay inside it.
 *
 * @param allowShaders false forces the gradient fallback used by devices without fragment programs.
 */
internal class GlobeRenderer(
    private val rings: List<GlobeRing>,
    private val labelRegions: List<CountryLabelRegion> = emptyList(),
    allowShaders: Boolean = true,
) {
    private val surface = if (allowShaders) createGlobeShaderProgram(GlobeShaders.SURFACE) else null
    private val light = if (allowShaders) createGlobeShaderProgram(GlobeShaders.LIGHT) else null
    private val pictures by lazy { if (allowShaders) createGlobeShaderProgram(GlobeShaders.IMAGERY) else null }
    private val film by lazy { if (allowShaders) createGlobeShaderProgram(GlobeFilmShader.SOURCE) else null }
    val usesShaders: Boolean get() = surface != null && light != null

    private val projector = GlobePathProjector()
    private val land = Path()
    private val visited = Path()
    private val visitedEnclaves = Path()
    private val borders = Path()
    private val coastGlow = Path()
    private val graticule = Path()
    private val fineGraticule = Path()
    private val scratch = Path()
    private val islandShapes = Path()
    private val mainland = Path()
    private val coast = Path()
    private val frontier = Path()
    private val filmPainter = GlobeFilmPainter()
    private var geographyKey: Any? = null
    private var routeKey: List<GlobeRoute>? = null
    private var preparedRoutes: List<GlobeRoute> = emptyList()

    /** Outline vertices in the current geography; reported by the benchmark. */
    var geographyVertices = 0
        private set

    fun DrawScope.draw(view: GlobeView, scene: GlobeScene, palette: GlobePalette, detail: GlobeDetail, text: TextMeasurer?, free: Rect? = null,
                       style: GlobeStyle = GlobeStyle.ATLAS, imagery: GlobeImagery? = null, stage: GlobeStage? = null, flags: FontFamily? = null) {
        // Without the pictures, or the program to show them, the same scene is drawn in Atlas.
        val pictured = imagery?.takeIf { style != GlobeStyle.ATLAS && usesShaders && (if (stage == null && style.theme == null) pictures else film) != null }
        drawSky(palette)
        projector.begin(view)
        drawStars(view, palette)
        prepareGeography(view, scene, detail, pictured != null)
        stage?.backdrop?.invoke(this)

        val limb = Path().also(projector::appendLimb)
        val staged = (stage ?: style.theme?.let { GlobeStage(it.sun(view), light = it.light) })?.takeIf { pictured != null }
        if (staged != null && pictured != null) {
            drawRect(film!!.staged(view, pictured, staged))
        } else if (pictured != null) {
            drawRect(pictures!!.configured(view, scene) {
                level(view, pictured.day, "uDay")
                level(view, pictured.lights, "uLights")
            })
        } else if (usesShaders) {
            drawRect(surface!!.configured(view, scene) {
                uniform("uOceanDeep", palette.oceanDeep.red, palette.oceanDeep.green, palette.oceanDeep.blue)
                uniform("uOceanShelf", palette.oceanShelf.red, palette.oceanShelf.green, palette.oceanShelf.blue)
            })
        } else {
            drawFallbackSurface(view, limb, palette)
        }

        // Everything on the ground stays inside the limb, so outlines never spill into space.
        clipPath(limb) {
            drawGeography(view, scene, palette, pictured != null, staged != null)
            stage?.coasts?.let { drawCoasts(view, it, palette) }
        }

        if (staged != null) {
            // The film draws its air together with the ground.
        } else if (usesShaders) {
            drawRect(light!!.configured(view, scene) {
                uniform("uNight", palette.night.red, palette.night.green, palette.night.blue)
                // Pictures already carry their own night; only the air is added on top.
                uniform("uShade", if (pictured == null) 1f else if (scene.subsolarPoint == null) 0.8f else 0f)
                uniform("uHaze", 0.72f)
            })
        } else {
            drawFallbackLight(view, scene, limb, palette)
        }

        val aircraftPx = scene.aircraft?.let { aircraftSizePx(view, it) } ?: 0f
        // On a stage the path of the flight is the subject, so it is drawn bolder.
        drawRoutes(scene, palette, detail, if (style.theme == null) 1f else 1.5f)
        scene.film?.let { with(filmPainter) { drawFilm(view, it, palette) } }
        drawMarkers(view, scene, palette)
        scene.aircraft?.let { drawAircraft(view, scene, it, aircraftPx, palette) }
        if (text != null) drawLabels(view, scene, aircraftPx, palette, text, free, pictured != null, flags)
    }

    private fun DrawScope.drawGeography(view: GlobeView, scene: GlobeScene, palette: GlobePalette, pictured: Boolean, staged: Boolean) {
        if (pictured) {
            // Close to the ground a faint grid keeps a sense of movement over open ocean; elsewhere the picture is enough.
            val near = fineGraticuleAlpha(view)
            if (near > 0f) drawPath(fineGraticule, palette.graticule.copy(alpha = palette.graticule.alpha * near * 0.6f), style = Stroke(0.6.dp.toPx()))
            if (scene.visitedKeys.isNotEmpty()) drawVisited(palette, pictured = true)
            drawPath(borders, if (staged) palette.border else palette.border.copy(alpha = 0.30f), style = Stroke(0.6.dp.toPx(), join = StrokeJoin.Round))
            return
        }
        val fine = fineGraticuleAlpha(view)
        if (fine > 0f) drawPath(fineGraticule, palette.graticule.copy(alpha = palette.graticule.alpha * fine), style = Stroke(0.6.dp.toPx()))
        drawPath(graticule, palette.graticule, style = Stroke(0.6.dp.toPx()))
        // Shallow water: soft bands hugging the coast, hidden under the land that follows.
        for ((width, alpha) in SHALLOWS) {
            drawPath(coastGlow, palette.oceanShelf.copy(alpha = alpha), style = Stroke(width.dp.toPx(), join = StrokeJoin.Bevel))
        }
        drawPath(land, palette.land)
        if (scene.visitedKeys.isNotEmpty()) {
            drawVisited(palette, pictured = false)
            drawPath(visitedEnclaves, palette.land)
        }
        drawPath(borders, palette.border, style = Stroke(0.7.dp.toPx(), join = StrokeJoin.Round))
    }

    /** From low above the ground the photograph is only a blur, so the map is drawn: shallow water, land, its coast and the borders on it. */
    private fun DrawScope.drawCoasts(view: GlobeView, coasts: GlobeCoasts, palette: GlobePalette) {
        val alpha = GlobeCoasts.alpha(view.pose.range)
        if (alpha == 0f) return
        listOf(islandShapes, mainland, coast, frontier).forEach(Path::reset)
        val near = coasts.near(view)
        for (ring in near.islands) projector.appendRing(ring, islandShapes, coast, 0.2)
        for (ring in near.land) projector.appendRing(ring, mainland, coast, 0.4)
        for (line in near.borders) projector.appendLine(line, frontier)
        for ((width, light) in SHELF) drawPath(coast, palette.oceanShelf.copy(alpha = light * alpha), style = Stroke(width.dp.toPx(), join = StrokeJoin.Round))
        val ground = lerp(palette.land, palette.ink, 0.12f)
        // By night the lights of the cities shine through the land; small islands have none and stand out by themselves.
        drawPath(mainland, ground.copy(alpha = (if (palette.bright) 0.9f else 0.42f) * alpha))
        drawPath(islandShapes, ground.copy(alpha = 0.96f * alpha))
        drawPath(frontier, palette.ink.copy(alpha = 0.38f * alpha), style = Stroke(0.7.dp.toPx(), join = StrokeJoin.Round))
        drawPath(coast, palette.ink.copy(alpha = 0.62f * alpha), style = Stroke(0.8.dp.toPx(), join = StrokeJoin.Round))
    }

    private fun DrawScope.drawVisited(palette: GlobePalette, pictured: Boolean) {
        val end = palette.visitedGradientEnd
        if (end == null) {
            drawPath(visited, if (pictured) palette.visitedLand.copy(alpha = 0.34f) else palette.visitedLand)
            return
        }
        val span = size.minDimension * 0.22f
        val gradient = Brush.linearGradient(listOf(palette.visitedLand, end),
            center - Offset(span, span), center + Offset(span, span))
        clipPath(visitedEnclaves, androidx.compose.ui.graphics.ClipOp.Difference) {
            drawPath(visited, gradient, alpha = if (pictured) 0.58f else 1f)
            drawPath(visited, palette.visitedLand, style = Stroke(0.8.dp.toPx(), join = StrokeJoin.Round))
        }
    }

    private fun GlobeShaderProgram.view(view: GlobeView, sun: GlobeVector) {
        fun vector(name: String, v: GlobeVector) = uniform(name, v.x.toFloat(), v.y.toFloat(), v.z.toFloat())
        vector("uEye", view.eye)
        vector("uLook", view.look)
        vector("uRight", view.right)
        vector("uUp", view.up)
        vector("uSun", sun)
        uniform("uCenter", view.opticalCenter.x, view.opticalCenter.y)
        uniform("uFocal", view.focalPx.toFloat())
        uniform("uTangent2", view.distanceSquaredMinusOne.toFloat())
        // The glow is a fixed share of the picture, so it thins out as the camera comes closer.
        uniform("uScale", (view.pose.range / GlobeCameraPose.OVERVIEW_RANGE).pow(0.55).toFloat().coerceIn(0.10f, 1.1f))
    }

    private fun GlobeShaderProgram.configured(view: GlobeView, scene: GlobeScene, extra: GlobeShaderProgram.() -> Unit): Brush {
        view(view, scene.subsolarPoint ?: GlobeVector.NORTH)
        uniform("uSunlit", if (scene.subsolarPoint != null) 1f else 0f)
        extra()
        return brush()
    }

    private fun GlobeShaderProgram.staged(view: GlobeView, imagery: GlobeImagery, stage: GlobeStage): Brush {
        view(view, stage.sun)
        level(view, imagery.day, "uDay")
        level(view, imagery.lights, "uLights")
        val soft = imagery.lights.last()
        texture("uBloom", soft)
        uniform("uBloomSize", soft.width.toFloat(), soft.height.toFloat())
        val close = stage.closeUp
        texture("uFine", close?.lights ?: soft)
        uniform("uFineWhole", GlobeImagery.FINE_WIDTH.toFloat(), GlobeImagery.FINE_WIDTH / 2f)
        uniform("uFineBox", close?.left?.toFloat() ?: 0f, close?.top?.toFloat() ?: 0f, close?.lights?.width?.toFloat() ?: 1f, close?.lights?.height?.toFloat() ?: 1f)
        // From afar several of these small lights would share one pixel and flicker.
        uniform("uFineShare", if (close == null) 0f else ((1.1 - view.pose.range) / 0.5).coerceIn(0.0, 1.0).toFloat())
        val light = stage.light
        uniform("uExposure", light.exposure)
        uniform("uSunlight", light.sunlight.red, light.sunlight.green, light.sunlight.blue)
        uniform("uAir", light.air.red, light.air.green, light.air.blue)
        return brush()
    }

    /** Binds the two copies whose texels are closest to a screen pixel; blending them avoids shimmer and sudden steps. */
    private fun GlobeShaderProgram.level(view: GlobeView, copies: List<ImageBitmap>, name: String) {
        val level = GlobeImagery.levelOf(view, copies.first())
        val near = level.toInt().coerceAtMost(copies.size - 2)
        texture(name, copies[near])
        texture("${name}Far", copies[near + 1])
        uniform("${name}Size", copies[near].width.toFloat(), copies[near].height.toFloat())
        uniform("${name}Blend", (level - near).toFloat())
    }

    private fun prepareGeography(view: GlobeView, scene: GlobeScene, detail: GlobeDetail, pictured: Boolean) {
        val key = listOf(view.pose, view.size, view.opticalCenter, view.focalPx, detail, scene.visitedKeys, pictured)
        if (key == geographyKey) return
        geographyKey = key
        listOf(land, visited, visitedEnclaves, borders, coastGlow, graticule, fineGraticule).forEach(Path::reset)
        if (!pictured) for (line in GRATICULE) projector.appendLine(line, graticule)
        if (detail != GlobeDetail.ECONOMY && fineGraticuleAlpha(view) > 0f) for (line in FINE_GRATICULE) projector.appendLine(line, fineGraticule)
        for (ring in rings) {
            val isVisited = ring.key in scene.visitedKeys
            val target = when {
                isVisited -> visited
                scene.visitedKeys.isNotEmpty() && ring.key in WorldMapData.PRIORITY_OVERLAY_KEYS -> visitedEnclaves
                else -> land
            }
            projector.appendRing(ring, target, borders, detail.landTolerancePx)
        }
        geographyVertices = projector.emittedVertices
        // A glow several pixels wide does not need every fjord, and wide strokes are the most expensive thing here.
        if (!pictured && detail != GlobeDetail.ECONOMY) for (ring in rings) projector.appendRing(ring, scratch, coastGlow, GLOW_TOLERANCE_PX)
    }

    /** A five-degree grid fades in close to the ground, where open ocean would otherwise give no sense of movement. */
    private fun fineGraticuleAlpha(view: GlobeView): Float = ((0.75 - view.pose.range) / 0.35).coerceIn(0.0, 1.0).toFloat()

    // region Sky

    private fun DrawScope.drawSky(palette: GlobePalette) {
        drawRect(palette.space)
        palette.sky?.let { drawRect(Brush.verticalGradient(it)) }
    }

    private fun DrawScope.drawStars(view: GlobeView, palette: GlobePalette) {
        if (palette.star.alpha == 0f) return
        val eye = view.eye
        STARS.forEachIndexed { tier, stars ->
            val points = stars.mapNotNull { star ->
                // Stars are directions, so only the camera's rotation matters.
                val depth = star dot view.look
                if (depth <= 0.05) return@mapNotNull null
                val b = eye dot star
                if (b < 0 && b * b - view.distanceSquaredMinusOne > -0.12) return@mapNotNull null
                val at = Offset(
                    (view.opticalCenter.x + view.focalPx * (star dot view.right) / depth).toFloat(),
                    (view.opticalCenter.y - view.focalPx * (star dot view.up) / depth).toFloat(),
                )
                at.takeIf { it.x in 0f..size.width && it.y in 0f..size.height }
            }
            if (points.isNotEmpty()) {
                drawPoints(points, PointMode.Points, palette.star.copy(alpha = 0.26f + 0.24f * tier), (0.9f + 0.45f * tier).dp.toPx(), StrokeCap.Round)
            }
        }
    }

    private fun DrawScope.drawFallbackSurface(view: GlobeView, limb: Path, palette: GlobePalette) {
        val width = (view.focalPx * 0.05 / view.distance).toFloat().coerceIn(6.dp.toPx(), 26.dp.toPx())
        for (i in 10 downTo 1) {
            drawPath(limb, AIR.copy(alpha = 0.038f), style = Stroke(width * i / 5f, join = StrokeJoin.Round))
        }
        drawPath(limb, limbGradient(view, palette.oceanDeep, palette.oceanShelf, 0.55f))
    }

    private fun DrawScope.drawFallbackLight(view: GlobeView, scene: GlobeScene, limb: Path, palette: GlobePalette) = clipPath(limb) {
        scene.subsolarPoint?.let { sun ->
            // Nested caps around the anti-solar point, from sunset to the end of astronomical twilight.
            val midnight = sun * -1.0
            for (altitude in TWILIGHT_STEPS) {
                scratch.reset()
                projector.appendCap(midnight, (90 + altitude) * GlobeVector.RAD, scratch)
                drawPath(scratch, palette.night.copy(alpha = 0.061f))
            }
        }
        drawPath(limb, limbGradient(view, AIR.copy(alpha = 0f), AIR.copy(alpha = 0.42f), 0.72f))
    }

    /** Radial gradient centred on the sphere, following the limb closely enough at the tilts the camera allows. */
    private fun limbGradient(view: GlobeView, center: Color, edge: Color, start: Float): Brush {
        val middle = view.project(view.eyeDirection) ?: view.opticalCenter
        val radius = (view.focalPx / kotlin.math.sqrt(view.distanceSquaredMinusOne)).toFloat().coerceAtLeast(1f)
        return Brush.radialGradient(0f to center, start to lerp(center, edge, 0.12f), 1f to edge, center = middle, radius = radius)
    }

    // endregion
    // region Journey

    private fun DrawScope.drawRoutes(scene: GlobeScene, palette: GlobePalette, detail: GlobeDetail, weight: Float) {
        // Rotation/zoom should reproject, not subdivide a previously prepared route again.
        if (routeKey != scene.routes) {
            routeKey = scene.routes
            preparedRoutes = scene.routes.sortedBy { ROUTE_ORDER.indexOf(it.kind) }
                .map { it.copy(points = smooth(it.points)) }
        }
        val glow = if (detail == GlobeDetail.ECONOMY) GLOW.takeLast(1) else GLOW
        for (route in preparedRoutes) {
            scratch.reset()
            if (!projector.appendLine(route.points, scratch)) continue
            fun line(color: Color, width: Float, dash: PathEffect? = null) =
                drawPath(scratch, color, style = Stroke((width * weight).dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dash))
            fun dash(on: Float, off: Float) = PathEffect.dashPathEffect(floatArrayOf(on.dp.toPx(), off.dp.toPx()))
            when (route.kind) {
                GlobeRouteKind.ONWARD -> {
                    line(palette.night.copy(alpha = 0.5f), 4f)
                    line(palette.glow, 2f, dash(5f, 5f))
                }
                GlobeRouteKind.CONTEXT_ESTIMATE, GlobeRouteKind.ORIGINAL_PLAN -> line(palette.muted.copy(alpha = 0.55f), 1.5f, dash(3f, 6f))
                GlobeRouteKind.MISSING_TELEMETRY -> line(palette.muted.copy(alpha = 0.70f), 1.8f, dash(0.1f, 6f))
                GlobeRouteKind.REMAINING -> {
                    line(palette.night.copy(alpha = 0.35f), 4f)
                    line(palette.brand.copy(alpha = 0.85f), 1.8f, dash(5f, 6f))
                }
                GlobeRouteKind.ESTIMATED -> {
                    for ((width, alpha) in glow) line(palette.brand.copy(alpha = alpha * 0.7f), width)
                    line(lerp(palette.brand, palette.ink, 0.35f), 2.4f, dash(10f, 5f))
                }
                GlobeRouteKind.RECORDED, GlobeRouteKind.LIVE -> {
                    for ((width, alpha) in glow) line(palette.brand.copy(alpha = alpha), width)
                    line(if (route.kind == GlobeRouteKind.LIVE) palette.live else palette.ink, 2.3f)
                }
            }
        }
    }

    private fun DrawScope.drawMarkers(view: GlobeView, scene: GlobeScene, palette: GlobePalette) {
        for (marker in scene.markers) {
            if (!view.isVisible(marker.position)) continue
            val at = view.project(marker.position) ?: continue
            when (marker.kind) {
                GlobeMarkerKind.ORIGIN -> {
                    drawCircle(palette.night.copy(alpha = 0.7f), 6.5.dp.toPx(), at)
                    drawCircle(palette.ink, 4.6.dp.toPx(), at, style = Stroke(2.dp.toPx()))
                }
                GlobeMarkerKind.DESTINATION -> {
                    drawCircle(palette.brand.copy(alpha = 0.24f), 10.dp.toPx(), at)
                    drawCircle(palette.ink, 5.dp.toPx(), at)
                    drawCircle(palette.brand, 2.5.dp.toPx(), at)
                }
                GlobeMarkerKind.ABANDONED -> drawCircle(palette.muted.copy(alpha = 0.7f), 4.dp.toPx(), at, style = Stroke(1.4.dp.toPx()))
            }
        }
    }

    /** Symbolic size: readable in overview, a real presence in chase. It never encodes altitude. */
    private fun DrawScope.aircraftSizePx(view: GlobeView, aircraft: GlobeAircraft): Float {
        val lean = (view.pose.tiltDegrees / GlobeFraming.CHASE_TILT).coerceIn(0.0, 1.0)
        val near = (1 - view.pose.range / 1.2).coerceIn(0.0, 1.0)
        val dp = 32 + 12 * near + 44 * lean.pow(2.0) * near
        return (dp * aircraft.shape.relativeSize).toFloat().dp.toPx()
    }

    private fun DrawScope.drawAircraft(view: GlobeView, scene: GlobeScene, aircraft: GlobeAircraft, sizePx: Float, palette: GlobePalette) {
        if (!view.isVisible(aircraft.position)) return
        val ground = aircraft.position
        val at = view.project(ground) ?: return
        val scale = sizePx * view.depth(ground) / view.focalPx
        val frame = GlobeTangentFrame(ground)
        val forward = frame.direction(aircraft.headingDegrees)
        val right = forward cross ground
        val halo = sizePx * 0.85f
        drawCircle(
            Brush.radialGradient(listOf((if (aircraft.live) palette.live else palette.brand).copy(alpha = 0.26f), Color.Transparent), at, halo),
            halo, at,
        )

        // The small lift only separates the model from its shadow.
        val lifted = ground * (1 + scale * 0.16)
        fun world(p: GlobeVector, base: GlobeVector, k: Double) = base + (right * p.x + forward * p.y + ground * p.z) * (scale * k)
        val mesh = GlobeAircraftMesh.of(aircraft.shape)
        // A small neutral contact marker, not a fabricated ground-projected aircraft shadow.
        drawCircle(palette.night.copy(alpha = 0.24f), sizePx * 0.13f, at)

        val sun = scene.subsolarPoint
        val sunHeight = sun?.let { it dot ground } ?: 0.0
        val key = (view.look * -0.75 + view.up * 0.75 - view.right * 0.45).normalized()
        val lightDirection = if (sun != null && sunHeight > 0.1) (sun * 0.7 + key * 0.6).normalized() else key
        val visible = mesh.faces.mapNotNull { face ->
            val normal = right * face.normal.x + forward * face.normal.y + ground * face.normal.z
            val center = world(face.center, lifted, 1.0)
            val toEye = (view.eye - center).normalized()
            val facing = normal dot toEye
            if (facing <= 0 && face.material != GlobeAircraftMaterial.PROPELLER) return@mapNotNull null
            Triple(face, view.depth(center), shade(face.material, normal, lightDirection, toEye, palette))
        }.sortedByDescending { it.second }
        val seam = Stroke(0.75f, join = StrokeJoin.Round)
        for ((face, _, color) in visible) {
            scratch.reset()
            face.corners.forEachIndexed { i, c ->
                val p = view.project(world(c, lifted, 1.0)) ?: return
                if (i == 0) scratch.moveTo(p.x, p.y) else scratch.lineTo(p.x, p.y)
            }
            scratch.close()
            drawPath(scratch, color)
            // Same-colour hairline closes the antialiasing seams between neighbouring faces.
            if (face.material != GlobeAircraftMaterial.PROPELLER) drawPath(scratch, color, style = seam)
        }
    }

    private fun shade(material: GlobeAircraftMaterial, normal: GlobeVector, light: GlobeVector, toEye: GlobeVector, palette: GlobePalette): Color {
        if (material == GlobeAircraftMaterial.PROPELLER) return palette.ink.copy(alpha = 0.16f)
        val base = when (material) {
            GlobeAircraftMaterial.BODY -> Color(0xFFF4F6FB)
            GlobeAircraftMaterial.WING -> Color(0xFFD3DAE8)
            GlobeAircraftMaterial.ENGINE -> Color(0xFFBAC4D8)
            GlobeAircraftMaterial.ACCENT -> palette.brand
            else -> Color(0xFF1B2436)
        }
        val diffuse = max(normal dot light, 0.0)
        val half = (light + toEye).normalized()
        val gloss = max(normal dot half, 0.0).pow(if (material == GlobeAircraftMaterial.GLASS) 24.0 else 40.0) * 0.30
        val level = (0.40 + 0.62 * diffuse).toFloat()
        // Shadows lean blue, as they do under an open sky.
        return Color(
            red = (base.red * level * 0.97f + gloss.toFloat()).coerceIn(0f, 1f),
            green = (base.green * level * 0.99f + gloss.toFloat()).coerceIn(0f, 1f),
            blue = (base.blue * (level + 0.05f) + gloss.toFloat()).coerceIn(0f, 1f),
        )
    }

    // endregion
    // region Typography

    private fun DrawScope.drawLabels(view: GlobeView, scene: GlobeScene, aircraftPx: Float, palette: GlobePalette, text: TextMeasurer, free: Rect?, pictured: Boolean, flags: FontFamily?) {
        val taken = mutableListOf<Rect>()
        val plane = scene.aircraft?.takeIf { view.isVisible(it.position) }?.let { a ->
            view.project(a.position)?.let { Rect(it, aircraftPx * 0.55f) }
        }
        if (plane != null) taken += plane
        if (scene.declutterStops) scene.markers.forEach { marker ->
            view.project(marker.position)?.let { taken += Rect(it, 6.dp.toPx()) }
        }
        val style = TextStyle(color = palette.label, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp)
        val pads = Offset(8.dp.toPx(), 3.dp.toPx())
        val gap = 10.dp.toPx()
        val routeDots = scene.routes.flatMap { r -> r.points.filterIndexed { i, _ -> i % 2 == 0 } }.mapNotNull { if (view.isVisible(it)) view.project(it) else null }
        for (marker in scene.markers) {
            val label = marker.label ?: continue
            if (!view.isVisible(marker.position)) continue
            val at = view.project(marker.position) ?: continue
            if (at.x !in 0f..size.width || at.y !in 0f..size.height) continue
            val measured = text.measure(label, style)
            val flag = marker.flag?.takeIf { flags != null }
            val flagSize = if (flag == null) Size.Zero else Size(19.dp.toPx(), 13.dp.toPx())
            val space = if (flag == null) 0f else 5.dp.toPx()
            val box = Size(measured.size.width + flagSize.width + space + pads.x * 2, measured.size.height + pads.y * 2)
            val options = listOf(
                Offset(at.x - box.width / 2, at.y + gap), Offset(at.x - box.width / 2, at.y - gap - box.height),
                Offset(at.x + gap, at.y - box.height / 2), Offset(at.x - gap - box.width, at.y - box.height / 2),
            ).map { offset ->
                // Near the edge, slide the top and bottom candidates inward before testing collisions.
                val left = free?.left ?: 0f
                val right = free?.right ?: size.width
                val x = if (plane == null) offset.x else offset.x.coerceIn(left, maxOf(left, right - box.width))
                Rect(Offset(x, offset.y), box)
            }.filterNot { plane != null && plane.overlaps(it) }
            if (options.isEmpty()) continue
            val best = options.minBy { rect ->
                val area = free ?: Rect(0f, 0f, size.width, size.height)
                val outside = rect.left < area.left || rect.top < area.top || rect.right > area.right || rect.bottom > area.bottom
                (if (outside) 1000 else 0) + taken.count { it.overlaps(rect) } * 100 + routeDots.count { rect.inflate(gap / 3).contains(it) }
            }
            if (free != null && (best.left < free.left || best.top < free.top || best.right > free.right || best.bottom > free.bottom)) continue
            if (taken.any { it.overlaps(best) } && (scene.declutterStops || marker.kind == GlobeMarkerKind.ABANDONED)) continue
            drawRoundRect(palette.space.copy(alpha = 0.82f), best.topLeft, best.size, CornerRadius(8.dp.toPx()))
            if (flag != null && flags != null) drawGlobeFlag(flag, Rect(Offset(best.left + pads.x, best.center.y - flagSize.height / 2), flagSize), text, flags)
            drawText(measured, topLeft = best.topLeft + pads + Offset(flagSize.width + space, 0f))
            taken += best.inflate(4.dp.toPx())
        }
        // Country names help once the picture is regional; from afar they would only cover it.
        if (scene.territoryNames.isNotEmpty() && view.pose.range < 1.7 && view.pose.tiltDegrees < 45) {
            for (marker in scene.markers) view.project(marker.position)?.let { taken += Rect(it, 12.dp.toPx()) }
            routeDots.forEach { taken += Rect(it, 7.dp.toPx()) }
            if (free != null) {
                // Names never slip under buttons, header or telemetry.
                taken += Rect(0f, 0f, size.width, free.top)
                taken += Rect(free.right, 0f, size.width, size.height)
                taken += Rect(0f, free.bottom, size.width, size.height)
            }
            val hidden = Offset(-10_000f, -10_000f)
            val halo = if (pictured) Shadow(palette.night, blurRadius = 5.dp.toPx()) else null
            drawCountryLabels(labelRegions, scene.territoryNames, text, dark = true, excluded = taken, halo = halo) { point: GeoPoint ->
                val p = GlobeVector.of(point.lat, point.lon)
                if ((p dot view.eyeDirection) < cos(view.horizonAngle * 0.82)) hidden else view.project(p) ?: hidden
            }
        }
    }

    // endregion

    private companion object {
        val AIR = Color(0xFF6FA8F5)

        /** Sun altitudes in degrees. Fewer steps leave visible stripes; each one is another full-screen fill on an old phone. */
        val TWILIGHT_STEPS = List(16) { 1.0 - it * 19.0 / 15 }
        const val GLOW_TOLERANCE_PX = 2.0
        /** Width and strength of the shallow water along a drawn coast. */
        val SHELF = listOf(16f to 0.10f, 9f to 0.16f, 4f to 0.26f)
        val SHALLOWS = listOf(9f to 0.16f, 4.5f to 0.30f)
        val GLOW = listOf(15f to 0.05f, 11.5f to 0.07f, 8.5f to 0.10f, 6f to 0.15f, 4f to 0.25f)
        val ROUTE_ORDER = listOf(
            GlobeRouteKind.CONTEXT_ESTIMATE, GlobeRouteKind.ONWARD,
            GlobeRouteKind.ORIGINAL_PLAN, GlobeRouteKind.MISSING_TELEMETRY, GlobeRouteKind.REMAINING,
            GlobeRouteKind.ESTIMATED, GlobeRouteKind.RECORDED, GlobeRouteKind.LIVE,
        )

        /** Fixed seed: the same decorative sky on every platform and in every exported frame. */
        val STARS: List<List<GlobeVector>> = Random(1969).let { random ->
            listOf(420, 150, 40).map { n ->
                List(n) {
                    val z = random.nextDouble(-1.0, 1.0)
                    val a = random.nextDouble(0.0, 2 * PI)
                    val r = kotlin.math.sqrt(1 - z * z)
                    GlobeVector(r * cos(a), r * sin(a), z)
                }
            }
        }

        val GRATICULE: List<List<GlobeVector>> = buildList {
            for (lat in -60..60 step 30) add((0..120).map { GlobeVector.of(lat.toDouble(), it * 3.0 - 180) })
            for (lon in -180 until 180 step 30) add((0..50).map { GlobeVector.of(it * 3.0 - 75, lon.toDouble()) })
        }

        val FINE_GRATICULE: List<List<GlobeVector>> = buildList {
            for (lat in -85..85 step 5) for (part in 0 until 6) add((0..20).map { GlobeVector.of(lat.toDouble(), part * 60.0 + it * 3.0 - 180) })
            for (lon in -180 until 180 step 5) for (part in 0 until 3) add((0..20).map { GlobeVector.of(part * 60.0 + it * 3.0 - 90, lon.toDouble()) })
        }

        /** Subdivides long legs along the great circle so a line never cuts through the sphere. */
        fun smooth(points: List<GlobeVector>, maxStep: Double = 0.02): List<GlobeVector> {
            if (points.size < 2) return points
            val out = ArrayList<GlobeVector>(points.size * 2)
            out += points.first()
            for (i in 1 until points.size) {
                val steps = kotlin.math.ceil(GlobeVector.angle(points[i - 1], points[i]) / maxStep).toInt().coerceIn(1, 200)
                for (s in 1..steps) out += if (s == steps) points[i] else GlobeVector.slerp(points[i - 1], points[i], s.toDouble() / steps)
            }
            return out
        }
    }
}
