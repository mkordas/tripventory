package io.tripventory.shared.domain

import io.tripventory.shared.explore.ExploreAreaLink
import io.tripventory.shared.explore.ExploreLinkCodec

/** A place in the app that has its own address, so a refresh or a shared link returns to the same screen. */
sealed interface AppRoute {
    data object Overview : AppRoute
    data object MappaMundi : AppRoute
    data object Flights : AppRoute
    /** Personal Aviation Collection (`#/flights/collection`, `#/flights/collection/aircraft|airports|airlines`). */
    data class FlightsCollection(val category: String? = null) : AppRoute
    /** Canonical Aircraft Passport (`#/flights/aircraft/<ICAO>`, optional `?fromFlight=<id>`). */
    data class AircraftPassport(val icao: String, val fromFlightId: String? = null) : AppRoute
    /** CSV flight import screen (`#/flights/import`, moved from `#/places/import` in TV-234). */
    data object FlightImport : AppRoute
    data class FlightDetail(val flightId: String) : AppRoute
    data class FlightJourney(val flightId: String) : AppRoute
    data object RoadTrips : AppRoute
    data class RoadTripDetail(val tripId: String) : AppRoute
    /** Life Logbook: flights, trips and visits in one stream (`#/trips?view=logbook`). */
    data object Logbook : AppRoute
    /** Explore destination (`#/explore`); [section] is `collections`, `countries`, `visits`, or `ledger`; null (or `#/explore/map`) opens the Explore map by default. */
    data class Explore(val section: String? = null, val areaLink: ExploreAreaLink? = null) : AppRoute
    /** Stamp Album destination (`#/explore/album`, `#/explore/album/country/<iso3>`, `#/explore/album/continent/<code>`, `#/explore/album/set/<code>`, TV-828). */
    data class StampAlbum(val kind: String? = null, val code: String? = null) : AppRoute
    /** Collectible Entity Card of one place (`#/explore/<entity id>`, TV-235). */
    data class EntityCard(
        val entityId: String,
        val overviewRoot: String? = null,
        val fromFlightRecords: Boolean = false,
        val focusChecklist: Boolean = false,
        val focusVisitId: String? = null,
        val album: StampAlbum? = null,
    ) : AppRoute
    /** Achievements destination (`#/achievements`, TV-242): `TP` banner, Rarity Vault and the Trophy Cabinet. */
    data object Achievements : AppRoute
    /** Travel Wrapped studio opened on a journey range (`#/achievements?wrapped=<from>..<to>`, TV-375); both ISO days, [to] may equal [from]. */
    data class WrappedJourney(val from: String, val to: String) : AppRoute
    /** Travel Wrapped studio opened on the Worldmark template (`#/achievements?wrapped=worldmark`, TV-351). */
    data object WrappedWorldmark : AppRoute
    /** Travel Wrapped studio opened on a typed contextual story (`#/achievements?story=...`, TV-519). */
    data class WrappedStory(val launch: io.tripventory.shared.domain.wrapped.WrappedStoryLaunch) : AppRoute
    /** Deleted activities kept for 30 days, each with *Restore* (TV-217). */
    data object Trash : AppRoute
    /** Travel Story workspace, recording and reconstruction review (`#/story`, `#/story/<draftId>`, `#/story?mode=voice`). */
    data class TravelStory(val draftId: String? = null, val startVoice: Boolean = false) : AppRoute
    /** Saved Travel Story journey detail (`#/journeys/<id>`). */
    data class JourneyDetail(val journeyId: String) : AppRoute
    /** Full-screen Settings destination (`#/settings` or `#/settings/<group>`, TV-1021). */
    data class Settings(val group: String? = null) : AppRoute
    /** Public read-only shared snapshot card (`#/s/<token>`, TV-376); needs no sign-in and loads no account data. */
    data class SharedSnapshot(val token: String) : AppRoute
    /** Public Live Odyssey page for a link holder (`#/live/<token>`, TV-1053); needs no sign-in. The fragment never reaches a server. */
    data class LiveOdyssey(val token: String) : AppRoute
    /** Fly Together flight sharing preview/join route (`#/fly/<token>`). Works for signed-in users and guests. */
    data class FlyTogether(val token: String) : AppRoute
    /** Typed interactive Country Profile destination (`#/country/<key>` or `#/country/<key>/<section>`). */
    data class CountryProfile(val countryKey: String, val section: String? = null) : AppRoute
}

