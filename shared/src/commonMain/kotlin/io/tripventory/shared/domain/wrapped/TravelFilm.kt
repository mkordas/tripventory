package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.motion.MotionOutputProfile
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class TravelFilmKind { FLIGHT, FERRY }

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
) {
    val coordinate: GeoCoordinate? get() = GeoCoordinate.fromNullable(latitude, longitude)

    companion object {
        val UNKNOWN = TravelFilmPoint()
    }
}

@Serializable
data class TravelFilmTrackPoint(val latitude: Double, val longitude: Double)

@Serializable
data class TravelFilmLeg(
    val kind: TravelFilmKind,
    val from: TravelFilmPoint,
    val to: TravelFilmPoint,
    /** Null when it is not known. It is never derived from the scheduled destination of a diverted flight. */
    val distanceKm: Double? = null,
    /** True for a great-circle figure, false only for a recorded track. */
    val distanceEstimated: Boolean = true,
    /**
     * The drawn line, when it is more than the direct one: recorded positions of a ferry, or the estimated route of a flight
     * around closed airspace. It never changes [distanceKm], which follows the rules of the rest of the app.
     */
    val track: List<TravelFilmTrackPoint> = emptyList(),
    /** True when no estimate avoids closed airspace. As on the maps, no line is drawn then. */
    val routeWithheld: Boolean = false,
) {
    val hasPositions: Boolean get() = from.coordinate != null && to.coordinate != null
    val hasRoute: Boolean get() = hasPositions && !routeWithheld
    val incomplete: Boolean get() = !hasRoute || distanceKm == null || from.name == null || to.name == null
}

/**
 * Every qualifying flight and ferry leg of one year, in film order. This is all the renderer gets, and all that a film file
 * contains: no dates, flight numbers, registrations, notes or record identifiers.
 */
@Serializable
data class TravelFilmData(
    val year: Int,
    val legs: List<TravelFilmLeg>,
    /** True when some records only carry a date, month or year, so their place among the others is a stable guess. */
    val approximateOrder: Boolean = false,
) {
    val incompleteLegs: Int get() = legs.count { it.incomplete }
    val estimatedCrossings: Boolean get() = legs.any { it.kind == TravelFilmKind.FERRY && it.hasRoute && it.track.size < 2 }
}

/** Films by year. [undated] journeys qualify, but have no usable date and belong to no year. */
data class TravelFilmHistory(
    val films: Map<Int, TravelFilmData> = emptyMap(),
    val undated: Int = 0,
    val flightsAvailable: Boolean = true,
    val ferriesAvailable: Boolean = true,
    /** False when the offline airspace model is missing. Flights must not fall back to lines across closed airspace. */
    val routesAvailable: Boolean = true,
)

/** Totals for the finale. Air and sea distances stay separate, and an airport never counts as a visited city or country. */
data class TravelFilmStats(
    val flights: Int,
    val ferries: Int,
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

/** How the exporter turns a film into video. The film itself, its axis and its length are the same in every variant. */
@Serializable
data class TravelFilmOutput(val ultraHd: Boolean = false, val fps: Int = 60, val motionBlur: Boolean = true) {
    val profile: MotionOutputProfile get() = MotionOutputProfile.travelFilm(ultraHd, fps)
}

/** The file that carries one film from the app to the local exporter. Unknown keys are refused, so nothing else can ride along. */
@Serializable
data class TravelFilmFile(
    val schema: String = SCHEMA,
    val locale: String,
    val film: TravelFilmData,
    val output: TravelFilmOutput = TravelFilmOutput(),
) {
    companion object {
        const val SCHEMA = "tripventory.travel-film.v1"
        const val MAX_LEGS = 4_000
        const val MAX_TRACK_POINTS = 200
        private const val MAX_TEXT = 200
        private val strict = Json { ignoreUnknownKeys = false; isLenient = false; encodeDefaults = false }
        private val LOCALES = setOf("en", "pl", "de", "fr", "es", "pt", "it")

        fun encode(locale: String, film: TravelFilmData, output: TravelFilmOutput = TravelFilmOutput()): String =
            Json { encodeDefaults = true; explicitNulls = false }.encodeToString(serializer(), TravelFilmFile(locale = locale, film = film, output = output).also(::validate))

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
            require(file.film.year in 1900..2100)
            require(file.film.legs.size in 1..MAX_LEGS)
            require(file.output.fps == 30 || file.output.fps == 60)
            for (leg in file.film.legs) {
                for (point in listOf(leg.from, leg.to)) {
                    require((point.latitude == null) == (point.longitude == null))
                    require(point.latitude == null || point.coordinate != null)
                    require(listOf(point.name, point.country, point.countryKey, point.flagEmoji, point.flagAssetKey)
                        .all { it == null || (it.isNotBlank() && it.length <= MAX_TEXT) })
                }
                require(leg.distanceKm == null || (leg.distanceKm.isFinite() && leg.distanceKm in 0.0..200_000.0))
                require(leg.track.size <= MAX_TRACK_POINTS)
                leg.track.forEach { GeoCoordinate(it.latitude, it.longitude) }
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
