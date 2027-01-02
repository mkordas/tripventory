package io.tripventory.compose.aircraft

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Draws sheets of aircraft with the production renderer into `build/aircraft-gallery`, for people to look at. */
internal object AircraftGallery {
    /** Interface tests in the same process take the registration away when they end, so every picture makes sure of it. */
    @OptIn(InternalComposeUiApi::class)
    fun ready() = registerSkikoComposeImplementation()

    init {
        ready()
    }

    val studio: AircraftStudio by lazy { runBlocking { checkNotNull(AircraftStudio.open()) } }
    private val raster = AircraftRasterizer()

    class Shot(val label: String, val appearance: AircraftAppearance, val view: AircraftView = AircraftView.STILL)

    fun pixels(appearance: AircraftAppearance, width: Int, height: Int, view: AircraftView = AircraftView.STILL, samples: Int = 2): IntArray =
        IntArray(width * height).also { ready(); runBlocking { AircraftThumbnails.draw(studio, raster, appearance, view, it, width, height, samples) } }

    fun image(pixels: IntArray, width: Int, height: Int): Image {
        val bytes = ByteBuffer.allocate(width * height * 4).order(ByteOrder.LITTLE_ENDIAN).apply { asIntBuffer().put(pixels) }.array()
        val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
        return Image.makeFromBitmap(Bitmap().apply { installPixels(info, bytes, width * 4) })
    }

    fun sheet(name: String, shots: List<Shot>, columns: Int, width: Int, height: Int, background: Int = 0xff131a24.toInt()): File {
        val rows = (shots.size + columns - 1) / columns
        val surface = Surface.makeRasterN32Premul(columns * width, rows * (height + 18))
        surface.canvas.clear(background)
        val typeface = FontMgr.default.matchFamilyStyle("DejaVu Sans", FontStyle.NORMAL) ?: FontMgr.default.matchFamilyStyle(null, FontStyle.NORMAL)
        val font = Font(typeface, 11f)
        val ink = Paint().apply { color = if (background == -1) 0xff303840.toInt() else 0xffb8c4d4.toInt() }
        shots.forEachIndexed { i, shot ->
            val x = (i % columns * width).toFloat(); val y = (i / columns * (height + 18)).toFloat()
            surface.canvas.drawImageRect(image(pixels(shot.appearance, width, height, shot.view), width, height), Rect.makeXYWH(x, y, width.toFloat(), height.toFloat()))
            surface.canvas.drawString(shot.label, x + 6, y + height + 12, font, ink)
        }
        val file = File("build/aircraft-gallery/$name.png")
        file.parentFile.mkdirs()
        file.writeBytes(checkNotNull(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)).bytes)
        return file
    }
}

class AircraftGalleryTest {
    private val studio = AircraftGallery.studio

    @Test
    fun everyDescribedLiveryIsDrawnOnItsBestKnownAircraftFromBothSides() {
        val shots = studio.catalogue.liveries.flatMap { row ->
            val type = row.families.firstNotNullOfOrNull { f -> studio.catalogue.types.all.firstOrNull { studio.catalogue.airframes.getValue(it.airframe).family == f && it.icao in row.fleet } ?: studio.catalogue.types.all.firstOrNull { studio.catalogue.airframes.getValue(it.airframe).family == f } }
                ?: studio.selector.typeFor(row.slug, emptyList()) ?: studio.catalogue.types.icao("A320")!!
            val base = studio.resolver.of(type, row.slug)!!
            val look = AircraftAppearance(type, base.airframe, row.livery, base.markSha, base.airlineName)
            val label = "${row.slug} ${type.icao} ${row.until.take(4)}"
            listOf(AircraftGallery.Shot(label, look), AircraftGallery.Shot("", look, AircraftView.orbit(-27f + 180f, 11f, 5f)))
        }
        shots.chunked(48).forEachIndexed { i, part -> AircraftGallery.sheet("liveries-$i", part, 6, 330, 170) }
        assertTrue(shots.size > 200)
    }

    /** The three largest airlines of Poland on the types they fly, close enough to check every letter. */
    @Test
    fun lotRyanairAndWizzAreDrawnClose() {
        val studio = AircraftGallery.studio
        val shots = listOf("lot-polish-airlines" to "B38M", "lot-polish-airlines" to "B788", "lot-polish-airlines" to "E75S", "ryanair" to "B38M", "ryanair" to "B738", "wizz-air" to "A21N", "wizz-air" to "A320").flatMap { (slug, code) ->
            val look = studio.resolver.of(studio.catalogue.types.icao(code)!!, slug)!!
            listOf(AircraftView.orbit(0f, 3f, 0f), AircraftView.orbit(180f, 3f, 0f)).map { AircraftGallery.Shot("$slug $code", look, it) }
        }
        AircraftGallery.sheet("poland-close", shots, 2, 1100, 380)
    }

