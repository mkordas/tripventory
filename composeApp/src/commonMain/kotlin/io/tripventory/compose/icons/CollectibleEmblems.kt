package io.tripventory.compose.icons

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** The collectible categories that carry an emblem. Each one has its own vector icon in [CollectibleEmblems]. */
enum class CollectibleCategory {
    UNESCO, LANDMARK, CAPITAL, ISLAND, NATIONAL_PARK, MOUNTAIN_PEAK, VOLCANO, WATERFALL, CAVE, DESERT, TRANSPORT_HUB,
    MONUMENT, GLACIER, CANYON, CAPE, RUINS, SACRED, CASTLE, OLD_TOWN, PREHISTORIC, INDUSTRIAL, LANDSCAPE, RIVER, LAKE;

    companion object {
        /**
         * The emblem for a `place_detail.category_code` (`LANDMARK`, `PARK`, `PEAK`, `GLACIER`, ...) or an emblem name; `null` when the
         * code names none. The place codes differ from the emblem names for parks and peaks, so they are mapped here, once.
         */
        fun fromPlaceCode(code: String?): CollectibleCategory? = when (val normalized = code?.trim()?.uppercase()) {
            null, "" -> null
            "PARK" -> NATIONAL_PARK
            "PEAK" -> MOUNTAIN_PEAK
            else -> entries.firstOrNull { it.name == normalized }
        }
    }
}

/**
 * Small pure-Kotlin vector emblems (24 dp, one solid colour) for the collectible categories. They are written out as path data, like
 * [io.tripventory.compose.StatIcons], so no icon package is pulled in; tint them with the rarity colour at the call site.
 */
