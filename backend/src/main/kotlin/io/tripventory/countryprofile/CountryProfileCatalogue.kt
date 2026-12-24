package io.tripventory.countryprofile

import io.tripventory.shared.countryprofile.*
import org.springframework.stereotype.Component
import java.io.BufferedReader
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

/**
 * Loads the versioned Country Profile static datasets from classpath
 * (`catalogue/country-profile/` TSV files) and precomputes Atlas competition ranks at startup.
 */
@Component
class CountryProfileCatalogue {
    data class RawEntry(
        val mapKey: String,
        val iso2: String?,
        val iso3: String?,
        val headline: String?,
        val essentials: CountryEssentialsDto,
        val atlas: CountryAtlasDto,
        val score: DestinationScoreDto,
        val seasonality: List<CountrySeasonMonthDto>,
        val centerLat: Double?,
        val centerLon: Double?,
        val annualVisitors: Long?,
        val population: Long?,
        val safetyLevel: Int?,
    )

    final val byMapKey: Map<String, RawEntry>
    private val byIso3: Map<String, String>
    private val byIso2: Map<String, String>
    final val dataVersion: String = "v1.0-2026-12-24"

    init {
        val essentialsRows = readTsv("catalogue/country-profile/essentials-core.tsv")
        val entryRows = readTsv("catalogue/country-profile/entry-pl.tsv").groupBy { it["map_key"] ?: "" }
        val atlasRows = readTsv("catalogue/country-profile/atlas-indicators.tsv").associateBy { it["map_key"] ?: "" }
        val scoreRows = readTsv("catalogue/country-profile/scores-v1.tsv").associateBy { it["map_key"] ?: "" }
        val seasonRows = readTsv("catalogue/country-profile/seasonality.tsv").groupBy { it["map_key"] ?: "" }
        val phraseRows = readTsv("catalogue/country-profile/phrases.tsv").groupBy { it["map_key"] ?: "" }

        // Precompute competition ranks across verified destinations (excluding UNKNOWN).
        val areaRanks = CountryAtlasRecordsEngine.rankMetric(atlasRows.mapValues { it.value["area_total_km2"]?.toDoubleOrNull() })
        val popRanks = CountryAtlasRecordsEngine.rankMetric(atlasRows.mapValues { it.value["population"]?.toDoubleOrNull() })
        val densityRanks = CountryAtlasRecordsEngine.rankMetric(atlasRows.mapValues { it.value["density_per_km2"]?.toDoubleOrNull() })
        val highRanks = CountryAtlasRecordsEngine.rankMetric(atlasRows.mapValues { it.value["highest_m"]?.toDoubleOrNull() })
        val meanAltRanks = CountryAtlasRecordsEngine.rankMetric(atlasRows.mapValues { it.value["mean_altitude_m"]?.toDoubleOrNull() })
        val coastRanks = CountryAtlasRecordsEngine.rankMetric(atlasRows.mapValues { it.value["coastline_km"]?.toDoubleOrNull()?.takeIf { c -> c > 0 } })
        val visitorRanks = CountryAtlasRecordsEngine.rankMetric(atlasRows.mapValues { it.value["annual_visitors"]?.toDoubleOrNull() })

        val map = LinkedHashMap<String, RawEntry>(essentialsRows.size)
        val iso3Index = HashMap<String, String>()
        val iso2Index = HashMap<String, String>()

        for (er in essentialsRows) {
            val key = er["map_key"]?.takeIf { it.isNotEmpty() } ?: continue
            val iso2 = er["iso2"]?.takeIf { it.isNotEmpty() }
            val iso3 = er["iso3"]?.takeIf { it.isNotEmpty() }
            val ar = atlasRows[key] ?: emptyMap()
            val sr = scoreRows[key] ?: emptyMap()
            val reviewedAt = er["reviewed_at"]?.takeIf { it.isNotEmpty() }
            val srcName = er["source_name"]?.takeIf { it.isNotEmpty() } ?: "Tripventory Country Profile"
            val state = runCatching { FactState.valueOf(er["state"] ?: "UNKNOWN") }.getOrDefault(FactState.UNKNOWN)
            val prov = FactProvenance(sourceName = srcName, reviewedAt = reviewedAt, state = state)

            val currencyCode = er["currency_code"]?.takeIf { it.isNotEmpty() }
            val currencies = if (currencyCode != null) {
                listOf(
                    CurrencyInfoDto(
                        code = currencyCode,
                        name = er["currency_name"]?.ifEmpty { currencyCode } ?: currencyCode,
                        symbol = er["currency_symbol"]?.ifEmpty { currencyCode } ?: currencyCode,
                        decimals = er["currency_decimals"]?.toIntOrNull() ?: 2,
                    )
                )
            } else emptyList()

            val entryRules = entryRows[key].orEmpty().map { r ->
                EntryRuleDto(
                    citizenshipIso2 = r["citizenship_iso2"] ?: "PL",
                    outcome = runCatching { EntryOutcome.valueOf(r["outcome"] ?: "UNKNOWN") }.getOrDefault(EntryOutcome.UNKNOWN),
                    nationalIdAccepted = r["id_accepted"]?.toBoolOrNull(),
                    passportAccepted = r["passport_accepted"]?.toBoolOrNull(),
                    temporaryPassportAccepted = r["temp_passport_accepted"]?.toBoolOrNull(),
                    minValidityMonths = r["min_validity_months"]?.toIntOrNull(),
                    validityReferenceEvent = r["validity_ref_event"]?.takeIf { it.isNotEmpty() },
                    blankPagesRequired = r["blank_pages"]?.toIntOrNull(),
                    stayLimitDays = r["stay_limit_days"]?.toIntOrNull(),
                    rollingWindowDays = r["rolling_window_days"]?.toIntOrNull(),
                    onwardProofRequired = r["onward_proof"]?.toBoolOrNull(),
                    stayLimitMonths = r["stay_limit_months"]?.toIntOrNull(),
                    nationalIdStayLimitDays = r["id_stay_limit_days"]?.toIntOrNull(),
                    caveatKey = r["caveat_key"]?.takeIf { it.isNotEmpty() },
                    reviewDue = r["review_due"]?.takeIf { it.isNotEmpty() },
                    officialPortalUrl = r["mfa_url"]?.takeIf { it.isNotEmpty() },
                    mfaUrl = (r["supporting_url"]?.takeIf { it.isNotEmpty() } ?: r["mfa_url"]?.takeIf { it.isNotEmpty() }),
                    provenance = FactProvenance(
                        sourceName = "Official entry authority",
                        sourceUrl = r["mfa_url"]?.takeIf { it.isNotEmpty() },
                        reviewedAt = r["reviewed_at"]?.takeIf { it.isNotEmpty() },
                        state = runCatching { FactState.valueOf(r["state"] ?: "UNKNOWN") }.getOrDefault(FactState.UNKNOWN),
                    ),
                )
            }

            val phrases = phraseRows[key].orEmpty().map { p ->
                PhraseEntryDto(
                    key = p["phrase_key"] ?: "",
                    nativeText = p["native_text"] ?: "",
                    transliteration = p["transliteration"]?.takeIf { it.isNotEmpty() },
                    languageCode = p["lang_code"]?.takeIf { it.isNotEmpty() },
                    isRtl = p["is_rtl"] == "true",
                )
            }

            val essentials = CountryEssentialsDto(
                primaryTimeZoneId = er["primary_tz"]?.takeIf { it.isNotEmpty() },
                timeZoneIds = er["all_tzs"]?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty(),
                currencies = currencies,
                tapWater = TapWaterInfoDto(
                    verdict = runCatching { TapWaterVerdict.valueOf(er["tap_water_verdict"] ?: "UNKNOWN") }.getOrDefault(TapWaterVerdict.UNKNOWN),
                    scope = er["tap_water_scope"]?.takeIf { it.isNotEmpty() },
                    validUntil = er["tap_water_review_due"]?.takeIf { it.isNotEmpty() },
                    provenance = FactProvenance(
                        sourceName = "Official drinking-water or travel-health guidance",
                        sourceUrl = er["tap_water_source_url"]?.takeIf { it.isNotEmpty() },
                        reviewedAt = reviewedAt.takeIf { !er["tap_water_source_url"].isNullOrBlank() },
                        state = if (!er["tap_water_source_url"].isNullOrBlank()) FactState.VERIFIED
                            else if (er["tap_water_verdict"] == "NOT_APPLICABLE") FactState.NOT_APPLICABLE
                            else FactState.UNKNOWN,
                    ),
                ),
                power = PowerInfoDto(
                    socketTypes = er["socket_types"]?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty(),
                    voltageMin = er["voltage_min"]?.toIntOrNull(),
                    voltageMax = er["voltage_max"]?.toIntOrNull(),
                    frequencyHz = er["frequency_hz"]?.toIntOrNull(),
                    additionalFrequencyHz = er["frequency_alt_hz"]?.toIntOrNull(),
                    mixedInstallations = er["mixed_power"] == "true",
                    provenance = FactProvenance(sourceName = "Household mains reference",
                        sourceUrl = er["power_source_url"]?.takeIf { it.isNotEmpty() },
                        reviewedAt = reviewedAt.takeIf { !er["power_source_url"].isNullOrBlank() },
                        state = if (er["power_source_url"].isNullOrBlank()) FactState.ESTIMATED else FactState.VERIFIED),
                ),
                cardCash = CardCashInfoDto(
                    band = runCatching { CardCashBand.valueOf(er["card_cash_band"] ?: "UNKNOWN") }.getOrDefault(CardCashBand.UNKNOWN),
                    measuredCardPercent = er["measured_card_pct"]?.toDoubleOrNull(),
                    provenance = prov,
                ),
                languages = LanguageInfoDto(
                    officialLanguages = er["lang_official"]?.split("|")?.filter { it.isNotEmpty() }.orEmpty(),
                    commonlySpoken = er["lang_common"]?.split("|")?.filter { it.isNotEmpty() }.orEmpty(),
                    englishPracticalityBand = er["english_band"]?.toIntOrNull(),
                    scriptKind = runCatching { ScriptKind.valueOf(er["script_kind"] ?: "UNKNOWN") }.getOrDefault(ScriptKind.UNKNOWN),
                    scriptSpecimen = er["script_specimen"]?.takeIf { it.isNotEmpty() },
                    isRtl = er["is_rtl"] == "true",
                    bilingualRoadSigns = er["bilingual_signs"]?.toBoolOrNull(),
                    bilingualMenus = er["bilingual_menus"]?.toBoolOrNull(),
                    provenance = prov,
                ),
                phrases = phrases,
                measurements = MeasurementInfoDto(
                    overall = runCatching { UnitSystemKind.valueOf(er["unit_overall"] ?: "UNKNOWN") }.getOrDefault(UnitSystemKind.UNKNOWN),
                    distanceUnit = er["unit_distance"]?.ifEmpty { "km" } ?: "km",
                    speedUnit = er["unit_speed"]?.ifEmpty { "km/h" } ?: "km/h",
                    temperatureUnit = er["unit_temp"]?.ifEmpty { "°C" } ?: "°C",
                    lengthUnit = er["unit_length"]?.ifEmpty { "cm" } ?: "cm",
                    weightUnit = er["unit_weight"]?.ifEmpty { "kg" } ?: "kg",
                    fuelUnit = er["unit_fuel"]?.ifEmpty { "L" } ?: "L",
                    provenance = prov,
                ),
                entryRules = entryRules,
                emergency = EmergencyNumbersDto(
                    general = er["emergency_general"]?.takeIf { it.isNotEmpty() },
                    police = er["emergency_police"]?.takeIf { it.isNotEmpty() },
                    ambulance = er["emergency_ambulance"]?.takeIf { it.isNotEmpty() },
                    fire = er["emergency_fire"]?.takeIf { it.isNotEmpty() },
                    provenance = prov,
                ),
                connectivity = ConnectivityInfoDto(
                    callingPrefix = er["calling_prefix"]?.takeIf { it.isNotEmpty() },
                    esimSupported = er["esim_supported"]?.toBoolOrNull(),
                    provenance = prov,
                ),
                driving = DrivingInfoDto(
                    side = runCatching { DrivingSide.valueOf(er["driving_side"] ?: "UNKNOWN") }.getOrDefault(DrivingSide.UNKNOWN),
                    idpConvention = er["idp_note"]?.takeIf { it.isNotEmpty() },
                    minRentalAge = er["min_rental_age"]?.toIntOrNull(),
                    tollSystem = er["toll_system"]?.takeIf { it.isNotEmpty() },
                    provenance = prov,
                ),
                photography = PhotographyInfoDto(
                    droneStatus = er["drone_note"]?.takeIf { it.isNotEmpty() },
                    provenance = prov,
                ),
                dailyLife = DailyLifeInfoDto(
                    weekendDays = er["weekend_days"]?.takeIf { it.isNotEmpty() },
                    provenance = prov,
                ),
                lastVerifiedAt = reviewedAt,
            )

            val indicators = buildList {
                areaRanks[key]?.let { add(toRow("area_total_km2", it, "km²", srcName)) }
                popRanks[key]?.let { add(toRow("population", it, "", "World Bank / UN WPP")) }
                densityRanks[key]?.let { add(toRow("density_per_km2", it, "/km²", srcName)) }
                highRanks[key]?.let { add(toRow("highest_point_m", it, "m", srcName)) }
                meanAltRanks[key]?.let { add(toRow("mean_altitude_m", it, "m", srcName)) }
                coastRanks[key]?.let { add(toRow("coastline_km", it, "km", srcName)) }
                visitorRanks[key]?.let { add(toRow("annual_visitors", it, "", "Tripventory / UN Tourism")) }
            }

            val superlatives = CountryAtlasRecordsEngine.selectSuperlatives(indicators, limit = 3)
            val atlas = CountryAtlasDto(
                capital = ar["capital"]?.takeIf { it.isNotEmpty() },
                endonym = ar["endonym"]?.takeIf { it.isNotEmpty() },
                continentCode = ar["continent"]?.takeIf { it.isNotEmpty() },
                regionName = ar["subregion"]?.takeIf { it.isNotEmpty() },
                internetDomain = ar["tld"]?.takeIf { it.isNotEmpty() },
                areaTotalKm2 = ar["area_total_km2"]?.toDoubleOrNull(),
                areaLandKm2 = ar["area_land_km2"]?.toDoubleOrNull(),
                areaWaterKm2 = ar["area_water_km2"]?.toDoubleOrNull(),
                population = ar["population"]?.toLongOrNull(),
                densityPerKm2 = ar["density_per_km2"]?.toDoubleOrNull(),
                urbanizationPct = ar["urbanization_pct"]?.toDoubleOrNull(),
                highestPointName = ar["highest_name"]?.takeIf { it.isNotEmpty() },
                highestPointMeters = ar["highest_m"]?.toIntOrNull(),
                lowestPointName = ar["lowest_name"]?.takeIf { it.isNotEmpty() },
                lowestPointMeters = ar["lowest_m"]?.toIntOrNull(),
                meanAltitudeMeters = ar["mean_altitude_m"]?.toIntOrNull(),
                coastlineKm = ar["coastline_km"]?.toDoubleOrNull(),
                landlocked = ar["landlocked"] == "true",
                islandNation = ar["island_nation"] == "true",
                neighbourKeys = ar["neighbours"]?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty(),
                memorableFact = ar["memorable_fact"]?.takeIf { it.isNotEmpty() },
                memorableFactSource = ar["fact_source"]?.takeIf { it.isNotEmpty() },
                superlatives = superlatives,
                indicators = indicators,
            )

            val scoreState = runCatching { FactState.valueOf(sr["state"] ?: "UNKNOWN") }.getOrDefault(FactState.UNKNOWN)
            val score = DestinationScoreDto(
                version = sr["version"]?.ifEmpty { "v1.0" } ?: "v1.0",
                total = sr["total"]?.toDoubleOrNull(),
                rawTotal = sr["raw_total"]?.toDoubleOrNull(),
                signatureScore = sr["signature"]?.toDoubleOrNull(),
                bestDayScore = sr["best_day"]?.toDoubleOrNull(),
                depthScore = sr["depth"]?.toDoubleOrNull(),
                diversityScore = sr["diversity"]?.toDoubleOrNull(),
                singleIconFloorApplied = sr["single_icon_floor"] == "true",
                state = scoreState,
                signatureHighlightTitle = sr["signature_highlight"]?.takeIf { it.isNotEmpty() },
                recommendedDaysMin = sr["rec_days_min"]?.toIntOrNull(),
                recommendedDaysMax = sr["rec_days_max"]?.toIntOrNull(),
            )

            val seasons = seasonRows[key].orEmpty().mapNotNull { m ->
                val mo = m["month"]?.toIntOrNull() ?: return@mapNotNull null
                CountrySeasonMonthDto(
                    month = mo,
                    tempMinC = m["temp_min_c"]?.toDoubleOrNull(),
                    tempMaxC = m["temp_max_c"]?.toDoubleOrNull(),
                    precipitationMm = m["precip_mm"]?.toDoubleOrNull(),
                    daylightHours = m["daylight_h"]?.toDoubleOrNull(),
                    crowdLevel = m["crowd_level"]?.toIntOrNull(),
                    priceLevel = m["price_level"]?.toIntOrNull(),
                    recommended = m["recommended"] == "true",
                    caution = m["caution"] == "true",
                    highlightTag = m["highlight_tag"]?.takeIf { it.isNotEmpty() },
                )
            }

            map[key] = RawEntry(
                mapKey = key,
                iso2 = iso2,
                iso3 = iso3,
                headline = er["headline"]?.takeIf { it.isNotEmpty() },
                essentials = essentials,
                atlas = atlas,
                score = score,
                seasonality = seasons,
                centerLat = ar["center_lat"]?.toDoubleOrNull(),
                centerLon = ar["center_lon"]?.toDoubleOrNull(),
                annualVisitors = ar["annual_visitors"]?.toLongOrNull(),
                population = ar["population"]?.toLongOrNull(),
                safetyLevel = ar["safety_level"]?.toIntOrNull(),
            )
            if (iso3 != null) iso3Index.putIfAbsent(iso3.uppercase(), key)
            if (iso2 != null) iso2Index.putIfAbsent(iso2.uppercase(), key)
        }

        byMapKey = map
        byIso3 = iso3Index
        byIso2 = iso2Index
    }