    /** The largest airlines of the world by passengers, for a comparison with photographs. */
    @Test
    fun largestAirlinesOfTheWorldAreDrawnLarge() {
        val slugs = listOf("american-airlines", "delta-air-lines", "southwest-airlines", "united-airlines", "alaska-airlines", "jetblue-airways", "spirit-airlines", "frontier-airlines", "air-canada",
            "aeromexico", "volaris", "latam-airlines-chile", "avianca", "azul-brazilian-airlines", "gol-linhas-aereas", "lufthansa", "air-france", "british-airways", "iberia", "vueling",
            "qatar-airways", "etihad-airways", "saudia", "ethiopian-airlines", "indigo", "air-india", "air-china", "china-eastern-airlines", "china-southern-airlines", "hainan-airlines", "xiamenair",
            "all-nippon-airways", "japan-airlines", "korean-air", "cathay-pacific", "singapore-airlines", "airasia", "lion-air", "garuda-indonesia", "vietnam-airlines", "vietjet-air", "thai-airways-international",
            "qantas", "air-new-zealand", "viva", "westjet", "virgin-australia", "cebu-pacific", "extra-afl")
        val studio = AircraftGallery.studio
        val shots = studio.catalogue.liveries.filter { it.slug in slugs && it.until.isEmpty() && it.families.isEmpty() }.sortedBy { slugs.indexOf(it.slug) }.flatMap { row ->
            val type = row.fleet.firstNotNullOfOrNull(studio.catalogue.types::icao)!!
            val look = studio.resolver.of(type, row.slug)!!
            listOf(AircraftGallery.Shot("${row.slug} ${type.icao}", look, AircraftView.orbit(0f, 3f, 0f)), AircraftGallery.Shot("", look, AircraftView.orbit(180f, 3f, 0f)))
        }
        assertEquals(slugs.size * 2, shots.size)
        shots.chunked(30).forEachIndexed { i, part -> AircraftGallery.sheet("world-$i", part, 2, 760, 264) }
    }

    /** Island and other small airlines, each on the types it is known for, for a comparison with photographs. */
    @Test
    fun smallAirlinesAreDrawnLarge() {
        val slugs = listOf("winair", "extra-sbu", "liat", "silver-airways", "bahamasair", "air-antilles", "extra-kap", "caribbean-airlines", "cayman-airways", "extra-fwi", "surinam-airways", "extra-iwy", "extra-cey",
            "extra-shh", "extra-dvr", "extra-svd", "air-greenland", "extra-ntr", "extra-vta", "aurigny-air-services", "extra-tpc", "firefly", "air-niugini")
        val studio = AircraftGallery.studio
        val rows = studio.catalogue.liveries.filter { it.slug in slugs }.sortedBy { slugs.indexOf(it.slug) }
        assertEquals(slugs.toSet(), rows.map { it.slug }.toSet())
        val shots = rows.flatMap { row ->
            val type = row.fleet.firstNotNullOf(studio.catalogue.types::icao)
            val base = studio.resolver.of(type, row.slug)!!
            val look = AircraftAppearance(type, base.airframe, row.livery, base.markSha, null)
            listOf(AircraftGallery.Shot("${row.slug} ${type.icao} ${row.until}", look, AircraftView.orbit(0f, 3f, 0f)), AircraftGallery.Shot("", look, AircraftView.orbit(180f, 3f, 0f)))
        }
        shots.chunked(30).forEachIndexed { i, part -> AircraftGallery.sheet("small-$i", part, 2, 760, 300) }
    }