internal object CollectibleEmblems {
    private fun emblem(name: String, pathData: String, fillType: PathFillType = PathFillType.NonZero): ImageVector =
        ImageVector.Builder(name = "Tripventory.$name", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(pathData = addPathNodes(pathData), pathFillType = fillType, fill = SolidColor(Color.Black))
            .build()

    /** A ring with a centre dot: the World Heritage roundel. */
    val Unesco: ImageVector = emblem(
        "Unesco",
        "M12 2A10 10 0 1 0 12 22A10 10 0 1 0 12 2Z M12 5.5A6.5 6.5 0 1 0 12 18.5A6.5 6.5 0 1 0 12 5.5Z M12 9A3 3 0 1 0 12 15A3 3 0 1 0 12 9Z",
        PathFillType.EvenOdd
    )

    /** A map pin. */
    val Landmark: ImageVector = emblem(
        "Landmark",
        "M12 2C8.1 2 5 5.1 5 9C5 14.2 12 22 12 22S19 14.2 19 9C19 5.1 15.9 2 12 2Z M12 6.5A2.5 2.5 0 1 0 12 11.5A2.5 2.5 0 1 0 12 6.5Z",
        PathFillType.EvenOdd
    )

    /** A five-point star. */
    val Capital: ImageVector = emblem("Capital", "M12 2L14.9 8.6L22 9.3L16.6 14L18.2 21L12 17.3L5.8 21L7.4 14L2 9.3L9.1 8.6Z")

    /** Water with a rising island. */
    val Island: ImageVector = emblem("Island", "M2 17H22V19.5H2Z M6 17A6 6 0 0 1 18 17Z")

    /** A conifer tree. */
    val NationalPark: ImageVector = emblem(
        "NationalPark",
        "M12 2L6 11H9L4 18H11V22H13V18H20L15 11H18Z"
    )

    /** A single peak. */
    val MountainPeak: ImageVector = emblem("MountainPeak", "M2 20L9 6L13 13L16 9L22 20Z")

    /** A cone with a plume of smoke above. */
    val Volcano: ImageVector = emblem("Volcano", "M3 21L10 9H14L21 21Z M9 7Q11 3 10 1Q13 3 15 7Z")

    /** A broken cliff lip, flowing curtains and a rippling plunge pool. */
    val Waterfall: ImageVector = emblem(
        "Waterfall",
        "M1 4L5 2L9 4L14 3L18 5L23 4V8L19 9V12L17 14V17L14 18L15 14L16 10L13 9L12 12L12 16L10 18L8 16L9 12L10 8L7 7L6 12L6 15L4 17L2 15L3 11L4 7L1 8Z M1 19Q4 17 7 19T13 19T19 19Q21 18 23 19V21Q20 20 18 21T12 21T6 21Q3 20 1 21Z"
    )

    /** A river winding from a mountain towards the viewer. */
    val River: ImageVector = emblem(
        "River",
        "M2 9L8 2L12 7L15 4L22 9Z M11 10H14Q11 12 15 14Q22 17 17 22H5Q13 18 8 15Q4 12 11 10Z"
    )

    /** A mountain over its broken reflection. */
    val Lake: ImageVector = emblem(
        "Lake",
        "M2 12L8 4L12 9L15 6L22 12Z M2 14H22V16H2Z M5 18H19V20H5Z M9 22H15V23.5H9Z"
    )

    /** Collection emblem: a globe with a star, distinct from an individual map pin. */
    val WorldIcons: ImageVector = emblem(
        "WorldIcons",
        "M10 3A9 9 0 1 0 21 15L19 14A7 7 0 0 1 15 19L13 16L14 13L10 11L8 13L5 11L4 8L7 5L10 5Z M18 1L19.6 5.4L24 7L19.6 8.6L18 13L16.4 8.6L12 7L16.4 5.4Z"
    )

    /** An arched cave mouth. */
    val Cave: ImageVector = emblem("Cave", "M2 21V12A10 10 0 0 1 22 12V21H17V12A5 5 0 0 0 7 12V21Z")

    /** A dune under a sun. */
    val Desert: ImageVector = emblem(
        "Desert",
        "M2 18Q8 10 14 15Q18 11 22 13V20H2Z M17 2A3 3 0 1 0 17 8A3 3 0 1 0 17 2Z"
    )

    /** A classical temple front: pediment, columns and steps, the mark of a cultural monument. */
    val Monument: ImageVector = emblem(
        "Monument",
        "M12 2L2 8V10H22V8Z M4 11H7V18H4Z M10.5 11H13.5V18H10.5Z M17 11H20V18H17Z M2 19H22V22H2Z"
    )

    /** An ice crystal: a six-armed snowflake. */
    val Glacier: ImageVector = emblem(
        "Glacier",
        "M11 2H13V7.3L16.6 5.2L17.6 6.9L13 9.6V11.4L14.6 10.5L18.1 12.5L17.1 14.2L13 11.8V14.4L16.6 16.5L15.6 18.2L13 16.7V22H11V16.7L8.4 18.2L7.4 16.5L11 14.4V11.8L6.9 14.2L5.9 12.5L9.4 10.5L11 11.4V9.6L6.4 6.9L7.4 5.2L11 7.3Z"
    )

    /** A gorge: two stepped cliff walls with a river between them. */
    val Canyon: ImageVector = emblem(
        "Canyon",
        "M2 4H9V8H7V12H9V16H11V21H2Z M22 4H15V8H17V12H15V16H13V21H22Z"
    )

    /** A headland running out into the sea, with a lighthouse on its tip. */
    val Cape: ImageVector = emblem(
        "Cape",
        "M2 22V19Q9 19 11 14L13 14Q13 18 22 19V22Z M10.5 3H13.5L14.5 12H9.5Z M9 2H15V3H9Z"
    )

    /** Broken columns on a stylobate: ancient ruins. */
    val Ruins: ImageVector = emblem(
        "Ruins",
        "M2 20H22V22H2Z M3 4H9V7H8V18H4V7H3Z M11 18V11L12.5 9.5L13.5 11L15 10V18Z M17 18V14L19 12.5L21 14V18Z"
    )

    /** A church front with a cross: sacred buildings (cathedrals, abbeys, temples). */
    val Sacred: ImageVector = emblem(
        "Sacred",
        "M11 1H13V3H15V5H13V7.2L19 11V21H5V11L11 7.2V5H9V3H11Z M10 14V21H14V14Z M7.5 12.5H9.5V15H7.5Z M14.5 12.5H16.5V15H14.5Z",
        PathFillType.EvenOdd
    )

    /** A crenellated gatehouse: castles, fortresses and city walls. */
    val Castle: ImageVector = emblem(
        "Castle",
        "M3 21V6H6V8H8V6H10V8H14V6H16V8H18V6H21V21H15V15A3 3 0 0 0 9 15V21Z"
    )

    /** Gabled houses side by side: a historic town or old city. */
    val OldTown: ImageVector = emblem(
        "OldTown",
        "M2 21V12L6 8L10 12V21Z M11 21V8L15 4L19 8V21Z M20 21V14L22 16V21Z"
    )

    /** A trilithon: two uprights under a lintel, with a small stone between. */
    val Prehistoric: ImageVector = emblem(
        "Prehistoric",
        "M2 5H22V9H2Z M3.5 10H8V21H3.5Z M16 10H20.5V21H16Z M10.5 14H13.5V21H10.5Z"
    )

    /** An arch bridge: engineering and industrial heritage. */
    val Industrial: ImageVector = emblem(
        "Industrial",
        "M1 7H23V10H1Z M5 10H7V19H5Z M17 10H19V19H17Z M5 19A7 7 0 0 1 19 19H17A5 5 0 0 0 7 19Z M2 20H22V22H2Z"
    )

    /** Stepped terraces under a sun: cultural landscapes, gardens and vineyards. */
    val Landscape: ImageVector = emblem(
        "Landscape",
        "M2 21V18H7V15H12V12H17V9H22V21Z M5 3A2.5 2.5 0 1 0 5 8A2.5 2.5 0 1 0 5 3Z"
    )

    /** A five-point star: the generic mark for a place worth seeing. Used on the map, where a category emblem would mislead. */
    val Attraction: ImageVector = emblem("Attraction", "M12 2L14.9 8.6L22 9.3L16.6 14L18.2 21L12 17.3L5.8 21L7.4 14L2 9.3L9.1 8.6Z")

    /** A train front with two windows, the hub icon. */
    val TransportHub: ImageVector = emblem(
        "TransportHub",
        "M6 3H18Q19 3 19 4V16Q19 18 17 18L19 21H17L15 19H9L7 21H5L7 18Q5 18 5 16V4Q5 3 6 3Z M8 5H11V10H8Z M13 5H16V10H13Z",
        PathFillType.EvenOdd
    )

    // Small collection-only pictograms. They do not claim to be approved PlaceArt drawings.
    private val Pyramids = emblem("Pyramids",
        "M1 20L9 4L17 20Z M13 11L17 5L24 20H19Z")
    private val Amphitheatre = emblem("Amphitheatre",
        "M2 21V10L6 8V5L12 3L22 7V21Z M5 13V16H7V12A1 1 0 0 0 5 13Z M10 12V16H12V11A1 1 0 0 0 10 12Z M15 12V16H17V11A1 1 0 0 0 15 12Z M19 13V16H21V12A1 1 0 0 0 19 13Z M5 18H7V20H5Z M10 18H12V20H10Z M15 18H17V20H15Z M19 18H21V20H19Z", PathFillType.EvenOdd)
    private val KhmerTemple = emblem("KhmerTemple",
        "M2 21H22V19H20V13L18 9L16 13V17H14V9L12 3L10 9V17H8V13L6 9L4 13V19H2Z")
    private val BasilicaSpire = emblem("BasilicaSpire",
        "M3 21V9L5 3L7 9V15H8V8L10 1L12 8V15H13V8L15 1L17 8V15H18V9L20 3L22 9V21Z M10 21V17H15V21Z", PathFillType.EvenOdd)
    private val RockArch = emblem("RockArch",
        "M2 21V14L4 8L8 4H16L20 8L22 14V21H16V15Q16 10 12 10Q8 10 8 15V21Z")
    // Uneven branches and separate crown lobes read as a tree rather than an umbrella.
    private val Savanna = emblem("Savanna",
        "M2 21H22V22H2Z M11 21L11 12L6 9L7 8L12 10L16 6L18 7L13 13L13 21Z M1 9L3 6L6 5L9 6L10 9Z M7 6L9 3L13 2L17 4L17 6Z M14 8L17 5L21 5L23 8L22 10L15 10Z")
    private val Amboseli = emblem("Amboseli",
        "M1 22H23V21H1Z M1 16L7 7L9 8L13 4L16 5L23 16Z M4 17L6 17L6 21H4Z M2 17L2 15L5 13L8 14L9 16L8 17Z M17 18V21H19V18Z M14 18L15 16L18 15L21 16L23 18Z")
    private val ClockTower = emblem("ClockTower",
        "M8 22V10H7V8H9V5L12 1L15 5V8H17V10H16V22Z M12 11A3 3 0 1 0 12 17A3 3 0 1 0 12 11Z M11.4 12.2H12.6V14H14V14.9H11.4Z", PathFillType.EvenOdd)
    private val TowerFortress = emblem("TowerFortress",
        "M2 22V7H4V10H6V7H8V11H10V4H12V7H14V4H16V11H18V7H20V10H22V7H23V22Z M9 22V17Q12 13 15 17V22Z M4 13H6V16H4Z M18 13H20V16H18Z", PathFillType.EvenOdd)
    private val NotreDame = emblem("NotreDame",
        "M2 22V5H8V10H16V5H22V22Z M4 8H6V12H4Z M18 8H20V12H18Z M12 12A2.5 2.5 0 1 0 12 17A2.5 2.5 0 1 0 12 12Z M5 22V18Q7 15 9 18V22Z M15 22V18Q17 15 19 18V22Z", PathFillType.EvenOdd)
    private val PaineTowers = emblem("PaineTowers",
        "M1 22L4 14L5 5L7 4L8 6L8 16L10 18L11 2L13 1L14 3L14 16L16 18L17 7L19 5L20 8L20 15L23 22Z")
    /** Steep limestone islands rise from the water, not terraced hills. */
    private val HaLongBay = emblem("HaLongBay",
        "M1 17L2 10L4 8L6 8L8 11L9 17Z M9 17L10 5L12 2L15 3L17 8L17 17Z M18 17L18 12L20 9L22 11L23 17Z M1 19Q4 17.5 7 19T13 19T19 19Q21 18 23 19V21Q20 20 18 21T12 21T6 21Q3 20 1 21Z")
    private val ParkLakes = emblem("ParkLakes",
        "M2 13L7 4L12 12L16 6L22 13Z M2 16Q7 13 12 16Q17 19 22 16V18Q17 21 12 18Q7 15 2 18Z M2 20H22V22H2Z")

    // Small habitat emblems for roster rows without published place art.
    private val BroadleafForest = emblem("BroadleafForest",
        "M5 18C0 18 0 11 3 10C2 6 6 4 9 5Q12 0 15 5C19 4 22 7 21 11C25 14 22 18 19 18H14V14L18 10H16L12 13L9 9H7L11 15V18Z M11 17H14V22H11Z")
    private val Woodland = emblem("Woodland",
        "M1 19L5 12H3L7 5L10 10L7 15H9L7 19Z M7 21L12 13H10L15 2L20 13H18L23 21Z")
    private val Wetland = emblem("Wetland",
        "M2 17Q7 15 12 17T22 17V19Q17 21 12 19T2 19Z M2 21H22V23H2Z M6 15Q6 10 2 7Q8 8 9 15Z M10 15V10Q8 10 8 8V3Q10 1 12 3V8Q12 10 11 10V15Z M13 15Q14 8 21 5Q17 9 16 15Z")
    private val RiverPlain = emblem("RiverPlain",
        "M1 12L6 6L10 10L15 5L23 12Z M1 14H11Q5 16 10 18L15 22H1Z M15 14H23V22H20L14 18Q10 16 15 14Z")

    /** Select by canonical catalogue key, never by translated text or a guessed visit. */
    fun collectionPictogram(artKey: String?): ImageVector? = when (artKey) {
        "sight-pyramids-giza" -> Pyramids
        "sight-colosseum" -> Amphitheatre
        "sight-angkor-wat" -> KhmerTemple
        "sight-sagrada-familia" -> BasilicaSpire
        "sight-bialowieza" -> BroadleafForest
        "sight-bwindi", "sight-jim-corbett" -> Woodland
        "sight-everglades", "sight-okavango-delta", "sight-kakadu" -> Wetland
        "sight-chitwan" -> RiverPlain
        "sight-arches" -> RockArch
        "sight-amboseli" -> Amboseli
        "sight-big-ben" -> ClockTower
        "sight-tower-of-london" -> TowerFortress
        "sight-notre-dame-paris" -> NotreDame
        "sight-torres-del-paine" -> PaineTowers
        "sight-ha-long-bay" -> HaLongBay
        "sight-serengeti", "sight-masai-mara", "sight-kruger", "sight-etosha", "sight-chobe" -> Savanna
        "sight-banff", "sight-jasper", "sight-plitvice-lakes", "sight-fiordland" -> ParkLakes
        "sight-zion", "sight-ngorongoro" -> Canyon
        "sight-denali-national-park", "sight-sagarmatha", "sight-triglav", "sight-tatra", "sight-swiss-national-park",
        "sight-yosemite" -> MountainPeak
        "sight-glacier-national-park", "sight-vatnajokull" -> Glacier
        "sight-virunga", "sight-tongariro" -> Volcano
        else -> null
    }

    /** The emblem for [category]. */
    fun of(category: CollectibleCategory): ImageVector = when (category) {
        CollectibleCategory.UNESCO -> Unesco
        CollectibleCategory.LANDMARK -> Landmark
        CollectibleCategory.CAPITAL -> Capital
        CollectibleCategory.ISLAND -> Island
        CollectibleCategory.NATIONAL_PARK -> NationalPark
        CollectibleCategory.MOUNTAIN_PEAK -> MountainPeak
        CollectibleCategory.VOLCANO -> Volcano
        CollectibleCategory.WATERFALL -> Waterfall
        CollectibleCategory.CAVE -> Cave
        CollectibleCategory.DESERT -> Desert
        CollectibleCategory.TRANSPORT_HUB -> TransportHub
        CollectibleCategory.MONUMENT -> Monument
        CollectibleCategory.GLACIER -> Glacier
        CollectibleCategory.CANYON -> Canyon
        CollectibleCategory.CAPE -> Cape
        CollectibleCategory.RUINS -> Ruins
        CollectibleCategory.SACRED -> Sacred
        CollectibleCategory.CASTLE -> Castle
        CollectibleCategory.OLD_TOWN -> OldTown
        CollectibleCategory.PREHISTORIC -> Prehistoric
        CollectibleCategory.INDUSTRIAL -> Industrial
        CollectibleCategory.LANDSCAPE -> Landscape
        CollectibleCategory.RIVER -> River
        CollectibleCategory.LAKE -> Lake
    }
}

/** An emblem for [category], tinted with [tint] (a rarity accent, for instance). */
@Composable
internal fun CollectibleEmblem(category: CollectibleCategory, tint: Color, modifier: Modifier = Modifier, contentDescription: String? = null) {
    Icon(imageVector = CollectibleEmblems.of(category), contentDescription = contentDescription, tint = tint, modifier = modifier.size(24.dp))
}
