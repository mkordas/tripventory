package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.motion.MotionOutputProfile
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** How a leg was travelled. A helicopter ride is a trip of its own: it is never counted among the flights of airlines. */
@Serializable
enum class TravelFilmKind { FLIGHT, FERRY, CAR, MOTORCYCLE, HELICOPTER;

    /** Travelled on the surface, so an estimated line only joins two places and is dashed. */
    val onSurface: Boolean get() = this == FERRY || onRoad
    val onRoad: Boolean get() = this == CAR || this == MOTORCYCLE
}

/** A rough class of aircraft or vessel. It only chooses the silhouette and is never shown as a fact about the journey. */
@Serializable
enum class TravelFilmCraft(val kind: TravelFilmKind) {
    LIGHT_AIRCRAFT(TravelFilmKind.FLIGHT), TURBOPROP(TravelFilmKind.FLIGHT), JET(TravelFilmKind.FLIGHT), WIDE_BODY(TravelFilmKind.FLIGHT),
    BOAT(TravelFilmKind.FERRY), CATAMARAN(TravelFilmKind.FERRY), SHIP(TravelFilmKind.FERRY);

    companion object {
        /** The usual craft for a distance, or null for a vehicle that has only one silhouette. */
        fun usual(kind: TravelFilmKind, km: Double?): TravelFilmCraft? = when (kind) {
            TravelFilmKind.FLIGHT -> when { km == null -> JET; km < 200 -> LIGHT_AIRCRAFT; km < 4_000 -> JET; else -> WIDE_BODY }
            TravelFilmKind.FERRY -> when { km == null -> SHIP; km < 25 -> BOAT; km < 120 -> CATAMARAN; else -> SHIP }
            else -> null
        }
    }
}

/** One end of a leg. Anything unknown stays null; the film then says so instead of guessing. */
@Serializable
data class TravelFilmPoint(
    /** City or port; an airport name or code only when the catalogue has no city. */
    val name: String? = null,
    /** Catalogue (English) country name, used when [countryKey] has no localized name. */
    val country: String? = null,
    val countryKey: String? = null,
    val flagEmoji: String? = null,
    val flagAssetKey: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    /** Airport code of a flight; ports and unknown places have none. */
    val code: String? = null,
) {
    val coordinate: GeoCoordinate? get() = GeoCoordinate.fromNullable(latitude, longitude)

    companion object {
        val UNKNOWN = TravelFilmPoint()
    }
}

@Serializable
data class TravelFilmTrackPoint(val latitude: Double, val longitude: Double)

/** Type of an aircraft as an ICAO designator, and the airline whose colours it wears as its name in the bundled catalogue. It never names one airframe. */
@Serializable
data class TravelFilmAircraft(val type: String, val airline: String? = null)

@Serializable
data class TravelFilmLeg(
    val kind: TravelFilmKind,
    val from: TravelFilmPoint,
    val to: TravelFilmPoint,
    /** Null when it is not known. It is never derived from the scheduled destination of a diverted flight. */
    val distanceKm: Double? = null,
    /** True for a great-circle figure, false only for a recorded track. The estimate of a drive is far too short, so no picture shows it. */
    val distanceEstimated: Boolean = true,
    /**
     * The drawn line, when it is more than the direct one: recorded positions of a ferry, drive or helicopter, or the estimated route of a flight
     * around closed airspace. It never changes [distanceKm], which follows the rules of the rest of the app.
     */
    val track: List<TravelFilmTrackPoint> = emptyList(),
    /** True when no estimate avoids closed airspace. As on the maps, no line is drawn then. */
    val routeWithheld: Boolean = false,
    /** Known only from a recorded aircraft type; null when nothing is known. */
    val craft: TravelFilmCraft? = null,
    /** Recorded ICAO type designator, retained for v1 files that select a generic picture. */
    val aircraftType: String? = null,
    /** Recorded aircraft type and catalogue airline; never a registration. */
    val aircraft: TravelFilmAircraft? = null,
) {
    val pictureAircraftType: String? get() = aircraft?.type ?: aircraftType
    /** The silhouette to draw: the known craft, or the usual one for this distance. */
    val drawnCraft: TravelFilmCraft? get() = craft ?: TravelFilmCraft.usual(kind, distanceKm)
    /** The camera comes down until both ends stand apart: from shore to shore, and for a short ride by road. */
    val crossing: Boolean get() = kind == TravelFilmKind.FERRY || kind == TravelFilmKind.HELICOPTER || (kind.onRoad && distanceKm != null && distanceKm <= SHORT_RIDE_KM)
    val hasPositions: Boolean get() = from.coordinate != null && to.coordinate != null
    val hasRoute: Boolean get() = hasPositions && !routeWithheld
    /** Kilometres that can be shown: a road is never as short as the straight line. */
    val shownKm: Double? get() = distanceKm.takeUnless { kind.onRoad && distanceEstimated }
    val incomplete: Boolean get() = !hasRoute || distanceKm == null || from.name == null || to.name == null

    private companion object { const val SHORT_RIDE_KM = 40.0 }
}

