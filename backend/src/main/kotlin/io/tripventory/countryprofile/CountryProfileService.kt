package io.tripventory.countryprofile

import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.shared.countryprofile.*
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

@Service
class CountryProfileService(
    private val catalogue: CountryProfileCatalogue,
    private val countryCatalog: CountryCatalogService,
    private val jdbc: JdbcTemplate,
    private val objectMapper: ObjectMapper,
) {
    @Transactional(readOnly = true)
    fun getProfile(userId: UUID, rawKey: String, acceptLanguage: String?): CountryProfileDto? {
        val progress = countryCatalog.progress(userId, acceptLanguage)
        // Resolve UUID against canonical country entities first, then curated mapKey / ISO fallback.
        val matchedItem = progress.countries.firstOrNull { it.geoEntityId.toString().equals(rawKey.trim(), ignoreCase = true) }
            ?: catalogue.resolveKey(rawKey)?.let { resolved ->
                progress.countries.firstOrNull { it.mapKey.equals(resolved, ignoreCase = true) }
            }
        val key = matchedItem?.mapKey ?: catalogue.resolveKey(rawKey) ?: return null
        val entry = catalogue.byMapKey[key] ?: return null

        val saved = jdbc.queryForObject(
            "SELECT COUNT(*) FROM user_saved_countries WHERE user_id = ? AND country_key = ?",
            Int::class.java,
            userId, key,
        )?.let { it > 0 } ?: false

        val checklistCompleted = loadChecklistState(userId, key)
        val defaultChecklist = buildDefaultChecklist(entry, checklistCompleted)
        val sortedChecklist = CountryContextResolver.sortChecklist(defaultChecklist)

        val visited = matchedItem?.visited ?: false
        val context = CountryContextResolver.resolve(
            todayIso = LocalDate.now().toString(),
            visitedPreviously = visited,
            trips = emptyList(),
        )

        val story = CountryStoryDto(
            visited = visited,
            lastVisitedOn = matchedItem?.lastVisitedOn,
            firstVisitedOn = matchedItem?.lastVisitedOn,
            evidenceItems = if (visited) listOf("Recorded in your visited countries catalogue") else emptyList(),
        )

        val similar = catalogue.byMapKey.values
            .filter { it.mapKey != key && it.atlas.continentCode != null && it.atlas.continentCode == entry.atlas.continentCode && it.score.total != null }
            .sortedBy { kotlin.math.abs((it.score.total ?: 0.0) - (entry.score.total ?: 8.0)) }
            .take(4)
            .map { it.mapKey }

        val gateways = matchedItem?.geoEntityId?.let { loadGateways(it) }.orEmpty()

        val localized = catalogue.localize(entry, acceptLanguage)

        return CountryProfileDto(
            geoEntityId = matchedItem?.geoEntityId?.toString() ?: key,
            mapKey = key,
            isoAlpha2 = matchedItem?.isoAlpha2 ?: entry.iso2,
            isoAlpha3 = matchedItem?.isoAlpha3 ?: entry.iso3,
            name = matchedItem?.name ?: key,
            flagEmoji = matchedItem?.flagEmoji,
            flagAssetKey = matchedItem?.flagAssetKey,
            centerLatitude = matchedItem?.mapLatitude ?: entry.centerLat,
            centerLongitude = matchedItem?.mapLongitude ?: entry.centerLon,
            annualVisitors = matchedItem?.annualVisitors ?: entry.annualVisitors,
            population = matchedItem?.population ?: entry.population,
            safetyLevel = matchedItem?.safetyLevel ?: entry.safetyLevel,
            dependentOfIso = matchedItem?.dependentOfIso,
            categoryCodes = matchedItem?.categoryCodes.orEmpty(),
            visited = visited,
            saved = saved,
            headline = localized.headline,
            editorialReason = entry.score.signatureHighlightTitle,
            score = entry.score,
            essentials = localized.essentials,
            atlas = localized.atlas,
            machineTranslated = localized.machineTranslated,
            seasonality = entry.seasonality,
            highlights = entry.highlights,
            gateways = gateways,
            checklist = sortedChecklist,
            story = story,
            tripContext = context,
            similarCountryKeys = similar,
            dataVersion = catalogue.dataVersion,
            allowManualCountryMarking = progress.allowManualCountryMarking,
        )
    }

    @Transactional(readOnly = true)
    fun getTravellerSettings(userId: UUID): TravellerSettingsDto {
        val raw = jdbc.query(
            "SELECT settings_json FROM user_traveller_settings WHERE user_id = ?",
            { rs, _ -> rs.getString("settings_json") },
            userId,
        ).firstOrNull() ?: return TravellerSettingsDto()
        return runCatching {
            val stored = objectMapper.readValue(raw, TravellerSettingsDto::class.java)
            // Profiles saved before explicit device selection may contain inferred 100–240 V.
            if (stored.deviceConfirmed) stored else stored.copy(plugProfile = PlugProfileDto())
        }.getOrDefault(TravellerSettingsDto())
    }

    @Transactional
    fun updateTravellerSettings(userId: UUID, settings: TravellerSettingsDto): TravellerSettingsDto {
        lockSettings(userId)
        val current = getTravellerSettings(userId)
        val next = current.dealPreferences
        val changedBases = current.homeAirportIatas != settings.homeAirportIatas
        val changedClub = current.wizzDiscountClub != settings.wizzDiscountClub
        if ((changedBases || changedClub) && next.version != settings.dealPreferences.version) {
            throw org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT)
        }
        val merged = if (!changedBases && !changedClub) next else next.copy(
            version = next.version + 1,
            filter = next.filter?.copy(
                origins = if (changedBases) settings.homeAirportIatas.map { it.trim().uppercase() }.toSet()
                    .intersect(io.tripventory.shared.deals.pilotOrigins) else next.filter!!.origins,
                wdc = settings.wizzDiscountClub,
            )
        )
        return saveSettings(userId, settings.copy(dealPreferences = merged))
    }

    private fun lockSettings(userId: UUID) {
        jdbc.queryForList("SELECT pg_advisory_xact_lock(1291, hashtext(?))", userId.toString())
    }

    @Transactional
    fun updateDeals(userId: UUID, preferences: io.tripventory.shared.deals.DealPreferences): io.tripventory.shared.deals.DealPreferences {
        require(preferences.valid())
        lockSettings(userId)
        val current = getTravellerSettings(userId)
        if (current.dealPreferences.version != preferences.version) {
            throw org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT)
        }
        val updated = preferences.copy(version = preferences.version + 1)
        return saveSettings(userId, current.copy(
            dealPreferences = updated,
            wizzDiscountClub = updated.filter?.wdc ?: current.wizzDiscountClub,
        )).dealPreferences
    }

    private fun saveSettings(userId: UUID, settings: TravellerSettingsDto): TravellerSettingsDto {
        val stamped = settings.copy(
            referenceCurrency = settings.referenceCurrency.trim().uppercase().takeIf { SupportedFiatCurrencies.isSupported(it) } ?: "PLN",
            homeAirportIatas = settings.homeAirportIatas.map { it.trim().uppercase() }.filter { it.matches(Regex("[A-Z]{3}")) }.distinct().take(10),
            passportNationalities = settings.passportNationalities.map { it.trim().uppercase() }.filter { it.length == 2 }.distinct().take(5),
            updatedAt = Instant.now().toString(),
        )
        val encoded = objectMapper.writeValueAsString(stamped)
        jdbc.update(
            """
            INSERT INTO user_traveller_settings (user_id, settings_json, updated_at)
            VALUES (?, ?, now())
            ON CONFLICT (user_id) DO UPDATE SET settings_json = EXCLUDED.settings_json, updated_at = now()
            """.trimIndent(),
            userId, encoded,
        )
        return stamped
    }

    @Transactional
    fun setChecklistItem(userId: UUID, rawKey: String, itemKey: String, completed: Boolean, ruleVersion: String = "v1") {
        val key = catalogue.resolveKey(rawKey) ?: return
        jdbc.update(
            """
            INSERT INTO user_country_checklist_state (user_id, country_key, trip_key, item_key, completed, rule_version, updated_at)
            VALUES (?, ?, '', ?, ?, ?, now())
            ON CONFLICT (user_id, country_key, trip_key, item_key)
            DO UPDATE SET completed = EXCLUDED.completed, rule_version = EXCLUDED.rule_version, updated_at = now()
            """.trimIndent(),
            userId, key, itemKey.take(64), completed, ruleVersion.take(32),
        )
    }

    @Transactional
    fun setSaved(userId: UUID, rawKey: String, saved: Boolean): Boolean {
        val key = catalogue.resolveKey(rawKey) ?: return false
        if (saved) {
            jdbc.update(
                "INSERT INTO user_saved_countries (user_id, country_key) VALUES (?, ?) ON CONFLICT DO NOTHING",
                userId, key,
            )
        } else {
            jdbc.update(
                "DELETE FROM user_saved_countries WHERE user_id = ? AND country_key = ?",
                userId, key,
            )
        }
        return saved
    }

    @Transactional
    fun saveItinerary(userId: UUID, rawKey: String, title: String, days: Int, style: String): SavedCountryItineraryDto? {
        val key = catalogue.resolveKey(rawKey) ?: return null
        val id = UUID.randomUUID()
        val now = Instant.now().toString()
        val safeTitle = title.trim().take(120).ifEmpty { "$key ${days}d" }
        val safeDays = days.coerceIn(1, 30)
        val safeStyle = style.trim().uppercase().take(24).ifEmpty { "ESSENTIAL" }
        jdbc.update(
            "INSERT INTO user_saved_itineraries (id, user_id, country_key, title, days, style) VALUES (?, ?, ?, ?, ?, ?)",
            id, userId, key, safeTitle, safeDays, safeStyle,
        )
        return SavedCountryItineraryDto(id.toString(), key, safeTitle, safeDays, safeStyle, now)
    }

    @Transactional
    fun deleteItinerary(userId: UUID, rawKey: String, itineraryId: UUID) {
        val key = catalogue.resolveKey(rawKey) ?: return
        jdbc.update(
            "DELETE FROM user_saved_itineraries WHERE id = ? AND user_id = ? AND country_key = ?",
            itineraryId, userId, key,
        )
    }

    private fun loadChecklistState(userId: UUID, countryKey: String): Map<String, Boolean> {
        val map = mutableMapOf<String, Boolean>()
        jdbc.query(
            "SELECT item_key, completed FROM user_country_checklist_state WHERE user_id = ? AND country_key = ? AND trip_key = ''",
            { rs, _ -> map[rs.getString("item_key")] = rs.getBoolean("completed") },
            userId, countryKey,
        )
        return map
    }

    private fun loadGateways(countryGeoEntityId: UUID): List<CountryGatewayAirportDto> {
        val rows = runCatching {
            jdbc.query(
                """
                SELECT DISTINCT
                    a.current_iata_code AS iata,
                    e.canonical_name AS name,
                    c.canonical_name AS city,
                    a.latitude AS lat,
                    a.longitude AS lon
                FROM airport_detail a
                JOIN geo_entity e ON e.id = a.geo_entity_id
                LEFT JOIN geo_entity c ON c.id = a.city_geo_entity_id
                WHERE e.lifecycle_status = 'ACTIVE'
                  AND a.current_iata_code IS NOT NULL
                  AND (
                      a.country_geo_entity_id = ?
                      OR EXISTS (
                          SELECT 1
                          FROM geo_entity_relationship r
                          WHERE r.child_geo_entity_id = a.geo_entity_id
                            AND r.parent_geo_entity_id = ?
                            AND r.relationship_type = 'LOCATED_IN'
                            AND r.source_code = 'TRIPVENTORY_CONSTITUENT_AIRPORT'
                      )
                  )
                """.trimIndent(),
                { rs, _ ->
                    val iata = rs.getString("iata")?.trim()?.uppercase() ?: return@query null
                    val paxInfo = catalogue.passengersByIata[iata]
                    CountryGatewayAirportDto(
                        iata = iata,
                        name = rs.getString("name") ?: iata,
                        city = rs.getString("city"),
                        annualPassengers = paxInfo?.first,
                        passengerYear = paxInfo?.second,
                        international = true,
                        latitude = rs.getObject("lat")?.let { (it as Number).toDouble() },
                        longitude = rs.getObject("lon")?.let { (it as Number).toDouble() },
                    )
                },
                countryGeoEntityId, countryGeoEntityId,
            ).filterNotNull()
        }.getOrDefault(emptyList())
        return rows
            .sortedWith(compareByDescending<CountryGatewayAirportDto> { it.annualPassengers ?: -1L }.thenBy { it.iata })
            .take(6)
    }

    private fun buildDefaultChecklist(entry: CountryProfileCatalogue.RawEntry, done: Map<String, Boolean>): List<ChecklistItemDto> = buildList {
        // The verdict is resolved on the client for the selected citizenship only.
        if (entry.essentials.entryRules.isNotEmpty()) {
            add(ChecklistItemDto(
                key = "entry-docs", title = "Check entry documents",
                whyItMatters = "Requirements depend on your citizenship.",
                actionHint = "Check the rules for the document you will use.",
                critical = true, completed = done["entry-docs"] == true,
            ))
        }
        if (entry.essentials.power.socketTypes.isNotEmpty()) {
            add(
                ChecklistItemDto(
                    key = "power-adapter",
                    title = "Check plug adapter & voltage",
                    whyItMatters = "Socket types: ${entry.essentials.power.socketTypes.joinToString("/")}.",
                    actionHint = "Verify charger label supports ${entry.essentials.power.voltageMin ?: "?"}V.",
                    dueDaysBefore = 3,
                    critical = entry.essentials.power.voltageMax?.let { it <= 135 } == true,
                    sourceName = entry.essentials.power.provenance?.sourceName,
                    lastVerifiedAt = entry.essentials.lastVerifiedAt,
                    completed = done["power-adapter"] == true,
                )
            )
        }
        add(
            ChecklistItemDto(
                key = "offline-pack",
                title = "Save offline landing pack",
                whyItMatters = "Keeps emergency numbers, phrases, and transfer notes ready at arrival.",
                actionHint = "Open Po wylądowaniu before boarding.",
                dueDaysBefore = 1,
                critical = false,
                sourceName = "Tripventory",
                lastVerifiedAt = entry.essentials.lastVerifiedAt,
                completed = done["offline-pack"] == true,
            )
        )
    }
}