/**
 * Maps routes to URL fragments, including Settings, Travel Story and saved journey detail and Country Profile.
 * Legacy `#/places/...` fragments redirect to `#/explore/...` (and `#/places/import` to `#/flights/import`).
 * Fragments work on any static host without a server-side fallback. Unknown or empty input opens the Overview, the default screen.
 */
object AppRoutes {
    val DEFAULT: AppRoute = AppRoute.Overview
    val EXPLORE_SECTIONS = setOf("countries", "country-memories", "visits", "collections", "ledger")
    val ALBUM_KINDS = setOf("country", "continent", "set")
    val COUNTRY_SECTIONS = listOf("overview", "plan", "essentials", "atlas", "my-story", "landing")
    val SETTINGS_GROUPS = listOf("account", "travel-counting", "personal-fit", "privacy", "language", "data", "about", "danger-zone")
    val FLIGHT_COLLECTION_CATEGORIES = setOf("aircraft", "airports", "airlines")

    fun toHash(route: AppRoute): String = when (route) {
        AppRoute.Overview -> "#/overview"
        AppRoute.MappaMundi -> "#/mappa-mundi"
        AppRoute.Flights -> "#/flights"
        is AppRoute.FlightsCollection -> {
            val cat = route.category?.lowercase()?.takeIf { it in FLIGHT_COLLECTION_CATEGORIES }
            if (cat != null) "#/flights/collection/$cat" else "#/flights/collection"
        }
        is AppRoute.AircraftPassport -> {
            val code = route.icao.trim().uppercase()
            val query = route.fromFlightId?.takeIf(::isSafeId)?.let { "?fromFlight=$it" }.orEmpty()
            "#/flights/aircraft/$code$query"
        }
        AppRoute.FlightImport -> "#/flights/import"
        is AppRoute.FlightDetail -> "#/flights/${route.flightId}"
        is AppRoute.FlightJourney -> "#/flights/${route.flightId}/journey"
        AppRoute.RoadTrips -> "#/trips"
        is AppRoute.RoadTripDetail -> "#/trips/${route.tripId}"
        AppRoute.Logbook -> "#/trips?view=logbook"
        is AppRoute.Explore -> if (route.section == null && route.areaLink != null) {
            ExploreLinkCodec.encodeHash(route.areaLink)
        } else {
            "#/explore" + (route.section?.let { "/$it" } ?: "")
        }
        is AppRoute.StampAlbum -> buildString {
            append("#/explore/album")
            val kind = route.kind?.lowercase()?.takeIf { it in ALBUM_KINDS }
            if (kind != null) {
                append('/').append(kind)
                val code = route.code?.takeIf(::isSafeAlbumCode)?.uppercase()
                if (code != null) append('/').append(code)
            }
        }
        is AppRoute.EntityCard -> "#/explore/${route.entityId}" + when {
            route.album != null -> "?album=" + toHash(route.album).removePrefix("#/explore/album/")
            route.overviewRoot != null -> "?overviewRoot=${route.overviewRoot}"
            route.fromFlightRecords -> "?from=flight-records"
            route.focusChecklist -> "?focus=checklist"
            route.focusVisitId != null -> "?focusVisit=${route.focusVisitId}"
            else -> ""
        }
        AppRoute.Achievements -> "#/achievements"
        is AppRoute.WrappedJourney -> "#/achievements?wrapped=${route.from}..${route.to}"
        AppRoute.WrappedWorldmark -> "#/achievements?wrapped=worldmark"
        is AppRoute.WrappedStory -> "#/achievements?${io.tripventory.shared.domain.wrapped.WrappedStoryLaunch.toQuery(route.launch)}"
        AppRoute.Trash -> "#/trash"
        is AppRoute.TravelStory -> "#/story" + (route.draftId?.let { "/$it" } ?: "") + (if (route.startVoice) "?mode=voice" else "")
        is AppRoute.JourneyDetail -> "#/journeys/${route.journeyId}"
        is AppRoute.Settings -> "#/settings" + (route.group?.let { "/$it" } ?: "")
        is AppRoute.SharedSnapshot -> "#/s/${route.token}"
        is AppRoute.LiveOdyssey -> "#/live/${route.token}"
        is AppRoute.FlyTogether -> "#/fly/${route.token}"
        is AppRoute.CountryProfile -> buildString {
            append("#/country/")
            val normalizedKey = normalizeCountryRouteKey(route.countryKey) ?: route.countryKey
            append(normalizedKey)
            val sec = route.section?.lowercase()?.takeIf { it in COUNTRY_SECTIONS }
            if (sec != null && sec != "overview") {
                append('/').append(sec)
            }
        }
    }