    /** Resolves curated mapKey first, then ISO-3, then ISO-2. Never infers from emoji or name. */
    fun resolveKey(rawKey: String): String? {
        val norm = rawKey.trim().uppercase()
        if (norm in byMapKey) return norm
        byIso3[norm]?.let { return it }
        byIso2[norm]?.let { return it }
        return null
    }

    private fun toRow(key: String, r: AtlasRankResult, unit: String, source: String) = AtlasIndicatorRowDto(
        metricKey = key,
        value = r.value,
        unit = unit,
        worldRank = r.rank,
        worldReverseRank = r.reverseRank,
        worldTotalWithData = r.totalWithData,
        percentile = r.percentile,
        state = FactState.VERIFIED,
        sourceName = source,
    )

    private fun String.toBoolOrNull(): Boolean? = when (lowercase()) {
        "true" -> true
        "false" -> false
        else -> null
    }

    private fun readTsv(path: String): List<Map<String, String>> {
        val stream = javaClass.classLoader.getResourceAsStream(path)
            ?: error("Missing classpath dataset: $path")
        BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { reader ->
            val header = reader.readLine()?.split('\t') ?: return emptyList()
            val out = mutableListOf<Map<String, String>>()
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) continue
                val cols = line.split('\t')
                val row = HashMap<String, String>(header.size)
                for (i in header.indices) {
                    row[header[i]] = cols.getOrElse(i) { "" }
                }
                out += row
            }
            return out
        }
    }
}