/**
 * Every qualifying flight, ferry, drive and helicopter leg of one year, in film order. This is all the renderer gets, and all that a film file
 * contains: no dates, flight numbers, registrations, notes or record identifiers.
 */
@Serializable
data class TravelFilmData(
    val year: Int,
    val legs: List<TravelFilmLeg>,
    /** True when some records only carry a date, month or year, so their place among the others is a stable guess. */
    val approximateOrder: Boolean = false,
    /** Null for the film of the whole year. Otherwise [legs] are only the flights that this highlight is about. */
    val highlight: TravelFilmHighlight? = null,
) {
    /** Name of the saved file and of the video, without an extension. Codes are letters and digits only, see [TravelFilmFile]. */
    val slug: String get() {
        val codes = highlight?.places.orEmpty().mapNotNull { it.code?.lowercase() }
        return when (highlight?.kind) {
            null -> "travel-film-$year"
            TravelFilmHighlightKind.PEAK_MONTH -> "peak-month-$year-${highlight.month.toString().padStart(2, '0')}"
            TravelFilmHighlightKind.LONGEST_FLIGHT, TravelFilmHighlightKind.SINGLE_FLIGHT -> (listOf(if (highlight.kind == TravelFilmHighlightKind.SINGLE_FLIGHT) "flight" else "longest-flight") + legs.first().let { listOfNotNull(it.from.code, it.to.code) }.map { it.lowercase() } + year + listOfNotNull(highlight.month, highlight.day).filter { highlight.kind == TravelFilmHighlightKind.SINGLE_FLIGHT }.map { it.toString().padStart(2, '0') }).joinToString("-")
            TravelFilmHighlightKind.NEW_PLACES -> "new-places-$year"
            TravelFilmHighlightKind.TOP_AIRPORT -> (listOf("top-airport") + codes + year).joinToString("-")
            TravelFilmHighlightKind.TOP_ROUTE -> (listOf("top-route") + codes + year).joinToString("-")
            TravelFilmHighlightKind.DISTANCE -> "distance-$year"
        }
    }
    val incompleteLegs: Int get() = legs.count { it.incomplete }
    val estimatedCrossings: Boolean get() = legs.any { it.kind.onSurface && it.hasRoute && it.track.size < 2 }
}

/** Films by year. [undated] journeys qualify, but have no usable date and belong to no year. */
data class TravelFilmHistory(
    val films: Map<Int, TravelFilmData> = emptyMap(),
    val undated: Int = 0,
    val flightsAvailable: Boolean = true,
    val ferriesAvailable: Boolean = true,
    /** False when the offline airspace model is missing. Flights must not fall back to lines across closed airspace. */
    val routesAvailable: Boolean = true,
    /** Films about one part of a year, already chosen and in selector order. */
    val highlights: Map<Int, List<TravelFilmData>> = emptyMap(),
)