    /** The airlines that fly the most from Polish airports, large enough to compare with photographs. */
    @Test
    fun airlinesOfPolishAirportsAreDrawnLarge() {
        val slugs = listOf("lot-polish-airlines", "ryanair", "extra-rys", "wizz-air", "extra-ent", "extra-tvs", "lufthansa", "klm", "easyjet", "norwegian-air-shuttle", "scandinavian-airlines",
            "swiss-international-air-lines", "austrian-airlines", "turkish-airlines", "emirates", "qatar-airways", "flydubai", "air-france", "british-airways", "finnair", "eurowings", "airbaltic",
            "tap-air-portugal", "aegean-airlines", "brussels-airlines", "air-dolomiti", "ajet", "pegasus-airlines", "extra-sxs", "extra-cai", "extra-sqp", "extra-msc", "extra-lbt", "extra-ocn",
            "extra-seh", "air-arabia", "extra-nos", "extra-fhy", "eurolot")
        val rows = AircraftGallery.studio.catalogue.liveries.filter { it.slug in slugs }.sortedBy { slugs.indexOf(it.slug) }
        assertEquals(slugs.toSet(), rows.map { it.slug }.toSet())
        val shots = rows.flatMap { row ->
            val studio = AircraftGallery.studio
            val type = row.fleet.firstNotNullOfOrNull(studio.catalogue.types::icao) ?: studio.selector.typeFor(row.slug, emptyList())!!
            val base = studio.resolver.of(type, row.slug)!!
            val look = AircraftAppearance(type, base.airframe, row.livery, base.markSha, base.airlineName)
            listOf(AircraftGallery.Shot("${row.slug} ${type.icao} ${row.until.take(4)}", look, AircraftView.orbit(0f, 3f, 0f)), AircraftGallery.Shot("", look, AircraftView.orbit(180f, 3f, 0f)), AircraftGallery.Shot("", look))
        }
        shots.chunked(27).forEachIndexed { i, part -> AircraftGallery.sheet("poland-$i", part, 3, 620, 220) }
    }

    @Test
    fun everyComposedLiveryIsDrawn() = runBlocking {
        val airlines = io.tripventory.compose.FlightReferenceNames.carriers()
        val looks = airlines.map { it.slug to studio.resolver.of(studio.catalogue.types.icao("A320"), it.slug)!! }.filter { it.second.livery.fidelity == LiveryFidelity.COMPOSED }
        looks.chunked(80).forEachIndexed { i, part -> AircraftGallery.sheet("composed-$i", part.map { AircraftGallery.Shot(it.first, it.second) }, 8, 250, 130) }
        println("COVERAGE airlines=${airlines.size} composed=${looks.size} neutral=${airlines.count { studio.resolver.of(studio.catalogue.types.icao("A320"), it.slug)!!.livery.fidelity == LiveryFidelity.NEUTRAL }}")
        assertTrue(looks.isNotEmpty())
    }

    /** Shapes of the most common airframes, in plain white and large, for a comparison with photographs. */
    @Test
    fun commonAirframesAreDrawnLarge() {
        val catalogue = studio.catalogue
        val plain = studio.resolver.of(catalogue.types.icao("A320"), "no-such-airline")!!.livery
        val ids = listOf("a320n", "b38m", "b738", "a359", "b789", "b77w", "a388", "b744", "a339", "a220", "e190", "cr9", "at72", "dh8d", "md80", "b752", "c208", "dhc6")
        val shots = ids.flatMap { id ->
            val look = AircraftAppearance(null, catalogue.airframes.getValue(id), plain, null, null)
            listOf(AircraftGallery.Shot(id, look, AircraftView.orbit(0f, 2f, 0f)), AircraftGallery.Shot("", look, AircraftView.orbit(-50f, 8f, 0f)), AircraftGallery.Shot("", look, AircraftView.orbit(-30f, -24f, 0f)))
        }
        shots.chunked(18).forEachIndexed { i, part -> AircraftGallery.sheet("shapes-$i", part, 3, 640, 280) }
    }

    @Test
    fun everyAirframeAndSpecialDesignIsDrawn() {
        val catalogue = studio.catalogue
        val neutral = studio.resolver.of(catalogue.types.icao("A320"), "no-such-airline")!!.livery
        assertEquals(LiveryFidelity.NEUTRAL, neutral.fidelity)
        catalogue.airframes.values.toList().chunked(60).forEachIndexed { i, part ->
            AircraftGallery.sheet("airframes-$i", part.map { AircraftGallery.Shot(it.id, AircraftAppearance(null, it, neutral, null, null)) }, 6, 300, 150)
        }
        AircraftGallery.sheet("specials", catalogue.specials.values.flatMap { s ->
            val look = AircraftAppearance(null, catalogue.airframes.getValue(catalogue.types.icao(s.type)!!.airframe), s.livery, studio.resolver.of(null, s.slug)!!.markSha, null, s.registration)
            listOf(AircraftGallery.Shot("${s.registration} ${s.slug}", look), AircraftGallery.Shot("", look, AircraftView.orbit(153f, 11f, 5f)))
        }, 4, 480, 250)
    }
}