    /** Builds a Flights return link only for canonical IDs carried by a record's resolved source. */
    fun flightRecordSource(entityId: String?): AppRoute.EntityCard? =
        entityId?.takeIf(::isUuid)?.let { AppRoute.EntityCard(it.lowercase(), fromFlightRecords = true) }

    /**
     * Normalizes a canonical country destination key for routing (UUID stays lowercase;
     * curated map keys / ISO-2 / ISO-3 stay uppercase ASCII). Rejects emoji, spaces, or unsafe characters.
     */
    fun normalizeCountryRouteKey(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (isUuid(trimmed)) return trimmed.lowercase()
        if (trimmed.length in 2..40 && trimmed.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '-' }) {
            return trimmed.uppercase()
        }
        return null
    }

    private fun parseAlbumOrigin(query: String): AppRoute.StampAlbum? {
        val parts = query.split('&').firstOrNull { it.startsWith("album=") }
            ?.substringAfter('=')?.split('/') ?: return null
        if (parts.size != 2) return null
        val kind = parts[0].lowercase().takeIf { it in ALBUM_KINDS } ?: return null
        val code = parts[1].uppercase().takeIf(::isSafeAlbumCode) ?: return null
        return AppRoute.StampAlbum(kind, code)
    }

    fun parse(hash: String): AppRoute {
        val path = hash.removePrefix("#").substringBefore('?')
        val query = hash.substringAfter('?', "")
        val segments = path.trim('/').split('/').filter(String::isNotEmpty)
        return when (segments.firstOrNull()?.lowercase()) {
            "overview" -> AppRoute.Overview
            "mappa-mundi" -> if (segments.size == 1) AppRoute.MappaMundi else DEFAULT
            "flights" -> when (val second = segments.getOrNull(1)) {
                null -> AppRoute.Flights
                else -> when {
                    second.equals("import", ignoreCase = true) -> AppRoute.FlightImport
                    second.equals("collection", ignoreCase = true) -> {
                        val cat = segments.getOrNull(2)?.lowercase()?.takeIf { it in FLIGHT_COLLECTION_CATEGORIES }
                        AppRoute.FlightsCollection(cat)
                    }
                    second.equals("aircraft", ignoreCase = true) -> {
                        val code = segments.getOrNull(2)?.uppercase()?.takeIf { isSafeIcaoCode(it) }
                        if (code == null) {
                            AppRoute.FlightsCollection("aircraft")
                        } else {
                            val fromFlight = query.split('&')
                                .firstOrNull { it.startsWith("fromFlight=") }
                                ?.removePrefix("fromFlight=")
                                ?.takeIf(::isSafeId)
                            AppRoute.AircraftPassport(code, fromFlight)
                        }
                    }
                    else -> {
                        val id = second.takeIf(::isSafeId)
                        val third = segments.getOrNull(2)
                        when {
                            id == null -> AppRoute.Flights
                            third != null && third.equals("journey", ignoreCase = true) -> AppRoute.FlightJourney(id)
                            else -> AppRoute.FlightDetail(id)
                        }
                    }
                }
            }
            "trips" -> if (segments.size == 1 && "view=logbook" in query.split('&')) AppRoute.Logbook else segments.getOrNull(1)?.takeIf(::isSafeId)?.let(AppRoute::RoadTripDetail) ?: AppRoute.RoadTrips
            "explore" -> segments.getOrNull(1).let { second ->
                if (second != null && second.equals("album", ignoreCase = true)) {
                    val kind = segments.getOrNull(2)?.lowercase()?.takeIf { it in ALBUM_KINDS }
                    val code = if (kind != null) segments.getOrNull(3)?.takeIf(::isSafeAlbumCode)?.uppercase() else null
                    AppRoute.StampAlbum(kind, code)
                }
                else if (second != null && second.lowercase() !in EXPLORE_SECTIONS && isUuid(second)) {
                    val params = query.split('&')
                    val root = params.firstOrNull { it.startsWith("overviewRoot=") }
                        ?.removePrefix("overviewRoot=")?.takeIf(::isUuid)?.lowercase()
                    val focusChecklist = root == null && "focus=checklist" in params
                    val focusVisitId = if (root == null && !focusChecklist) {
                        params.firstOrNull { it.startsWith("focusVisit=") }
                            ?.removePrefix("focusVisit=")?.takeIf(::isUuid)?.lowercase()
                    } else null
                    AppRoute.EntityCard(
                        entityId = second.lowercase(),
                        overviewRoot = root,
                        fromFlightRecords = root == null && "from=flight-records" in params,
                        focusChecklist = focusChecklist,
                        focusVisitId = focusVisitId,
                        album = parseAlbumOrigin(query),
                    )
                }
                else if (second != null && isEditorialSubject(second) && segments.size == 2) AppRoute.EntityCard(second, album = parseAlbumOrigin(query))
                else {
                    val section = second?.lowercase()?.takeIf { it in EXPLORE_SECTIONS }
                    val areaLink = if (section == null && (second == null || second.equals("map", ignoreCase = true)) && query.isNotEmpty()) {
                        ExploreLinkCodec.parseQuery(query)
                    } else null
                    AppRoute.Explore(section, areaLink)
                }
            }
            "places" -> when (val second = segments.getOrNull(1)?.lowercase()) {
                "import" -> AppRoute.FlightImport
                else -> AppRoute.Explore(second?.takeIf { it in EXPLORE_SECTIONS })
            }
            "country", "countries" -> {
                val rawKey = segments.getOrNull(1)
                val normalized = rawKey?.let(::normalizeCountryRouteKey)
                if (normalized == null) {
                    AppRoute.Explore("countries")
                } else {
                    val section = segments.getOrNull(2)?.lowercase()?.takeIf { it in COUNTRY_SECTIONS }
                    AppRoute.CountryProfile(normalized, section)
                }
            }
            "achievements" -> io.tripventory.shared.domain.wrapped.WrappedStoryLaunch.parseQuery(query)?.let(AppRoute::WrappedStory)
                ?: if ("wrapped=worldmark" in query.split('&')) AppRoute.WrappedWorldmark
            else query.split('&').firstOrNull { it.startsWith("wrapped=") }?.removePrefix("wrapped=")?.split("..")
                ?.takeIf { it.size == 2 && isIsoDay(it[0]) && isIsoDay(it[1]) && it[0] <= it[1] }?.let { AppRoute.WrappedJourney(it[0], it[1]) }
                ?: AppRoute.Achievements
            "trash" -> AppRoute.Trash
            "story" -> AppRoute.TravelStory(
                draftId = segments.getOrNull(1)?.takeIf(::isSafeId),
                startVoice = "mode=voice" in query.split('&')
            )
            "journeys" -> segments.getOrNull(1)?.takeIf(::isSafeId)?.let(AppRoute::JourneyDetail) ?: AppRoute.RoadTrips
            "settings" -> AppRoute.Settings(segments.getOrNull(1)?.lowercase()?.takeIf { it in SETTINGS_GROUPS })
            "s" -> segments.getOrNull(1)?.takeIf(::isSafeToken)?.let(AppRoute::SharedSnapshot) ?: DEFAULT
            "live" -> segments.getOrNull(1)?.takeIf(::isSafeToken)?.let(AppRoute::LiveOdyssey) ?: DEFAULT
            "fly" -> segments.getOrNull(1)?.takeIf(::isSafeToken)?.let(AppRoute::FlyTogether) ?: DEFAULT
            else -> DEFAULT
        }
    }

    /** Editorial IDs are read-only details, never accepted as flight-record or capture UUIDs. */
    fun isEditorialSubject(id: String): Boolean {
        val scope = id.substringBefore(':')
        val slug = id.substringAfter(':', "")
        return scope in setOf("sight", "unesco", "curated") && slug.length in 1..160 &&
            slug.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }
    }

    private fun isIsoDay(value: String): Boolean = runCatching { kotlinx.datetime.LocalDate.parse(value) }.isSuccess && value.length == 10

    private fun isUuid(value: String): Boolean = value.length == 36 && value.withIndex().all { (i, c) -> if (i in intArrayOf(8, 13, 18, 23)) c == '-' else c.isDigit() || c.lowercaseChar() in 'a'..'f' }

    private fun isSafeToken(value: String): Boolean = value.length in 16..160 && value.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' }

    private fun isSafeId(value: String): Boolean = value.length in 8..64 && value.all { it.isLetterOrDigit() || it == '-' }

    private fun isSafeIcaoCode(value: String): Boolean = value.length in 2..4 && value.all { it in 'A'..'Z' || it in '0'..'9' }

    private fun isSafeAlbumCode(value: String): Boolean = value.length in 2..64 && value.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '-' }
}