/** Totals for the finale. Air and sea distances stay separate, roads and helicopters are only counted, and an airport never counts as a visited city or country. */
data class TravelFilmStats(
    val flights: Int,
    val ferries: Int,
    /** By car or motorcycle. */
    val drives: Int,
    val helicopters: Int,
    /** Distinct ends of the legs: "places on the route", not visits. */
    val routePlaces: Int,
    val routePlacesComplete: Boolean,
    val air: Distance?,
    val sea: Distance?,
) {
    data class Distance(val km: Double, val estimated: Boolean, val complete: Boolean)

    companion object {
        fun of(film: TravelFilmData): TravelFilmStats {
            val ends = film.legs.flatMap { listOf(it.from, it.to) }
            fun distance(kind: TravelFilmKind): Distance? {
                val legs = film.legs.filter { it.kind == kind }
                val known = legs.filter { it.distanceKm != null }
                if (known.isEmpty()) return null
                return Distance(known.sumOf { it.distanceKm ?: 0.0 }, known.any { it.distanceEstimated }, known.size == legs.size)
            }
            return TravelFilmStats(
                flights = film.legs.count { it.kind == TravelFilmKind.FLIGHT },
                ferries = film.legs.count { it.kind == TravelFilmKind.FERRY },
                drives = film.legs.count { it.kind.onRoad },
                helicopters = film.legs.count { it.kind == TravelFilmKind.HELICOPTER },
                routePlaces = ends.mapNotNull(::placeKey).distinct().size,
                routePlacesComplete = ends.all { placeKey(it) != null },
                air = distance(TravelFilmKind.FLIGHT),
                sea = distance(TravelFilmKind.FERRY),
            )
        }

        private fun placeKey(point: TravelFilmPoint): Any? =
            point.name?.let { it to (point.countryKey ?: point.country) } ?: point.coordinate
    }
}

/** Size of the upright picture. [label] is the usual name of the size and a part of the file name. */
@Serializable
enum class TravelFilmQuality(val width: Int, val label: String) { FULL_HD(1080, "1080p"), QUAD_HD(1440, "1440p"), ULTRA_HD(2160, "4k") }

/** How the exporter turns a film into video. The film itself, its axis and its length are the same in every variant. */
@Serializable
data class TravelFilmOutput(val quality: TravelFilmQuality = TravelFilmQuality.FULL_HD, val fps: Int = 60, val motionBlur: Boolean = true) {
    val profile: MotionOutputProfile get() = MotionOutputProfile.travelFilm(quality.label, quality.width, fps)
}

/** The light and the colours of the picture. They say nothing about the hour of a journey. */
@Serializable
enum class TravelFilmTheme { NIGHT, DAY, SUNSET }

/** How a film looks; what it tells is the same in every look. */
@Serializable
data class TravelFilmLook(
    val theme: TravelFilmTheme = TravelFilmTheme.NIGHT,
    /** Flags beside the names of places. */
    val flags: Boolean = false,
)

