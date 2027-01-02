package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.tripventory.compose.KtorTravelDataApi
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.art.InMemoryPlaceArtByteSource
import io.tripventory.compose.art.LocalPlaceArtStore
import io.tripventory.compose.art.PlaceArtStore
import io.tripventory.compose.explore.map.AtlasBasemap
import io.tripventory.compose.explore.map.MapCameraState
import io.tripventory.compose.explore.map.OneThread
import io.tripventory.compose.explore.map.MapNodeLayer
import io.tripventory.compose.explore.map.MapNodeMetadata
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.explore.map.mapImages
import io.tripventory.shared.api.AttractionAchievementDto
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.art.PlaceArtAuthoring
import io.tripventory.shared.art.PlaceArtPack
import io.tripventory.shared.art.PlaceArtPackIndex
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.InkState
import io.tripventory.shared.explore.MapNode
import io.tripventory.shared.offline.OfflineOutbox
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Compare the shipped pack to the reviewed registry and render the bundled resources in Explore. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class PlaceArtShardPreviewTest {
    // Skiko is shared with the JVM artwork CLI and renderer tests in this worker.
    // Clearing its registry here invalidates the process-wide PlaceArtSkikoBootstrap.
    @BeforeTest
    fun initSkiko() { registerSkikoComposeImplementation() }

    @Test
    fun reviewedShardResolvesOnMapAndOpensPlaceDetail() {
        val root = listOf(File("."), File("..")).first { File(it, "catalogue-art").isDirectory }
        val registry = listOf("01", "02", "03", "04", "05", "06", "07", "08").flatMap { shard ->
            File(root, "catalogue-art/registry/non-unesco-$shard.tsv").readLines()
                .filter { it.startsWith("sight-") }.map { it.split('\t') }
                .also { assertEquals(if (shard == "08") 25 else 26, it.size, "non-unesco/$shard") }
        } + (1..26).flatMap { number ->
            val shard = number.toString().padStart(2, '0')
            File(root, "catalogue-art/registry/unesco-cultural-$shard.tsv").readLines()
                .filter { it.startsWith("unesco-") || it.startsWith("sight-") }.map { it.split('\t') }
                .also { assertEquals(if (number in setOf(1, 5) || number >= 20) 39 else 40, it.size, "unesco-cultural/$shard") }
        } + (1..6).flatMap { number ->
            val shard = number.toString().padStart(2, '0')
            File(root, "catalogue-art/registry/unesco-natural-$shard.tsv").readLines()
                .filter { it.startsWith("unesco-") || it.startsWith("sight-") }.map { it.split('\t') }
                .also { assertEquals(if (number in setOf(1, 5)) 38 else 40, it.size, "unesco-natural/$shard") }
        }
        assertEquals(1474, registry.size)
        val pack = PlaceArtPack.write(registry.map { row ->
            val key = row.first()
            val directory = when (key) {
                "sight-matterhorn", "sight-eiffel-tower", "sight-taj-mahal" -> "production"
                else -> row[2]
            }
            val filename = if (key == "sight-taj-mahal") "unesco-0252" else key
            PlaceArtAuthoring.parse(key, File(root, "catalogue-art/places/$directory/$filename.svg").readText())
        })
        assertEquals(registry.map { it.first() }.sorted(), PlaceArtPackIndex.decode(pack.indexBytes).artKeys())
        val reference = PlaceArtStore(InMemoryPlaceArtByteSource(pack))
        val store = PlaceArtStore.default
        runBlocking {
            UiStrings.ensureLoaded(UiLanguages.fromTag("pl"))
            assertTrue(WorldMapData.ensureLoaded().isNotEmpty())
            for ((key) in registry) {
                val shipped = assertNotNull(store.get(key), key)
                assertEquals(reference.get(key), shipped.copy(artKey = key), key)
                for (dark in listOf(false, true)) {
                    assertNotNull(store.mapGlyph(key, io.tripventory.compose.art.InkState.INKED, 24, dark), key)
                }
            }
        }
        fun checkPlace(id: String, title: String, category: String, point: GeoPoint) {
            val key = registry.single { it[1] == id }.first()
            openFromMap(store, key, id, title, category, point)
        }
        checkPlace("iceland", "Islandia", "ISLAND", GeoPoint(64.9631, -19.0208))
        checkPlace("malta", "Malta", "ISLAND", GeoPoint(35.9375, 14.3754))
        checkPlace("svalbard", "Svalbard", "ISLAND", GeoPoint(78.2232, 15.6267))
        checkPlace("cuba", "Kuba", "ISLAND", GeoPoint(21.5218, -77.7812))
        checkPlace("jamaica", "Jamajka", "ISLAND", GeoPoint(18.1096, -77.2975))
        checkPlace("saint-lucia", "Saint Lucia", "ISLAND", GeoPoint(13.9094, -60.9789))
        checkPlace("table-mountain", "Table Mountain", "PEAK", GeoPoint(-33.9628, 18.4098))
        checkPlace("madagascar", "Madagaskar", "ISLAND", GeoPoint(-18.7669, 46.8691))
        checkPlace("masai-mara", "Masai Mara", "PARK", GeoPoint(-1.4061, 35.0))
        checkPlace("lalibela", "Kościoły Lalibeli", "LANDMARK", GeoPoint(12.0319, 39.0472))
        checkPlace("burj-khalifa", "Burdż Chalifa", "LANDMARK", GeoPoint(25.1972, 55.2744))
        checkPlace("etosha", "Park Narodowy Etosha", "PARK", GeoPoint(-18.8556, 16.3294))
        checkPlace("seychelles-la-digue", "La Digue, Seszele", "ISLAND", GeoPoint(-4.3639, 55.8394))
        checkPlace("valley-of-the-kings", "Dolina Królów", "LANDMARK", GeoPoint(25.7402, 32.6014))
        checkPlace("sydney-harbour-bridge", "Most Sydney Harbour Bridge", "LANDMARK", GeoPoint(-33.8523, 151.2108))
        checkPlace("tiger-nest-monastery", "Klasztor Tygrysie Gniazdo", "LANDMARK", GeoPoint(27.4917, 89.3636))
        checkPlace("borneo", "Borneo", "ISLAND", GeoPoint(0.9619, 114.5548))
        checkPlace("golden-temple-amritsar", "Złota Świątynia w Amritsarze", "LANDMARK", GeoPoint(31.62, 74.8765))
        checkPlace("arabian-rub-al-khali", "Pustynia Rub al-Chali", "DESERT", GeoPoint(20.0, 51.0))
        checkPlace("shishapangma", "Sziszapangma", "PEAK", GeoPoint(28.3525, 85.7792))
        checkPlace("ranthambore", "Park Narodowy Ranthambore", "PARK", GeoPoint(26.0173, 76.5026))
        checkPlace("fushimi-inari", "Fushimi Inari", "LANDMARK", GeoPoint(34.9671, 135.7727))
        checkPlace("petronas-towers", "Wieże Petronas", "LANDMARK", GeoPoint(3.1579, 101.7116))
        checkPlace("manaslu", "Manaslu", "PEAK", GeoPoint(28.5497, 84.5597))
        checkPlace("milford-sound", "Milford Sound", "LANDMARK", GeoPoint(-44.6414, 167.8974))
        checkPlace("wat-arun", "Wat Arun", "LANDMARK", GeoPoint(13.7437, 100.4889))
        checkPlace("son-doong", "Jaskinia Sơn Đoòng", "CAVE", GeoPoint(17.4586, 106.2864))
        checkPlace("cn-tower", "CN Tower", "LANDMARK", GeoPoint(43.6426, -79.3871))
        checkPlace("niagara-falls", "Wodospad Niagara", "WATERFALL", GeoPoint(43.0962, -79.0377))
        checkPlace("grand-palace-bangkok", "Wielki Pałac w Bangkoku", "LANDMARK", GeoPoint(13.75, 100.4913))
        checkPlace("broad-peak", "Broad Peak", "PEAK", GeoPoint(35.8108, 76.5683))
        checkPlace("dachstein-ice-cave", "Jaskinia lodowa Dachstein", "CAVE", GeoPoint(47.5333, 13.6167))
        checkPlace("banff", "Park Narodowy Banff", "PARK", GeoPoint(51.4968, -115.9281))
        checkPlace("louvre", "Luwr", "LANDMARK", GeoPoint(48.8606, 2.3376))
        checkPlace("mont-blanc", "Mont Blanc", "PEAK", GeoPoint(45.8326, 6.8652))
        checkPlace("fingal-cave", "Jaskinia Fingala", "CAVE", GeoPoint(56.4328, -6.3394))
        checkPlace("santorini-oia", "Oia", "LANDMARK", GeoPoint(36.4618, 25.3753))
        checkPlace("hungarian-parliament", "Parlament w Budapeszcie", "LANDMARK", GeoPoint(47.5071, 19.0456))
        checkPlace("skogafoss", "Skógafoss", "WATERFALL", GeoPoint(63.5321, -19.5114))
        checkPlace("trevi-fountain", "Fontanna di Trevi", "LANDMARK", GeoPoint(41.9009, 12.4833))
        checkPlace("rysy", "Rysy", "PEAK", GeoPoint(49.1794, 20.088))
        checkPlace("golden-gate-bridge", "Most Golden Gate", "LANDMARK", GeoPoint(37.8199, -122.4783))
        checkPlace("yosemite-falls", "Wodospad Yosemite", "WATERFALL", GeoPoint(37.7583, -119.5952))
        checkPlace("zion", "Park Narodowy Zion", "PARK", GeoPoint(37.2982, -113.0263))
        checkPlace("st-peters-basilica", "Bazylika św. Piotra", "LANDMARK", GeoPoint(41.9022, 12.4539))
        checkPlace("sugarloaf-mountain", "Głowa Cukru", "PEAK", GeoPoint(-22.9486, -43.1566))
        checkPlace("lake-titicaca", "Jezioro Titicaca", "LANDMARK", GeoPoint(-15.8402, -69.3))
        checkPlace("angel-falls", "Wodospad Angel", "WATERFALL", GeoPoint(5.9677, -62.5362))
        checkPlace("mount-erebus", "Erebus", "VOLCANO", GeoPoint(-77.5283, 167.1531))
        checkPlace("1550", "Asmara", "LANDMARK", GeoPoint(15.33528, 38.93583))
        checkPlace("15", "Aksum", "LANDMARK", GeoPoint(14.13019, 38.71861))
        checkPlace("1295", "Fort Jesus w Mombasie", "LANDMARK", GeoPoint(-4.06278, 39.67944))
        checkPlace("great-mosque-djenne", "Wielki Meczet w Djenné", "LANDMARK", GeoPoint(13.9054, -4.5556))
        checkPlace("1268", "Agadez", "LANDMARK", GeoPoint(16.97361, 7.99139))
        checkPlace("26", "Wyspa Gorée", "LANDMARK", GeoPoint(14.66722, -17.40083))
        checkPlace("1099", "Mapungubwe", "LANDMARK", GeoPoint(-22.19250, 29.23889))
        checkPlace("191", "Dżamila", "LANDMARK", GeoPoint(36.32056, 5.73667))
        checkPlace("194", "Timgad", "LANDMARK", GeoPoint(35.48417, 6.46886))
        checkPlace("276", "Samarra", "LANDMARK", GeoPoint(34.23321, 43.83805))
        checkPlace("294", "Baalbek", "LANDMARK", GeoPoint(34.00259, 36.20417))
        checkPlace("170", "Medyna w Fezie", "LANDMARK", GeoPoint(34.05885, -4.98149))
        checkPlace("433", "Fort Bahla", "LANDMARK", GeoPoint(22.96417, 57.30111))
        checkPlace("1293", "Hegra", "LANDMARK", GeoPoint(26.78361, 37.95500))
        checkPlace("22", "Bosra", "LANDMARK", GeoPoint(32.51868, 36.47965))
        checkPlace("1769", "Sidi Bou Saïd", "LANDMARK", GeoPoint(36.87103, 10.34864))
        checkPlace("192", "Szibam", "LANDMARK", GeoPoint(15.92694, 48.62667))
        checkPlace("211", "Minaret w Dżam", "LANDMARK", GeoPoint(34.39642, 64.51589))
        checkPlace("321", "Bagerhat", "LANDMARK", GeoPoint(22.66667, 89.80000))
        checkPlace("1113", "Tulou w Fujianie", "LANDMARK", GeoPoint(24.67322, 117.07669))
        checkPlace("881", "Świątynia Nieba", "LANDMARK", GeoPoint(39.88217, 116.40667))
        checkPlace("438", "Wielki Mur Chiński", "LANDMARK", GeoPoint(40.03923, 111.34474))
        checkPlace("1503", "Nan Madol", "LANDMARK", GeoPoint(6.83972, 158.33083))
        checkPlace("251", "Fort w Agrze", "LANDMARK", GeoPoint(27.17981, 78.02153))
        checkPlace("241", "Hampi", "LANDMARK", GeoPoint(15.31444, 76.47167))
        checkPlace("233", "Kutb Minar", "LANDMARK", GeoPoint(28.52583, 77.18528))
        checkPlace("1544", "Jazd", "LANDMARK", GeoPoint(31.89611, 54.36454))
        checkPlace("1106", "Pasargady", "LANDMARK", GeoPoint(30.19383, 53.16729))
        checkPlace("1315", "Szusztar", "LANDMARK", GeoPoint(32.01861, 48.83583))
        checkPlace("775", "Kopuła Genbaku", "LANDMARK", GeoPoint(34.39556, 132.45361))
        checkPlace("734", "Shirakawa-gō i Gokayama", "LANDMARK", GeoPoint(36.33611, 136.90743))
        checkPlace("1103", "Mauzoleum Ahmeda Jasawiego", "LANDMARK", GeoPoint(43.29769, 68.27106))
        checkPlace("1667", "Koh Ker", "LANDMARK", GeoPoint(13.78306, 104.53722))
        checkPlace("817", "Twierdza Hwaseong", "LANDMARK", GeoPoint(37.27222, 127.00833))
        checkPlace("1587", "Równina Dzbanów", "LANDMARK", GeoPoint(19.41922, 103.22752))
        checkPlace("451", "Fort Galle", "LANDMARK", GeoPoint(6.02805, 80.21635))
        checkPlace("121", "Dolina Katmandu", "LANDMARK", GeoPoint(27.70160, 85.35679))
        checkPlace("722", "Tarasy ryżowe Kordylierów", "LANDMARK", GeoPoint(16.86572, 121.05722))
        checkPlace("576", "Ajutthaja", "LANDMARK", GeoPoint(14.34778, 100.56056))
        checkPlace("678", "Zabytki Huế", "LANDMARK", GeoPoint(16.43707, 107.57658))
        checkPlace("948", "Stare miasto Hội An", "LANDMARK", GeoPoint(15.88333, 108.33333))
        checkPlace("806", "Hallstatt", "LANDMARK", GeoPoint(47.55944, 13.64639))
        checkPlace("958", "Stare miasto w Baku", "LANDMARK", GeoPoint(40.36667, 49.83333))
        checkPlace("857", "Grand-Place w Brukseli", "LANDMARK", GeoPoint(50.84668, 4.35242))
        checkPlace("946", "Stary Most w Mostarze", "LANDMARK", GeoPoint(43.33731, 17.81500))
        checkPlace("300", "Stary Québec", "LANDMARK", GeoPoint(46.80944, -71.21056))
        checkPlace("1243", "Tarasy winnic Lavaux", "LANDMARK", GeoPoint(46.49194, 6.74611))
        checkPlace("617", "Český Krumlov", "LANDMARK", GeoPoint(48.81069, 14.31503))
        checkPlace("732", "Kutná Hora", "LANDMARK", GeoPoint(49.95490, 15.27878))
        checkPlace("3", "Katedra w Akwizgranie", "LANDMARK", GeoPoint(50.77475, 6.08392))
        checkPlace("272", "Lubeka", "LANDMARK", GeoPoint(53.86565, 10.68648))
        checkPlace("896", "Wyspa Muzeów w Berlinie", "LANDMARK", GeoPoint(52.51972, 13.39861))
        checkPlace("624", "Bamberg", "LANDMARK", GeoPoint(49.89167, 10.88889))
        checkPlace("975", "Kopalnia Zollverein", "LANDMARK", GeoPoint(51.49139, 7.04611))
        checkPlace("696", "Zamek Kronborg", "LANDMARK", GeoPoint(56.03889, 12.62083))
        checkPlace("781", "Cuenca", "LANDMARK", GeoPoint(40.07794, -2.13137))
        checkPlace("803", "Las Médulas", "LANDMARK", GeoPoint(42.44368, -6.78961))
        checkPlace("311", "Akwedukt w Segowii", "LANDMARK", GeoPoint(40.94847, -4.11675))
        checkPlace("822", "Stare miasto w Tallinnie", "LANDMARK", GeoPoint(59.43700, 24.74000))
        checkPlace("583", "Twierdza Suomenlinna", "LANDMARK", GeoPoint(60.14722, 24.98722))
        checkPlace("1256", "Bordeaux", "LANDMARK", GeoPoint(44.83889, -0.57222))
        checkPlace("81", "Katedra w Chartres", "LANDMARK", GeoPoint(48.44750, 1.48722))
        checkPlace("345", "Carcassonne", "LANDMARK", GeoPoint(43.20706, 2.36366))
        checkPlace("344", "Pont du Gard", "LANDMARK", GeoPoint(43.94722, 4.53528))
        checkPlace("428", "Bath", "LANDMARK", GeoPoint(51.38131, -2.35906))
        checkPlace("1594", "Obserwatorium Jodrell Bank", "LANDMARK", GeoPoint(53.23392, -2.30386))
        checkPlace("728", "Edynburg", "LANDMARK", GeoPoint(55.95000, -3.21667))
        checkPlace("393", "Delfy", "LANDMARK", GeoPoint(38.48149, 22.49617))
        checkPlace("491", "Epidauros", "LANDMARK", GeoPoint(37.60000, 23.08056))
        checkPlace("97", "Split", "LANDMARK", GeoPoint(43.50889, 16.43917))
        checkPlace("757", "Skellig Michael", "LANDMARK", GeoPoint(51.77194, -10.53861))
        checkPlace("990", "Asyż", "LANDMARK", GeoPoint(43.06458, 12.59750))
        checkPlace("718", "Rezerwat okapi", "PARK", GeoPoint(2.00000, 28.50000))
        checkPlace("9", "Góry Semien", "PARK", GeoPoint(13.18333, 38.06667))
        checkPlace("1430", "Namib", "PARK", GeoPoint(-24.88528, 15.40778))
        checkPlace("185", "Aldabra", "PARK", GeoPoint(-9.41667, 46.41667))
        checkPlace("1186", "Wadi al-Hitan", "PARK", GeoPoint(29.33333, 30.18333))
        checkPlace("1263", "Sokotra", "PARK", GeoPoint(12.42687, 53.29321))
        checkPlace("1094", "Purnululu", "PARK", GeoPoint(-17.50000, 128.50000))
        checkPlace("640", "Wulingyuan", "PARK", GeoPoint(29.33333, 110.50000))
        checkPlace("955", "Lorentz", "PARK", GeoPoint(-4.75000, 137.83333))
        checkPlace("337", "Kaziranga", "PARK", GeoPoint(26.66667, 93.41667))
        checkPlace("1505", "Pustynia Lut", "PARK", GeoPoint(30.21611, 58.83889))
        checkPlace("663", "Shirakami-Sanchi", "PARK", GeoPoint(40.45250, 140.11556))
        checkPlace("1252", "Pamir", "PARK", GeoPoint(38.76500, 72.30528))
        checkPlace("71", "Dinosaur Provincial Park", "PARK", GeoPoint(50.76778, -111.49222))
        checkPlace("720", "Kopalnia Messel", "PARK", GeoPoint(49.91800, 8.75700))
        checkPlace("1149", "Fiord Ilulissat", "PARK", GeoPoint(69.13333, -49.50000))
        checkPlace("plitvice-lakes", "Jeziora Plitwickie", "PARK", GeoPoint(44.87778, 15.61444))
        checkPlace("bialowieza", "Puszcza Białowieska", "PARK", GeoPoint(52.72750, 23.94014))
        checkPlace("754", "Bajkał", "PARK", GeoPoint(53.17361, 107.66250))
        checkPlace("134", "Parki Redwood", "PARK", GeoPoint(41.37389, -123.99806))
        checkPlace("937", "Półwysep Valdés", "PARK", GeoPoint(-42.50000, -64.00000))
        checkPlace("1611", "Park Narodowy Lençóis Maranhenses", "PARK", GeoPoint(-2.53667, -43.06361))
        checkPlace("1", "Wyspy Galápagos", "PARK", GeoPoint(-0.68986, -90.50132))
        checkPlace("701", "Park Narodowy Canaima", "PARK", GeoPoint(5.33799, -62.03788))
        checkPlace("398", "Castel del Monte", "LANDMARK", GeoPoint(41.08481, 16.27094))
        checkPlace("830", "Wybrzeże Amalfitańskie", "LANDMARK", GeoPoint(40.63333, 14.60278))
        checkPlace("550", "San Gimignano", "LANDMARK", GeoPoint(43.46806, 11.04167))
        checkPlace("787", "Trulli z Alberobello", "LANDMARK", GeoPoint(40.78428, 17.23794))
        checkPlace("394", "Wenecja i jej laguna", "LANDMARK", GeoPoint(45.43431, 12.33894))
        checkPlace("818", "Wiatraki w Kinderdijk", "LANDMARK", GeoPoint(51.88250, 4.64944))
        checkPlace("847", "Zamek w Malborku", "LANDMARK", GeoPoint(54.04100, 19.02972))
        checkPlace("30", "Stare Miasto w Warszawie", "LANDMARK", GeoPoint(52.25000, 21.01300))
        checkPlace("835", "Stare Miasto w Toruniu", "LANDMARK", GeoPoint(53.01056, 18.60417))
        checkPlace("564", "Stare Miasto w Zamościu", "LANDMARK", GeoPoint(50.71694, 23.25278))
        checkPlace("755", "Historyczne centrum Porto", "LANDMARK", GeoPoint(41.14167, -8.61667))
        checkPlace("1590", "Bom Jesus do Monte", "LANDMARK", GeoPoint(41.55494, -8.37703))
        checkPlace("980", "Kreml kazański", "LANDMARK", GeoPoint(55.79945, 49.10646))
        checkPlace("544", "Pogost w Kiży", "LANDMARK", GeoPoint(62.06758, 35.22436))
        checkPlace("622", "Vlkolínec", "LANDMARK", GeoPoint(49.03917, 19.27833))
        checkPlace("731", "Hanzeatyckie miasto Visby", "LANDMARK", GeoPoint(57.64167, 18.29583))
        checkPlace("849", "Troja", "LANDMARK", GeoPoint(39.95644, 26.23900))
        checkPlace("1572", "Göbekli Tepe", "LANDMARK", GeoPoint(37.22324, 38.92236))
        checkPlace("485", "Hierapolis-Pamukkale", "LANDMARK", GeoPoint(37.92389, 29.12333))
        checkPlace("78", "Independence Hall", "LANDMARK", GeoPoint(39.94861, -75.15000))
        checkPlace("936", "Jaskinia Rąk, Río Pinturas", "LANDMARK", GeoPoint(-47.15000, -70.66667))
        checkPlace("567", "Tiwanaku", "LANDMARK", GeoPoint(-16.55500, -68.67328))
        checkPlace("445", "Brasília", "LANDMARK", GeoPoint(-15.78333, -47.90000))
        checkPlace("easter-island-moai", "Moai z Wyspy Wielkanocnej", "LANDMARK", GeoPoint(-27.07440, -109.36568))
        checkPlace("1174", "Park Narodowy Chiribiquete", "LANDMARK", GeoPoint(0.52528, -72.79722))
        checkPlace("840", "Dolina Viñales", "LANDMARK", GeoPoint(22.61667, -83.71667))
        checkPlace("tikal", "Tikal", "LANDMARK", GeoPoint(17.21667, -89.61667))
        checkPlace("560", "Paquimé", "LANDMARK", GeoPoint(30.36713, -107.94812))
        checkPlace("1136", "Dom Luisa Barragána", "LANDMARK", GeoPoint(19.41120, -99.19235))
        checkPlace("teotihuacan", "Teotihuacan", "LANDMARK", GeoPoint(19.69167, -98.84167))
        checkPlace("1624", "Chankillo", "LANDMARK", GeoPoint(-9.53760, -78.20865))
        checkPlace("nazca-lines", "Rysunki z Nazca", "LANDMARK", GeoPoint(-14.72583, -75.14861))
    }

    private fun openFromMap(
        store: PlaceArtStore,
        key: String,
        id: String,
        title: String,
        category: String,
        point: GeoPoint,
    ) {
        val node = MapNode.Place(id, point)
        val metadata = MapNodeMetadata(title, inkState = InkState.INKED, artKey = key, categoryCode = category)
        val size = IntSize(780, 1688)
        val camera = MapCameraState(point, 6.0).apply { updateViewport(size, 2f) }
        val opened = mutableStateOf<String?>(null)
        val outbox = OfflineOutbox(namespace = "place-art-preview")
        val client = HttpClient(MockEngine { respond("", HttpStatusCode.ServiceUnavailable) })
        val api = object : TravelDataApi by KtorTravelDataApi(client, "https://api.tripventory.test") {
            override suspend fun attractionAchievements(attractionId: String): List<AttractionAchievementDto> = emptyList()

            override suspend fun entityDetail(entityId: String): EntityDetailDto? =
                if (entityId != id) null else EntityDetailDto(
                    id, "ATTRACTION", title, "ACTIVE", categoryCode = category,
                    latitude = point.lat, longitude = point.lon, visited = true, artKey = key,
                )
        }
        val thread = OneThread()
        val before = mapImages.used
        val scene = ImageComposeScene(size.width, size.height, Density(2f), coroutineContext = thread) {
            TripventoryTheme {
                CompositionLocalProvider(
                    LocalUiStrings provides UiStrings(UiLanguages.fromTag("pl")),
                    LocalPlaceArtStore provides store,
                ) {
                    Surface(Modifier.fillMaxSize()) {
                        val target = opened.value
                        if (target == null) {
                            Box(Modifier.fillMaxSize()) {
                                AtlasBasemap(camera, modifier = Modifier.fillMaxSize())
                                MapNodeLayer(
                                    camera, listOf(node), selectedId = null, modifier = Modifier.fillMaxSize(),
                                    onTap = { opened.value = (it as MapNode.Place).id },
                                    nodeMetadata = { metadata }, showSinglePlaceLabel = true,
                                )
                            }
                        } else {
                            EntityDetailPage(api, outbox, "place-art-preview", target, {}, {}, {})
                        }
                    }
                }
            }
        }
        try {
            var frame = 0L
            fun capture(tag: String, name: String): SemanticsNode {
                fun matching() = scene.semanticsOwners.firstNotNullOfOrNull { find(it.unmergedRootSemanticsNode, tag) }
                // Drawings are decoded in the background, so the number of frames until they show is not fixed.
                for (n in 0 until 400) {
                    thread.run()
                    scene.render(frame++ * 32_000_000L).close()
                    if (n >= 5 && matching() != null) break
                    if (n >= 5) Thread.sleep(5)
                }
                val matched = assertNotNull(matching(), tag)
                System.getenv("TRIPVENTORY_EXPLORE_PREVIEW_DIR")?.takeIf { it.isNotBlank() }?.let { dir ->
                    scene.render(frame++ * 32_000_000L).use { image ->
                        File(dir).apply { mkdirs() }.resolve("$id-$name.png")
                            .writeBytes(assertNotNull(image.encodeToData(EncodedImageFormat.PNG)).bytes)
                    }
                }
                return matched
            }
            val marker = capture("explore-map-art-$key", "map")
            assertTrue(marker.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
            assertEquals(id, opened.value)
            capture("entity-place-art-ready-inked", "detail")
            if (id == "milford-sound") {
                fun showsFjord(node: SemanticsNode): Boolean =
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "Fiord" } == true ||
                        node.children.any(::showsFjord)
                assertTrue(scene.semanticsOwners.any { showsFjord(it.unmergedRootSemanticsNode) }, "Milford Sound label")
            }
        } finally {
            try { thread.close(scene, before) } finally { client.close() }
        }
    }

    private fun find(node: SemanticsNode, tag: String): SemanticsNode? {
        if (node.config.getOrNull(SemanticsProperties.TestTag) == tag) return node
        return node.children.firstNotNullOfOrNull { find(it, tag) }
    }
}
