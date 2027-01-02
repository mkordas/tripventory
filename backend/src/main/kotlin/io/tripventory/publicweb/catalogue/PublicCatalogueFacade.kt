package io.tripventory.publicweb.catalogue

import io.tripventory.briefing.AirportBriefingCatalogueSource
import io.tripventory.geography.domain.ourAirportsEntityId
import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.resources.Utf8Properties
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.springframework.stereotype.Component
import kotlin.math.roundToInt

/**
 * Loads Tripventory's canonical static catalogue resources into an immutable, versioned
 * snapshot with zero DB round-trips per public HTTP request. Uses `Utf8Properties.parseStrict`
 * and reuses `FlightDistanceCalculator` for all distance calculations.
 */
@Component
class PublicCatalogueFacade(
    val mapGeometry: PublicWorldMapGeometry,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Derived strictly from actual canonical catalogue reviewedAt metadata (never clock/build date). */
    final val snapshotVersion: String

    final val continents: List<PublicContinent>
    final val countries: List<PublicCountry>
    final val countriesByKey: Map<String, PublicCountry>
    final val countriesBySlug: Map<String, PublicCountry>
    final val places: List<PublicPlace>
    final val placesBySlug: Map<String, PublicPlace>
    final val collections: List<PublicCollection>
    final val collectionsBySlug: Map<String, PublicCollection>
    final val airports: List<PublicAirport>
    final val airportsBySlug: Map<String, PublicAirport>
    final val airlines: List<PublicAirline>
    final val airlinesBySlug: Map<String, PublicAirline>
    final val aircraft: List<PublicAircraft>
    final val aircraftBySlug: Map<String, PublicAircraft>
    final val achievements: List<PublicAchievement>
    final val achievementsBySlug: Map<String, PublicAchievement>
    final val unescoTotalCount: Int

    private val isoReviewedAt: String?
    private val setsReviewedAt: String?
    private val countryAliasIndex: Map<String, String>

    init {
        isoReviewedAt = json.parseToJsonElement(readResource("/catalogue/iso-territories.json")).jsonObject["reviewedAt"]?.jsonPrimitive?.contentOrNull
        setsReviewedAt = json.parseToJsonElement(readResource("/catalogue/sets/manifest.json")).jsonObject["reviewedAt"]?.jsonPrimitive?.contentOrNull
        snapshotVersion = listOfNotNull(isoReviewedAt, setsReviewedAt).maxOrNull() ?: "undated"

        continents = listOf(
            PublicContinent("EU", "europe", "Europe", "Europa"),
            PublicContinent("AS", "asia", "Asia", "Azja"),
            PublicContinent("AF", "africa", "Africa", "Afryka"),
            PublicContinent("NA", "north-america", "North America", "Ameryka Północna"),
            PublicContinent("SA", "south-america", "South America", "Ameryka Południowa"),
            PublicContinent("OC", "oceania", "Oceania", "Oceania"),
            PublicContinent("AN", "antarctica", "Antarctica", "Antarktyda"),
        )
        val loadedCountries = loadCountries()
        countries = loadedCountries.sortedBy { it.nameEn }
        countriesByKey = countries.associateBy { it.mapKey }
        countriesBySlug = countries.associateBy { it.slug }
        countryAliasIndex = buildMap {
            countries.forEach { c ->
                put(c.mapKey.lowercase(), c.mapKey)
                c.isoAlpha2?.lowercase()?.let { put(it, c.mapKey) }
                c.isoAlpha3?.lowercase()?.let { put(it, c.mapKey) }
                put(PublicSlugger.foldSearch(c.nameEn), c.mapKey)
                put(PublicSlugger.foldSearch(c.namePl), c.mapKey)
            }
        }

        val (loadedCollections, placeToSets, unescoCount) = loadCollectionsAndSetMembership()
        unescoTotalCount = unescoCount
        places = loadPlaces(placeToSets)
        placesBySlug = places.associateBy { it.slug }
        collections = loadedCollections
        collectionsBySlug = collections.associateBy { it.slug }

        airports = loadAirports()
        airportsBySlug = airports.associateBy { it.slug }
        airlines = loadAirlines()
        airlinesBySlug = airlines.associateBy { it.slug }
        aircraft = loadAircraft()
        aircraftBySlug = aircraft.associateBy { it.slug }
        achievements = loadAchievements()
        achievementsBySlug = achievements.associateBy { it.slug }
    }

    fun resolveCountryToken(raw: String): String? {
        val folded = PublicSlugger.foldSearch(raw)
        return if (folded.isEmpty()) null else countryAliasIndex[folded]
    }

    fun continentBySlug(slug: String): PublicContinent? = continents.firstOrNull { it.slug == slug }

    fun countriesInDefinition(definition: CountryDefinition): List<PublicCountry> =
        countries.filter { it.inDefinition(definition) }

    fun countriesInContinent(continentCode: String): List<PublicCountry> =
        countries.filter { it.continentCode == continentCode }

    fun placesInCountry(mapKey: String): List<PublicPlace> =
        places.filter { mapKey in it.countryKeys }.sortedByDescending { it.score?.totalOutOf100 ?: -1.0 }

    fun nearbyPlaces(target: PublicPlace, maxBandKm: Int = 200): List<NearbyPlaceMatch> =
        nearbyToCoordinates(target.latitude, target.longitude, maxBandKm, excludeSlug = target.slug)

    fun nearbyToCoordinates(lat: Double, lon: Double, maxBandKm: Int = 200, excludeSlug: String? = null): List<NearbyPlaceMatch> {
        val origin = GeoCoordinate(lat, lon)
        val bands = listOf(25, 50, 100, 200)
        return places.asSequence()
            .filter { excludeSlug == null || it.slug != excludeSlug }
            .map { other ->
                val d = FlightDistanceCalculator.greatCircleKm(origin, GeoCoordinate(other.latitude, other.longitude))
                other to d
            }
            .filter { it.second <= maxBandKm }
            .sortedBy { it.second }
            .take(12)
            .map { (place, d) ->
                val band = bands.firstOrNull { d <= it } ?: maxBandKm
                NearbyPlaceMatch(place, (d * 10.0).roundToInt() / 10.0, band)
            }
            .toList()
    }

    fun greatCircleKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double =
        FlightDistanceCalculator.greatCircleKm(GeoCoordinate(lat1, lon1), GeoCoordinate(lat2, lon2))

    fun compareSets(setA: Set<String>, setB: Set<String>, definition: CountryDefinition): CompareResult {
        val valid = countriesInDefinition(definition).map { it.mapKey }.toSet()
        val a = setA.mapNotNull { resolveCountryToken(it) }.toSet().intersect(valid)
        val b = setB.mapNotNull { resolveCountryToken(it) }.toSet().intersect(valid)
        val inter = a.intersect(b).sorted()
        val onlyA = a.subtract(b).sorted()
        val onlyB = b.subtract(a).sorted()
        val union = a.union(b).sorted()
        return CompareResult(a.size, b.size, inter, onlyA, onlyB, union, valid.size)
    }

    /** Transparent, deterministic Travel DNA archetypes without fabricated percentiles. */
    fun evaluateTravelDna(selectedKeys: Set<String>): List<TravelDnaArchetype> =
        PublicCatalogueEngines.evaluateTravelDna(this, selectedKeys.mapNotNull { resolveCountryToken(it) }.toSet())

    fun whereNext(selectedKeys: Set<String>, excludeSlugs: Set<String>, offset: Int = 0): List<WhereNextSlot> =
        PublicCatalogueEngines.whereNext(this, selectedKeys.mapNotNull { resolveCountryToken(it) }.toSet(), excludeSlugs, offset.coerceAtLeast(0))

    fun generateQuiz(type: String, locale: PublicLocale, seed: Long, count: Int = 10): List<QuizQuestion> =
        PublicCatalogueEngines.generateQuiz(this, type, locale, seed, count.coerceIn(1, 20))

    fun search(query: String, locale: PublicLocale, limitPerGroup: Int = 6): List<PublicSearchResult> {
        val q = PublicSlugger.foldSearch(query)
        if (q.isEmpty()) return emptyList()
        val pfx = locale.pathPrefix
        val out = mutableListOf<PublicSearchResult>()
        countries.asSequence().filter {
            PublicSlugger.foldSearch(it.nameEn).contains(q) ||
                PublicSlugger.foldSearch(it.namePl).contains(q) ||
                it.isoAlpha2?.lowercase() == q ||
                it.isoAlpha3?.lowercase() == q ||
                it.mapKey.lowercase() == q
        }.take(limitPerGroup).forEach {
            out += PublicSearchResult("Countries", it.name(locale), "${it.flagEmoji()} ${it.isoAlpha3 ?: it.mapKey}", "$pfx/countries/${it.slug}")
        }
        places.asSequence().filter {
            PublicSlugger.foldSearch(it.nameEn).contains(q) ||
                PublicSlugger.foldSearch(it.namePl.orEmpty()).contains(q) ||
                it.slug.contains(q)
        }.take(limitPerGroup).forEach {
            val scoreStr = it.score?.let { s -> " · ${formatScore(s.totalOutOf100)}" }.orEmpty()
            out += PublicSearchResult("Places", it.name(locale), "${it.category}$scoreStr", "$pfx/places/${it.slug}")
        }
        collections.asSequence().filter {
            PublicSlugger.foldSearch(it.nameEn).contains(q) ||
                PublicSlugger.foldSearch(it.namePl).contains(q)
        }.take(limitPerGroup).forEach {
            out += PublicSearchResult("Collections", it.name(locale), "${it.memberCount} items", "$pfx/collections/${it.slug}")
        }
        airports.asSequence().filter {
            it.iata.lowercase().contains(q) ||
                PublicSlugger.foldSearch(it.name).contains(q)
        }.take(limitPerGroup).forEach {
            out += PublicSearchResult("Airports", it.iata, it.name, "$pfx/airports/${it.slug}")
        }
        airlines.asSequence().filter {
            PublicSlugger.foldSearch(it.name).contains(q) ||
                it.iata.lowercase() == q ||
                it.icao.lowercase() == q
        }.take(limitPerGroup).forEach {
            out += PublicSearchResult("Airlines", it.name, "${it.iata.ifBlank { it.icao }} · ${it.countryCode}", "$pfx/airlines/${it.slug}")
        }
        aircraft.asSequence().filter {
            PublicSlugger.foldSearch("${it.manufacturer} ${it.model} ${it.icao}").contains(q)
        }.take(limitPerGroup).forEach {
            out += PublicSearchResult("Aircraft", "${it.manufacturer} ${it.model}", it.icao, "$pfx/aircraft/${it.slug}")
        }
        return out
    }

    private fun formatScore(score: Double): String = "${(score * 10.0).roundToInt() / 10.0}/100"

    private fun readResource(path: String): String =
        javaClass.getResourceAsStream(path)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            ?: error("Missing catalogue resource: $path")

    private fun readProps(path: String): Map<String, String> =
        Utf8Properties.parseStrict(readResource(path))

    private fun readTsvRows(path: String): List<Map<String, String>> {
        val lines = readResource(path).lineSequence()
            .filter { it.isNotBlank() && !it.trimStart().startsWith("#") }
            .toList()
        if (lines.isEmpty()) return emptyList()
        val headers = lines.first().split('\t')
        return lines.drop(1).map { line ->
            val cols = line.split('\t')
            headers.mapIndexed { idx, h -> h.trim() to cols.getOrElse(idx) { "" }.trim() }.toMap()
        }
    }

    private fun loadCountries(): List<PublicCountry> {
        val cls = readProps("/catalogue/country-classifications.properties")
        val namesEn = readProps("/catalogue/territories-i18n/en.properties")
        val namesPl = readProps("/catalogue/territories-i18n/pl.properties")
        val popMap = readProps("/catalogue/country-population.properties")
        val arrivalsMap = readProps("/catalogue/tourist-arrivals.properties")
        val safetyMap = readProps("/catalogue/travel-safety.properties")
        val sovMap = readProps("/catalogue/territory-sovereigns.properties")

        val nonMembers = cls["un.non_member.iso2"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val observers = cls["un.observer.iso2"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val dependents = cls["dependent.iso2"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val disputed = cls["disputed.iso2"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

        val m49Root = json.parseToJsonElement(readResource("/catalogue/continents-m49.json")).jsonObject
        val continentByIso3 = HashMap<String, String>()
        m49Root["territories"]?.jsonArray?.forEach { el ->
            val o = el.jsonObject
            val iso3 = o["isoAlpha3"]?.jsonPrimitive?.contentOrNull ?: return@forEach
            val region = o["m49Region"]?.jsonPrimitive?.contentOrNull ?: ""
            val sub = o["m49Subregion"]?.jsonPrimitive?.contentOrNull ?: ""
            continentByIso3[iso3] = when (region) {
                "002" -> "AF"
                "142" -> "AS"
                "150" -> "EU"
                "009" -> "OC"
                "010" -> "AN"
                "019" -> if (sub == "005") "SA" else "NA"
                else -> error("Unknown M49 region '$region' for $iso3")
            }
        }

        val microRoot = json.parseToJsonElement(readResource("/catalogue/sets/microstates.json")).jsonObject
        val microIso3 = microRoot["entries"]?.jsonArray?.mapNotNull {
            it.jsonObject["iso3"]?.jsonPrimitive?.contentOrNull
        }?.toSet().orEmpty()

        val capitalsByIso3 = readTsvRows("/catalogue/sets/world-capitals.tsv")
            .associate { it["iso3"].orEmpty() to it["capital"].orEmpty() }

        val isoRoot = json.parseToJsonElement(readResource("/catalogue/iso-territories.json")).jsonObject
        val reviewed = isoRoot["reviewedAt"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val usedSlugs = HashSet<String>()
        fun uniqueSlug(base: String, key: String): String {
            val s = PublicSlugger.slugify(base)
            return if (usedSlugs.add(s)) s else "$s-${key.lowercase()}".also { usedSlugs.add(it) }
        }

        val list = mutableListOf<PublicCountry>()
        isoRoot["territories"]?.jsonArray?.forEach { el ->
            val o = el.jsonObject
            val alpha2 = o["isoAlpha2"]?.jsonPrimitive?.contentOrNull
            val alpha3 = o["isoAlpha3"]?.jsonPrimitive?.contentOrNull
            val mapKey = o["mapKey"]?.jsonPrimitive?.contentOrNull ?: alpha3 ?: return@forEach
            val lat = o["centerLatitude"]?.jsonPrimitive?.doubleOrNull ?: 0.0
            val lon = o["centerLongitude"]?.jsonPrimitive?.doubleOrNull ?: 0.0
            val nameEn = namesEn[mapKey] ?: namesEn[alpha3] ?: mapKey
            val namePl = namesPl[mapKey] ?: namesPl[alpha3] ?: nameEn
            val metricKey = alpha2 ?: mapKey
            val contCode = requireNotNull(continentByIso3[alpha3]) {
                "Missing M49 continent mapping for ISO territory $alpha3 ($mapKey)"
            }
            list += PublicCountry(
                mapKey = mapKey,
                isoAlpha2 = alpha2,
                isoAlpha3 = alpha3,
                slug = uniqueSlug(nameEn, mapKey),
                nameEn = nameEn,
                namePl = namePl,
                continentCode = contCode,
                latitude = lat,
                longitude = lon,
                isUnMember = alpha2 != null && alpha2 !in nonMembers,
                isUnObserver = alpha2 != null && alpha2 in observers,
                isIso = true,
                isDependent = alpha2 != null && alpha2 in dependents,
                isDisputed = alpha2 != null && alpha2 in disputed,
                isMicrostate = alpha3 != null && alpha3 in microIso3,
                capitalEn = capitalsByIso3[alpha3]?.takeIf { it.isNotBlank() },
                population = popMap[metricKey]?.toLongOrNull(),
                touristArrivals = arrivalsMap[metricKey]?.toLongOrNull(),
                safetyTier = safetyMap[metricKey]?.toIntOrNull(),
                sovereignCode = sovMap[metricKey],
                lastReviewed = reviewed,
            )
        }

        val existingKeys = list.map { it.mapKey }.toSet()
        mapGeometry.payload.paths.keys.filter { it !in existingKeys }.sorted().forEach { key ->
            val nameEn = namesEn[key] ?: key.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
            val namePl = namesPl[key] ?: nameEn
            val cont = when (key) {
                "SOMALILAND", "ASCENSION_ISLAND", "SAINT_HELENA_ISLAND", "TRISTAN_DA_CUNHA" -> "AF"
                "BONAIRE", "SINT_EUSTATIUS", "SABA" -> "NA"
                "NORTHERN_CYPRUS", "ABKHAZIA", "SOUTH_OSSETIA" -> "AS"
                else -> "EU"
            }
            list += PublicCountry(
                mapKey = key,
                isoAlpha2 = if (key == "KOSOVO") "XK" else null,
                isoAlpha3 = null,
                slug = uniqueSlug(nameEn, key),
                nameEn = nameEn,
                namePl = namePl,
                continentCode = cont,
                latitude = 0.0,
                longitude = 0.0,
                isUnMember = false,
                isUnObserver = false,
                isIso = false,
                isDependent = false,
                isDisputed = key in setOf("KOSOVO", "NORTHERN_CYPRUS", "SOMALILAND", "ABKHAZIA", "SOUTH_OSSETIA", "TRANSNISTRIA"),
                isMicrostate = key in setOf("ALDERNEY", "SARK", "SABA", "SINT_EUSTATIUS"),
                capitalEn = null,
                population = popMap[key]?.toLongOrNull(),
                touristArrivals = arrivalsMap[key]?.toLongOrNull(),
                safetyTier = safetyMap[key]?.toIntOrNull(),
                sovereignCode = sovMap[key],
                lastReviewed = reviewed,
            )
        }
        return list
    }

    private fun loadCollectionsAndSetMembership(): Triple<List<PublicCollection>, Map<String, MutableList<String>>, Int> {
        val setsI18nEn = readProps("/catalogue/sets-i18n/en.properties")
        val setsI18nPl = readProps("/catalogue/sets-i18n/pl.properties")
        val manifest = json.parseToJsonElement(readResource("/catalogue/sets/manifest.json")).jsonObject
        val reviewed = manifest["reviewedAt"]?.jsonPrimitive?.contentOrNull ?: snapshotVersion
        val placeToSets = HashMap<String, MutableList<String>>()
        val cols = mutableListOf<PublicCollection>()
        manifest["sets"]?.jsonArray?.forEach { el ->
            val o = el.jsonObject
            val code = o["code"]?.jsonPrimitive?.contentOrNull ?: return@forEach
            val file = o["file"]?.jsonPrimitive?.contentOrNull ?: return@forEach
            val rows = readTsvRows("/catalogue/$file")
            val memberSlugs = rows.mapNotNull { it["slug"]?.takeIf(String::isNotBlank) }
            memberSlugs.forEach { slug -> placeToSets.getOrPut(slug) { mutableListOf() }.add(code) }
            cols += PublicCollection(
                code = code,
                slug = PublicSlugger.slugify(code.replace('_', '-')),
                nameEn = setsI18nEn["set.$code.name"] ?: code,
                namePl = setsI18nPl["set.$code.name"] ?: setsI18nEn["set.$code.name"] ?: code,
                descriptionEn = setsI18nEn["set.$code.description"].orEmpty(),
                descriptionPl = setsI18nPl["set.$code.description"] ?: setsI18nEn["set.$code.description"].orEmpty(),
                memberCount = rows.size,
                sampleMemberSlugs = memberSlugs.take(24),
                sourceNote = "Tripventory curated canonical set ($file)",
                lastReviewed = reviewed,
            )
        }
        val unescoRows = readTsvRows("/catalogue/sets/unesco-sites.tsv")
        cols += PublicCollection(
            code = "WORLD_UNESCO",
            slug = "unesco-world-heritage",
            nameEn = setsI18nEn["set.WORLD_UNESCO.name"] ?: "UNESCO World Heritage",
            namePl = setsI18nPl["set.WORLD_UNESCO.name"] ?: "Lista Światowego Dziedzictwa UNESCO",
            descriptionEn = setsI18nEn["set.WORLD_UNESCO.description"] ?: "Official UNESCO World Heritage properties tracked by external ref ID.",
            descriptionPl = setsI18nPl["set.WORLD_UNESCO.description"] ?: "Obiekty Światowego Dziedzictwa UNESCO śledzone po zewnętrznym ID.",
            memberCount = unescoRows.size,
            sampleMemberSlugs = emptyList(),
            sourceNote = "UNESCO World Heritage Centre · UNESCO DataHub whc001 · Unesco.cc · CC BY-SA 4.0 · Wikidata CC0",
            lastReviewed = reviewed,
        )
        val capitals = readTsvRows("/catalogue/sets/world-capitals.tsv")
        cols += PublicCollection(
            code = "WORLD_CAPITALS",
            slug = "world-capitals",
            nameEn = setsI18nEn["set.WORLD_CAPITALS.name"] ?: "World Capitals",
            namePl = setsI18nPl["set.WORLD_CAPITALS.name"] ?: "Stolice świata",
            descriptionEn = "195 national capitals covering UN member states plus Holy See and State of Palestine.",
            descriptionPl = "195 stolic państwowych obejmujących członków ONZ oraz Watykan i Palestynę.",
            memberCount = capitals.size,
            sampleMemberSlugs = emptyList(),
            sourceNote = "Tripventory World Capitals set (TV-231)",
            lastReviewed = reviewed,
        )
        val topCities = readTsvRows("/catalogue/sets/top-cities.tsv")
        cols += PublicCollection(
            code = "TOP_CITIES_250",
            slug = "top-cities-250",
            nameEn = setsI18nEn["set.TOP_CITIES_250.name"] ?: "World Top Cities 250",
            namePl = setsI18nPl["set.TOP_CITIES_250.name"] ?: "250 najważniejszych miast świata",
            descriptionEn = "Curated destination cities selected for cultural, architectural and scenic value.",
            descriptionPl = "Kuratorski zbiór 250 miast wybranych ze względu na kulturę, architekturę i krajobraz.",
            memberCount = topCities.size,
            sampleMemberSlugs = emptyList(),
            sourceNote = "Tripventory Top Cities 250 (OD-11)",
            lastReviewed = reviewed,
        )
        return Triple(cols, placeToSets, unescoRows.size)
    }

    private fun loadPlaces(placeToSets: Map<String, List<String>>): List<PublicPlace> {
        val scoreMap = HashMap<String, PublicPlaceScore>()
        readTsvRows("/catalogue/approved-sight-score-seeds.tsv").forEach { row ->
            val key = row["place_key"].orEmpty()
            val wow = row["wow"]?.toIntOrNull() ?: return@forEach
            val uniq = row["uniqueness"]?.toIntOrNull() ?: return@forEach
            val sig = row["significance"]?.toIntOrNull() ?: return@forEach
            val atm = row["atmosphere"]?.toIntOrNull() ?: return@forEach
            val exp = row["experience"]?.toIntOrNull() ?: return@forEach
            scoreMap[key] = PublicPlaceScore(wow, uniq, sig, atm, exp, row["rationale"].orEmpty(), row["source"].orEmpty())
        }
        val setsEn = readProps("/catalogue/sets-i18n/en.properties")
        val setsPl = readProps("/catalogue/sets-i18n/pl.properties")
        val standEn = readProps("/catalogue/standalone-sights-i18n/en.properties")
        val standPl = readProps("/catalogue/standalone-sights-i18n/pl.properties")

        val bySlug = LinkedHashMap<String, PublicPlace>()
        val setFiles = listOf(
            "WORLD_ICONS_250" to "/catalogue/sets/world-icons-250.tsv",
            "WORLD_ISLANDS" to "/catalogue/sets/islands.tsv",
            "WORLD_NATIONAL_PARKS" to "/catalogue/sets/national-parks.tsv",
            "WORLD_PEAKS_VOLCANOES" to "/catalogue/sets/peaks-volcanoes.tsv",
            "WORLD_WATERFALLS_CAVES_DESERTS" to "/catalogue/sets/waterfalls-caves-deserts.tsv",
        )
        for ((setCode, path) in setFiles) {
            readTsvRows(path).forEach { row ->
                val rawSlug = row["slug"].orEmpty().ifBlank { return@forEach }
                if (bySlug.containsKey(rawSlug)) return@forEach
                val lat = row["latitude"]?.toDoubleOrNull() ?: return@forEach
                val lon = row["longitude"]?.toDoubleOrNull() ?: return@forEach
                val nameEn = setsEn["$rawSlug.name"] ?: setsEn["sight.$rawSlug.name"] ?: rawSlug.replace('-', ' ').replaceFirstChar { it.uppercase() }
                val namePl = setsPl["$rawSlug.name"] ?: setsPl["sight.$rawSlug.name"]
                val descEn = setsEn["$rawSlug.description"] ?: setsEn["sight.$rawSlug.description"]
                val descPl = setsPl["$rawSlug.description"] ?: setsPl["sight.$rawSlug.description"]
                val key = "sight:$rawSlug"
                bySlug[rawSlug] = PublicPlace(
                    key = key,
                    slug = rawSlug,
                    nameEn = nameEn,
                    namePl = namePl,
                    descriptionEn = descEn,
                    descriptionPl = descPl,
                    category = row["category"].orEmpty().ifBlank { "LANDMARK" },
                    countryKeys = row["countries"].orEmpty().split('|').filter { it.isNotBlank() },
                    latitude = lat,
                    longitude = lon,
                    elevationMeters = row["elevation_m"]?.toIntOrNull(),
                    rankInSet = row["rank"]?.toIntOrNull(),
                    setCodes = placeToSets[rawSlug] ?: listOf(setCode),
                    score = scoreMap[key],
                    lastReviewed = setsReviewedAt,
                )
            }
        }
        readTsvRows("/catalogue/standalone-sights.tsv").forEach { row ->
            val rawSlug = row["slug"].orEmpty().ifBlank { return@forEach }
            if (bySlug.containsKey(rawSlug)) return@forEach
            val lat = row["latitude"]?.toDoubleOrNull() ?: return@forEach
            val lon = row["longitude"]?.toDoubleOrNull() ?: return@forEach
            val key = "sight:$rawSlug"
            bySlug[rawSlug] = PublicPlace(
                key = key,
                slug = rawSlug,
                nameEn = standEn["$rawSlug.name"] ?: rawSlug.replace('-', ' ').replaceFirstChar { it.uppercase() },
                namePl = standPl["$rawSlug.name"],
                descriptionEn = standEn["$rawSlug.description"],
                descriptionPl = standPl["$rawSlug.description"],
                category = row["category"].orEmpty().ifBlank { "LANDMARK" },
                countryKeys = row["countries"].orEmpty().split('|').filter { it.isNotBlank() },
                latitude = lat,
                longitude = lon,
                elevationMeters = row["elevation_m"]?.toIntOrNull(),
                rankInSet = row["rank"]?.toIntOrNull(),
                setCodes = emptyList(),
                score = scoreMap[key],
                lastReviewed = null,
            )
        }
        return bySlug.values.sortedWith(
            compareByDescending<PublicPlace> { it.score?.totalOutOf100 ?: -1.0 }
                .thenBy { it.rankInSet ?: Int.MAX_VALUE }
                .thenBy { it.nameEn }
        )
    }

    private fun loadAirports(): List<PublicAirport> {
        val factsByIata = HashMap<String, MutableList<Pair<String, String>>>()
        val verifiedDateByIata = HashMap<String, String>()
        listOf(
            "/catalogue/airport-knowledge/top-001-050.tsv",
            "/catalogue/airport-knowledge/top-051-100.tsv",
            "/catalogue/airport-knowledge/top-101-200.tsv",
        ).forEach { path ->
            runCatching { readTsvRows(path) }.getOrNull()?.forEach { row ->
                val iata = row["iata"].orEmpty()
                val fact = row["fact"].orEmpty()
                val value = row["value"].orEmpty()
                val verifiedOn = row["verified_on"].orEmpty()
                if (iata.isNotBlank() && fact.isNotBlank()) {
                    factsByIata.getOrPut(iata) { mutableListOf() }.add(fact to value)
                    if (verifiedOn.isNotBlank()) {
                        val prev = verifiedDateByIata[iata]
                        if (prev == null || verifiedOn > prev) verifiedDateByIata[iata] = verifiedOn
                    }
                }
            }
        }

        // Canonical verified airport names, ICAO codes, countries, and coordinates from public-domain OurAirports pin.
        data class CanonicalMeta(val name: String, val icao: String?, val countryKey: String?, val lat: Double?, val lon: Double?, val sourceIdent: String? = null)
        val metaByIata = HashMap<String, CanonicalMeta>()
        val coordsByIata = HashMap<String, Pair<Double, Double>>()
        readResource("/catalogue/local-demo/demo-airport-coordinates.tsv").lineSequence()
            .filter { it.isNotBlank() && !it.trimStart().startsWith("#") }
            .forEach { line ->
                val c = line.split('\t')
                if (c.size >= 3) {
                    val lat = c[1].toDoubleOrNull()
                    val lon = c[2].toDoubleOrNull()
                    if (lat != null && lon != null) coordsByIata[c[0].trim().uppercase()] = lat to lon
                }
            }
        readResource("/catalogue/local-demo/demo-places.tsv").lineSequence()
            .filter { it.isNotBlank() && !it.trimStart().startsWith("#") }
            .forEach { line ->
                val c = line.split('\t')
                if (c.size >= 7) {
                    val iso2 = c[1].trim().uppercase()
                    val lat = c[2].toDoubleOrNull()
                    val lon = c[3].toDoubleOrNull()
                    val iata = c[4].trim().uppercase()
                    val icao = c[5].trim().uppercase().takeIf { it.isNotBlank() }
                    val name = c[6].trim()
                    val countryKey = countries.firstOrNull { it.isoAlpha2 == iso2 }?.mapKey
                    if (iata.length in 3..4 && name.isNotBlank()) {
                        metaByIata[iata] = CanonicalMeta(name, icao, countryKey, lat, lon)
                    }
                }
            }
        // Layer verified OurAirports directory (all scored airports plus explicitly pinned briefing airports).
        val directoryByIata = HashMap<String, CanonicalMeta>()
        readTsvRows("/public-web/airport-directory.tsv").forEach { row ->
            val iata = row["iata"].orEmpty().trim().uppercase()
            val icao = row["icao"].orEmpty().trim().uppercase().takeIf { it.isNotBlank() }
            val name = row["name"].orEmpty().trim()
            val iso2 = row["country_iso2"].orEmpty().trim().uppercase()
            val lat = row["latitude"]?.toDoubleOrNull()
            val lon = row["longitude"]?.toDoubleOrNull()
            val countryKey = countries.firstOrNull { it.isoAlpha2 == iso2 }?.mapKey
            if (iata.length in 3..4 && name.isNotBlank()) {
                val sourceIdent = row["source_ident"].orEmpty().trim().uppercase().takeIf { it.isNotBlank() }
                val meta = CanonicalMeta(name, icao, countryKey, lat, lon, sourceIdent)
                directoryByIata[iata] = meta
                metaByIata[iata] = meta
                if (lat != null && lon != null) coordsByIata[iata] = lat to lon
            }
        }

        val lineageByIata = HashMap<String, MutableList<AirportCodeLineage>>()
        val activeNameByIata = HashMap<String, Pair<String, String?>>()
        readTsvRows("/catalogue/airport-historical-codes.tsv").forEach { row ->
            val iata = row["iata"].orEmpty().trim().uppercase()
            val ident = row["ident"].orEmpty().trim().uppercase()
            val name = row["name"].orEmpty().trim()
            val lifecycle = row["lifecycle"].orEmpty().trim().uppercase()
            if (iata.isNotBlank() && name.isNotBlank()) {
                lineageByIata.getOrPut(iata) { mutableListOf() }.add(
                    AirportCodeLineage(ident, name, lifecycle, row["valid_from"].orEmpty(), row["valid_to"].orEmpty())
                )
                if (lifecycle == "ACTIVE") activeNameByIata[iata] = name to ident.takeIf { it != "-" }
            }
        }

        val approachByIcao = readTsvRows("/catalogue/airport-special-approaches.tsv")
            .associate { it["ident"].orEmpty().trim().uppercase() to it["code"].orEmpty().trim() }

        val bySlug = LinkedHashMap<String, PublicAirport>()
        readTsvRows("/catalogue/approved-airport-score-seeds.tsv").forEach { row ->
            val code = row["place_key"].orEmpty().removePrefix("airport:").trim().uppercase()
            if (code.length !in 3..4) return@forEach
            val wow = row["wow"]?.toIntOrNull() ?: return@forEach
            val uniq = row["uniqueness"]?.toIntOrNull() ?: return@forEach
            val sig = row["significance"]?.toIntOrNull() ?: return@forEach
            val atm = row["atmosphere"]?.toIntOrNull() ?: return@forEach
            val exp = row["experience"]?.toIntOrNull() ?: return@forEach
            val rationale = row["rationale"].orEmpty()
            val meta = metaByIata[code]
            val active = activeNameByIata[code]
            val verifiedName = active?.first ?: meta?.name
            val icao = active?.second ?: meta?.icao
            val coords = coordsByIata[code] ?: meta?.let { if (it.lat != null && it.lon != null) it.lat to it.lon else null }
            bySlug[code.lowercase()] = PublicAirport(
                iata = code,
                icao = icao,
                slug = code.lowercase(),
                name = verifiedName ?: "Airport $code",
                nameIsVerified = verifiedName != null,
                briefingSourceIdent = meta?.sourceIdent?.takeIf { active == null },
                countryKey = meta?.countryKey,
                latitude = coords?.first,
                longitude = coords?.second,
                lifecycle = "ACTIVE",
                specialApproach = icao?.let { approachByIcao[it] },
                historicalLineage = lineageByIata[code].orEmpty(),
                score = PublicPlaceScore(wow, uniq, sig, atm, exp, rationale, row["source"].orEmpty()),
                facts = factsByIata[code].orEmpty().take(8),
                sourceUrl = row["source"]?.takeIf { it.isNotBlank() },
                lastReviewed = verifiedDateByIata[code],
            )
        }

        // A verified physical airport with an actual packaged briefing must not disappear
        // solely because the owner has not rated it yet. Require independently pinned
        // directory metadata (never local-demo coordinates) and matching canonical identity.
        val briefingSource = AirportBriefingCatalogueSource()
        directoryByIata.forEach { (code, meta) ->
            val slug = code.lowercase()
            if (slug in bySlug) return@forEach
            val icao = meta.icao?.takeIf { it.matches(Regex("[A-Z0-9]{4}")) } ?: return@forEach
            val ident = (meta.sourceIdent ?: icao).takeIf { it.matches(Regex("[A-Z0-9]{4}")) } ?: return@forEach
            val lineage = lineageByIata[code].orEmpty()
            if (lineage.isNotEmpty() && lineage.filter { it.lifecycle == "ACTIVE" }.singleOrNull()?.ident != ident) return@forEach
            val briefing = briefingSource.briefingFor(code, ourAirportsEntityId(ident)) ?: return@forEach
            if (briefing.iata != code || briefing.claims.isEmpty()) return@forEach
            bySlug[slug] = PublicAirport(
                iata = code, icao = icao, slug = slug, name = meta.name,
                briefingSourceIdent = meta.sourceIdent,
                nameIsVerified = true, countryKey = meta.countryKey,
                latitude = meta.lat, longitude = meta.lon,
                specialApproach = approachByIcao[icao], historicalLineage = lineage,
                score = null, facts = factsByIata[code].orEmpty().take(8),
                sourceUrl = null, lastReviewed = verifiedDateByIata[code],
            )
        }

        // Also expose permanently closed vaulted commercial icons by ICAO slug (non-IATA case, R9).
        readTsvRows("/catalogue/airport-historic-vault.tsv").forEach { row ->
            val ident = row["ident"].orEmpty().trim().uppercase()
            val name = row["name"].orEmpty().trim()
            if (ident.isBlank() || name.isBlank()) return@forEach
            val slug = ident.lowercase()
            if (!bySlug.containsKey(slug)) {
                bySlug[slug] = PublicAirport(
                    iata = ident,
                    icao = ident,
                    slug = slug,
                    name = name,
                    nameIsVerified = true,
                    lifecycle = "CLOSED",
                    vaultedTier = row["tier"].orEmpty().takeIf { it.isNotBlank() },
                    specialApproach = approachByIcao[ident],
                    score = null,
                    facts = listOf("CLOSED_ON" to row["closed_on"].orEmpty()).filter { it.second.isNotBlank() },
                    sourceUrl = row["source"]?.takeIf { it.isNotBlank() },
                    lastReviewed = null,
                )
            }
        }
        return bySlug.values.sortedWith(
            compareByDescending<PublicAirport> { it.score?.totalOutOf100 ?: -1.0 }.thenBy { it.iata }
        )
    }

    private fun loadAirlines(): List<PublicAirline> {
        val seen = HashSet<String>()
        return readTsvRows("/catalogue/airlines.tsv").mapNotNull { row ->
            val icao = row["icao"].orEmpty().ifBlank { return@mapNotNull null }
            val name = row["name"].orEmpty().ifBlank { return@mapNotNull null }
            val baseSlug = PublicSlugger.slugify("$name-$icao")
            val slug = if (seen.add(baseSlug)) baseSlug else "$baseSlug-${row["active_from"].orEmpty()}".also { seen.add(it) }
            PublicAirline(
                icao = icao,
                iata = row["iata"].orEmpty(),
                slug = slug,
                name = name,
                countryCode = row["country"].orEmpty(),
                activeFrom = row["active_from"].orEmpty(),
                activeTo = row["active_to"].orEmpty(),
                source = row["source"].orEmpty(),
            )
        }.sortedBy { it.name }
    }

    private fun loadAircraft(): List<PublicAircraft> {
        val seen = HashSet<String>()
        return readTsvRows("/catalogue/aircraft-types.tsv").mapNotNull { row ->
            val icao = row.entries.firstOrNull()?.value.orEmpty()
            val values = row.values.toList()
            if (values.size < 6 || icao.isBlank()) return@mapNotNull null
            val manufacturer = values.getOrElse(1) { "" }
            val family = values.getOrElse(2) { "" }
            val model = values.getOrElse(3) { "" }
            val propulsion = values.getOrElse(4) { "" }
            val produced = values.getOrElse(5) { "" }.toIntOrNull()
            val status = values.getOrElse(6) { "" }
            val source = values.getOrElse(8) { "" }
            val slug = PublicSlugger.slugify("$icao-$manufacturer-$model")
            if (!seen.add(slug)) return@mapNotNull null
            PublicAircraft(
                icao = icao,
                slug = slug,
                manufacturer = manufacturer,
                family = family,
                model = model,
                propulsion = propulsion,
                approxProduced = produced,
                status = status,
                source = source,
            )
        }.sortedWith(compareBy({ it.manufacturer }, { it.model }))
    }

    private fun loadAchievements(): List<PublicAchievement> {
        val en = readProps("/catalogue/achievements-i18n/en.properties")
        val pl = readProps("/catalogue/achievements-i18n/pl.properties")
        val root = json.parseToJsonElement(readResource("/catalogue/achievements.json")).jsonObject
        val out = mutableListOf<PublicAchievement>()
        val families = root["families"] as? JsonArray ?: return out
        families.forEach { el ->
            val o = el as? JsonObject ?: return@forEach
            val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return@forEach
            val titleEn = en["achievement.family.$id.title"] ?: id.replace('_', ' ').replaceFirstChar { it.uppercase() }
            val titlePl = pl["achievement.family.$id.title"] ?: titleEn
            val thresholds = (o["thresholds"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull?.toIntOrNull() }.orEmpty()
            out += PublicAchievement(
                id = id,
                slug = PublicSlugger.slugify(id.replace('_', '-')),
                titleEn = titleEn,
                titlePl = titlePl,
                kind = o["kind"]?.jsonPrimitive?.contentOrNull ?: "LADDER",
                setId = o["setId"]?.jsonPrimitive?.contentOrNull,
                thresholds = thresholds,
            )
        }
        return out.sortedBy { it.titleEn }
    }
}