/** The file that carries one film from the app to the local exporter. Unknown keys are refused, so nothing else can ride along. */
@Serializable
data class TravelFilmFile(
    val schema: String = SCHEMA,
    val locale: String,
    val film: TravelFilmData,
    val output: TravelFilmOutput = TravelFilmOutput(),
    /** Instagram name shown in the last picture, only when the person typed one. */
    val signature: String? = null,
    val look: TravelFilmLook = TravelFilmLook(),
) {
    /** Name of the saved file and of the video, without an extension. The night is the usual look, so only the others are named. */
    val slug: String get() = film.slug + if (look.theme == TravelFilmTheme.NIGHT) "" else "-${look.theme.name.lowercase()}"

    companion object {
        const val SCHEMA = "tripventory.travel-film.v1"
        const val MAX_LEGS = 4_000
        const val MAX_TRACK_POINTS = 200
        private const val MAX_TEXT = 200
        internal val AIRCRAFT_TYPE = Regex("[A-Z][A-Z0-9]{1,3}")
        private val AIRCRAFT = Regex("[A-Z0-9]{2,4}")
        private val AIRLINE = Regex("[a-z0-9-]{1,60}")
        private val SIGNATURE = Regex("[A-Za-z0-9._]{1,30}")

        /** The name without its @, or null when Instagram could not have such a name. */
        fun signature(text: String): String? = text.trim().removePrefix("@").takeIf(SIGNATURE::matches)

        private val strict = Json { ignoreUnknownKeys = false; isLenient = false; encodeDefaults = false }
        private val LOCALES = setOf("en", "pl", "de", "fr", "es", "pt", "it")

        fun encode(locale: String, film: TravelFilmData, output: TravelFilmOutput = TravelFilmOutput(), signature: String? = null, look: TravelFilmLook = TravelFilmLook()): String =
            encode(TravelFilmFile(locale = locale, film = film, output = output, signature = signature, look = look))

        fun encode(file: TravelFilmFile): String = Json { encodeDefaults = true; explicitNulls = false }.encodeToString(serializer(), file.also(::validate))

        /** Null for anything that is not a complete, valid film file; callers show one neutral message. */
        fun decode(text: String): TravelFilmFile? = try {
            strict.decodeFromString(serializer(), text).also(::validate)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

        private fun validate(file: TravelFilmFile) {
            require(file.schema == SCHEMA)
            require(file.locale in LOCALES)
            require(file.signature == null || SIGNATURE.matches(file.signature))
            require(file.film.year in 1900..2100)
            require(file.film.legs.size in 1..MAX_LEGS)
            require(file.output.fps == 30 || file.output.fps == 60)
            file.film.highlight?.let { validate(it, file.film.legs.size) }
            for (leg in file.film.legs) {
                validate(leg.from)
                validate(leg.to)
                require(leg.distanceKm == null || (leg.distanceKm.isFinite() && leg.distanceKm in 0.0..200_000.0))
                require(leg.track.size <= MAX_TRACK_POINTS)
                require(leg.craft == null || leg.craft.kind == leg.kind)
                require(leg.aircraftType == null || (leg.kind == TravelFilmKind.FLIGHT && AIRCRAFT_TYPE.matches(leg.aircraftType)))
                leg.aircraft?.let {
                    require(leg.kind == TravelFilmKind.FLIGHT && AIRCRAFT.matches(it.type) && (it.airline == null || AIRLINE.matches(it.airline)))
                    require(leg.aircraftType == null || leg.aircraftType == it.type)
                }
                leg.track.forEach { GeoCoordinate(it.latitude, it.longitude) }
            }
        }

        private fun validate(point: TravelFilmPoint) {
            require((point.latitude == null) == (point.longitude == null))
            require(point.latitude == null || point.coordinate != null)
            require(listOf(point.name, point.country, point.countryKey, point.flagEmoji, point.flagAssetKey)
                .all { it == null || (it.isNotBlank() && it.length <= MAX_TEXT) })
            // The code becomes part of a file name.
            require(point.code == null || point.code.filmCode() == point.code)
        }

        private fun validate(highlight: TravelFilmHighlight, legs: Int) {
            require(highlight.month == null || highlight.month in 1..12)
            require(highlight.day == null || (highlight.month != null && highlight.day in 1..31))
            require(highlight.yearFlights == 0 || highlight.yearFlights in legs..MAX_LEGS)
            require(highlight.places.size <= legs * 2)
            require((highlight.newCountries?.size ?: 0) <= highlight.places.size)
            (highlight.places + highlight.newCountries.orEmpty()).forEach(::validate)
            when (highlight.kind) {
                TravelFilmHighlightKind.PEAK_MONTH -> require(highlight.month != null)
                TravelFilmHighlightKind.LONGEST_FLIGHT, TravelFilmHighlightKind.SINGLE_FLIGHT -> require(legs == 1)
                TravelFilmHighlightKind.NEW_PLACES -> require(highlight.places.isNotEmpty())
                TravelFilmHighlightKind.TOP_AIRPORT -> require(highlight.places.size == 1 && highlight.places.all { it.code != null && it.coordinate != null })
                TravelFilmHighlightKind.TOP_ROUTE -> require(highlight.places.size == 2 && highlight.places.all { it.code != null && it.coordinate != null })
                TravelFilmHighlightKind.DISTANCE -> Unit
            }
        }
    }
}

/** Great-circle distance between two known ends, or null. */
internal fun travelFilmGreatCircleKm(from: TravelFilmPoint, to: TravelFilmPoint): Double? {
    val a = from.coordinate ?: return null
    val b = to.coordinate ?: return null
    return FlightDistanceCalculator.greatCircleKm(a, b)
}
