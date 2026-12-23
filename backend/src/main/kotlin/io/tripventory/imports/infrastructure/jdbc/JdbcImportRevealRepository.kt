package io.tripventory.imports.infrastructure.jdbc

import io.tripventory.common.regionalFlagEmoji
import io.tripventory.collections.application.CollectionProgressReader
import io.tripventory.collections.application.SetProgress
import io.tripventory.common.NotFoundException
import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.geography.domain.Airport
import io.tripventory.imports.application.BatchFlightFact
import io.tripventory.imports.application.ImportRevealRepository
import io.tripventory.imports.application.RevealCountryMeta
import io.tripventory.imports.application.SystemSetLabel
import io.tripventory.shared.domain.footprint.FlightPrecision
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import io.tripventory.shared.domain.footprint.LandingOverride
import io.tripventory.shared.flight.FlownAircraft
import kotlinx.datetime.LocalDate
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class JdbcImportRevealRepository(
    private val jdbc: JdbcTemplate,
    private val setProgress: CollectionProgressReader
) : ImportRevealRepository {

    override fun loadBatchFlights(userId: UUID, batchId: UUID): List<BatchFlightFact> {
        val exists = jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM csv_import_batch WHERE id = ? AND user_id = ?)",
            Boolean::class.java, batchId, userId
        ) ?: false
        if (!exists) throw NotFoundException("Import batch was not found")

        return jdbc.query(
            """SELECT f.activity_id, f.origin_airport_id,
                      CASE WHEN f.flight_status = 'DIVERTED' THEN COALESCE(f.actual_destination_airport_id, f.destination_airport_id) ELSE f.destination_airport_id END AS destination_airport_id,
                      COALESCE(f.actual_departure_local::date, f.scheduled_departure_local::date, f.scheduled_departure_date, f.departure_span_start) AS dep_date,
                      COALESCE(f.actual_arrival_local::date, f.scheduled_arrival_local::date, f.scheduled_arrival_date, f.departure_span_end) AS arr_date,
                      f.time_precision,
                      COALESCE(f.actual_departure_at, f.scheduled_departure_at) AS dep_at,
                      COALESCE(f.actual_arrival_at, f.scheduled_arrival_at) AS arr_at,
                      o.mode AS override_mode,
                      f.aircraft_type_code,
                      f.actual_aircraft_registration
                 FROM csv_import_row r
                 JOIN flight_activity f ON f.activity_id = r.committed_activity_id AND f.user_id = ?
                 JOIN activity a ON a.id = f.activity_id AND a.user_id = f.user_id
                 LEFT JOIN flight_country_stay_override o ON o.activity_id = f.activity_id
                WHERE r.batch_id = ?
                  AND r.row_state = 'COMMITTED'
                  AND r.committed_activity_id IS NOT NULL
                  AND a.deleted_at IS NULL
                  AND a.status <> 'SOFT_DELETED'
                  AND f.flight_status IN ('COMPLETED', 'DIVERTED')
                ORDER BY r.row_number""".trimIndent(),
            { rs, _ ->
                BatchFlightFact(
                    segment = FlightSegmentFact(
                        id = rs.getObject("activity_id", UUID::class.java).toString(),
                        departureAirportId = rs.getObject("origin_airport_id", UUID::class.java).toString(),
                        arrivalAirportId = rs.getObject("destination_airport_id", UUID::class.java).toString(),
                        precision = when (rs.getString("time_precision")) {
                            "MONTH" -> FlightPrecision.MONTH
                            "YEAR" -> FlightPrecision.YEAR
                            "DATE_ONLY" -> FlightPrecision.DATE_ONLY
                            else -> FlightPrecision.TIMED
                        },
                        departLocalDate = rs.getDate("dep_date").toLocalDate().toKx(),
                        arriveLocalDate = rs.getDate("arr_date").toLocalDate().toKx(),
                        departUtcMs = rs.getTimestamp("dep_at")?.time,
                        arriveUtcMs = rs.getTimestamp("arr_at")?.time,
                        landingOverride = rs.getString("override_mode")?.let(LandingOverride::valueOf)
                    ),
                    aircraftTypeCode = rs.getString("aircraft_type_code"),
                    aircraftRegistration = rs.getString("actual_aircraft_registration")
                )
            },
            userId, batchId
        )
    }

    override fun loadPreExistingAircraft(userId: UUID, excludeActivityIds: Set<String>): List<FlownAircraft> {
        val excludeUuids = excludeActivityIds.map(UUID::fromString).toTypedArray()
        return jdbc.query(
            """SELECT f.aircraft_type_code, f.actual_aircraft_registration
                 FROM flight_activity f
                 JOIN activity a ON a.id = f.activity_id AND a.user_id = f.user_id
                WHERE f.user_id = ?
                  AND f.flight_status IN ('COMPLETED', 'DIVERTED')
                  AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'
                  AND f.aircraft_type_code IS NOT NULL
                  AND NOT (f.activity_id = ANY(?))""".trimIndent(),
            { rs, _ -> FlownAircraft(rs.getString("aircraft_type_code"), rs.getString("actual_aircraft_registration")) },
            userId, excludeUuids
        )
    }

    override fun loadCountryMeta(geoEntityIds: Set<String>, languageTag: String): Map<String, RevealCountryMeta> {
        if (geoEntityIds.isEmpty()) return emptyMap()
        val language = LanguagePreferences.fromAcceptLanguage(languageTag)
        val ids = geoEntityIds.map(UUID::fromString).toTypedArray()
        return jdbc.query(
            """SELECT e.id,
                      COALESCE((SELECT n.name FROM geo_entity_name n
                                 WHERE n.geo_entity_id = e.id AND lower(n.language_tag) IN (?, ?, 'en')
                                 ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                                          n.is_preferred_name DESC, n.name_type, n.name LIMIT 1), e.canonical_name) AS display_name,
                      u.iso_3166_1_alpha2, u.iso_3166_1_alpha3, u.map_key, u.flag_asset_key,
                      COALESCE((SELECT string_agg(gc.category_code, ',')
                                  FROM geo_entity_country_category gc
                                 WHERE gc.geo_entity_id = e.id), '') AS category_codes
                 FROM geo_entity e
                 JOIN territorial_unit_detail u ON u.geo_entity_id = e.id
                WHERE e.id = ANY(?)""".trimIndent(),
            { rs, _ ->
                val id = rs.getObject("id", UUID::class.java).toString()
                val alpha2 = rs.getString("iso_3166_1_alpha2")?.trim()?.takeIf(String::isNotBlank)
                val alpha3 = rs.getString("iso_3166_1_alpha3")?.trim()?.takeIf(String::isNotBlank)
                val mapKey = rs.getString("map_key")?.trim()?.takeIf(String::isNotBlank)
                val flagAssetKey = rs.getString("flag_asset_key")?.trim()?.takeIf(String::isNotBlank)
                val categories = rs.getString("category_codes").split(',').filter(String::isNotBlank).toSet()
                RevealCountryMeta(
                    geoEntityId = id,
                    name = rs.getString("display_name"),
                    isoAlpha2 = alpha2,
                    isoAlpha3 = alpha3,
                    mapKey = mapKey,
                    flagEmoji = alpha2?.let(::regionalFlagEmoji),
                    flagAssetKey = flagAssetKey,
                    categoryCodes = categories
                )
            },
            language.exactTag, language.baseTag, language.exactTag, language.baseTag, ids
        ).associateBy { it.geoEntityId }
    }

    override fun loadAirports(geoEntityIds: Set<String>, languageTag: String): Map<String, Airport> {
        if (geoEntityIds.isEmpty()) return emptyMap()
        val language = LanguagePreferences.fromAcceptLanguage(languageTag)
        val ids = geoEntityIds.map(UUID::fromString).toTypedArray()
        return jdbc.query(
            """SELECT e.id, a.current_iata_code, a.current_icao_code,
                      COALESCE(airport_label.name, e.canonical_name) AS canonical_name,
                      COALESCE(city_label.name, city.canonical_name) AS city_name,
                      COALESCE(country_label.name, country.canonical_name) AS country_name,
                      a.latitude, a.longitude, e.lifecycle_status, a.timezone_id,
                      a.source_ident, a.website_url, a.wikipedia_url, a.annual_passengers, a.passengers_year,
                      a.scheduled_service, a.elevation_meters, a.shortest_commercial_runway_meters,
                      a.unusual_surface_code, a.within_150km_major_hub, a.special_approach_code, a.vaulted_historic_tier
                 FROM airport_detail a
                 JOIN geo_entity e ON e.id = a.geo_entity_id
                 LEFT JOIN geo_entity city ON city.id = a.city_geo_entity_id
                 LEFT JOIN geo_entity country ON country.id = a.country_geo_entity_id
                 LEFT JOIN LATERAL (
                     SELECT n.name FROM geo_entity_name n
                      WHERE n.geo_entity_id = e.id AND lower(n.language_tag) IN (?, ?, 'en')
                      ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                               n.is_preferred_name DESC, n.name_type, n.name LIMIT 1
                 ) airport_label ON TRUE
                 LEFT JOIN LATERAL (
                     SELECT n.name FROM geo_entity_name n
                      WHERE n.geo_entity_id = city.id AND lower(n.language_tag) IN (?, ?, 'en')
                      ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                               n.is_preferred_name DESC, n.name_type, n.name LIMIT 1
                 ) city_label ON TRUE
                 LEFT JOIN LATERAL (
                     SELECT n.name FROM geo_entity_name n
                      WHERE n.geo_entity_id = country.id AND lower(n.language_tag) IN (?, ?, 'en')
                      ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                               n.is_preferred_name DESC, n.name_type, n.name LIMIT 1
                 ) country_label ON TRUE
                WHERE a.geo_entity_id = ANY(?)""".trimIndent(),
            { rs, _ ->
                Airport(
                    geoEntityId = rs.getObject("id", UUID::class.java),
                    iataCode = rs.getString("current_iata_code")?.trim()?.takeIf(String::isNotBlank),
                    icaoCode = rs.getString("current_icao_code")?.trim()?.takeIf(String::isNotBlank),
                    name = rs.getString("canonical_name"),
                    cityName = rs.getString("city_name"),
                    countryName = rs.getString("country_name"),
                    latitude = rs.getObject("latitude", Double::class.javaObjectType),
                    longitude = rs.getObject("longitude", Double::class.javaObjectType),
                    lifecycleStatus = rs.getString("lifecycle_status"),
                    timeZoneId = rs.getString("timezone_id"),
                    sourceIdent = rs.getString("source_ident"),
                    websiteUrl = rs.getString("website_url"),
                    wikipediaUrl = rs.getString("wikipedia_url"),
                    annualPassengers = rs.getObject("annual_passengers", Long::class.javaObjectType),
                    passengersYear = rs.getObject("passengers_year", Int::class.javaObjectType),
                    scheduledService = rs.getObject("scheduled_service", Boolean::class.javaObjectType),
                    elevationMeters = rs.getObject("elevation_meters", Int::class.javaObjectType),
                    shortestCommercialRunwayMeters = rs.getObject("shortest_commercial_runway_meters", Int::class.javaObjectType),
                    unusualSurfaceCode = rs.getString("unusual_surface_code"),
                    within150kmMajorHub = rs.getObject("within_150km_major_hub", Boolean::class.javaObjectType),
                    specialApproachCode = rs.getString("special_approach_code"),
                    vaultedHistoricTier = rs.getString("vaulted_historic_tier")
                )
            },
            language.exactTag, language.baseTag, language.exactTag, language.baseTag,
            language.exactTag, language.baseTag, language.exactTag, language.baseTag,
            language.exactTag, language.baseTag, language.exactTag, language.baseTag,
            ids
        ).associateBy { it.geoEntityId.toString() }
    }

    override fun loadSetProgress(collectedIds: Set<UUID>, collectionIds: Collection<UUID>?): List<SetProgress> =
        if (collectedIds.isEmpty() || collectionIds?.isEmpty() == true) emptyList() else setProgress.progress(collectedIds, collectionIds)

    override fun loadSystemSetLabels(collectionIds: Set<UUID>): Map<UUID, SystemSetLabel> {
        if (collectionIds.isEmpty()) return emptyMap()
        return jdbc.query(
            """SELECT c.id, c.system_code, c.name, c.name_key
                 FROM collection c
                WHERE c.collection_kind = 'SYSTEM_SET' AND c.id = ANY(?)""".trimIndent(),
            { rs, _ ->
                SystemSetLabel(
                    collectionId = rs.getObject("id", UUID::class.java),
                    systemCode = rs.getString("system_code"),
                    name = rs.getString("name"),
                    nameKey = rs.getString("name_key")
                )
            },
            collectionIds.toTypedArray()
        ).associateBy { it.collectionId }
    }



    private fun java.time.LocalDate.toKx() = LocalDate(year, monthValue, dayOfMonth)
}
