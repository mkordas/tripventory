package io.tripventory.geography.application

import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.json.JsonMapper
import io.tripventory.sets.application.WorldSetCatalogLoader
import io.tripventory.shared.domain.footprint.GeoType
import io.tripventory.shared.domain.footprint.RegionalPresenceCriterion
import io.tripventory.shared.domain.footprint.RegionalPresenceTarget
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.JdbcTemplate
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.util.UUID

internal enum class RegionalLegalStatus {
    OFFICIAL_REGION,
    RECOGNIZED_TRADITIONAL,
    PREDOMINANT_CENSUS,
    TRADITIONAL_CULTURAL_AREA,
}

internal enum class RegionalAllowlistStatus {
    REVIEWED_UNPUBLISHED,
    WITHHELD,
}

/**
 * Review-only loader and validator for TV-603 Regional Voices expansion editions.
 * No Spring bean or runtime publication: TV-604 consumes allowlist.tsv after TV-602 passes.
 */
internal object RegionalExpansionCatalogue {
    private val locales = WorldSetCatalogLoader.SUPPORTED_LOCALES
    // Frozen criterion identities for the actual reviewed/staged first edition.
    // Updating these requires an explicit reviewed catalogue edition, not a row deletion.
    private val firstEditionCriteria = mapOf(
        "catalan-quartet" to listOf("catalonia", "andorra", "valencia", "balearics"),
        "celtic-six" to listOf("irish-gaeltacht", "scottish-gaelic", "wales-welsh", "isle-of-man", "brittany", "cornwall"),
        "french-footsteps" to listOf("quebec", "new-brunswick", "wallonia", "brussels", "romandy", "aosta-valley"),
        "cantonese-arc" to listOf("hong-kong", "macau", "guangdong"),
        "tamil-triangle" to listOf("tamil-nadu-puducherry", "sri-lanka-tamil", "singapore"),
        "papiamento-trio" to listOf("aruba", "curacao", "bonaire"),
        "german-trails" to listOf("south-tyrol", "german-switzerland", "german-speaking-belgium"),
    )
    private val candidateCodes = setOf(
        "catalan-quartet",
        "celtic-six",
        "french-footsteps",
        "cantonese-arc",
        "tamil-triangle",
        "papiamento-trio",
        "german-trails",
        "low-countries-caribbean-voices",
        "basque-trails",
        "galician-roots",
        "occitan-arc",
        "italian-echoes",
        "dutch-and-frisian",
        "sami-north",
        "nordic-island-voices",
        "mandarin-trails",
        "bengali-trails",
        "punjabi-trails",
        "himalayan-voices",
        "kurdish-arc",
        "amazigh-trails",
        "andean-voices",
        "mayan-voices",
        "pacific-voices",
        "creole-crossroads",
        "borderland-voices",
        "african-language-trails",
    )
    // Only whole-unit criteria can accept independent fixed-ISO evidence.
    private val wholeTerritoryCriteria = mapOf(
        ("cantonese-arc" to "hong-kong") to "HK",
        ("cantonese-arc" to "macau") to "MO",
        ("tamil-triangle" to "singapore") to "SG",
        ("papiamento-trio" to "aruba") to "AW",
        ("papiamento-trio" to "curacao") to "CW",
        ("celtic-six" to "isle-of-man") to "IM",
    )
    private val jsonMapper = JsonMapper.builder()
        .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
        .build()

    internal data class AllowlistRow(
        val code: String,
        val edition: String?,
        val status: RegionalAllowlistStatus,
        val denominator: Int,
        val criteria: List<String>,
        val emblem: String?,
        val published: Boolean,
        val notes: String,
    )

    internal data class ReviewRow(
        val code: String,
        val edition: String,
        val criterion: String,
        val legalStatus: RegionalLegalStatus,
        val keys: List<String>,
        val boundary: String,
        val reviewedOn: LocalDate,
    )

    internal data class TargetRow(
        val code: String,
        val criterion: String,
        val type: GeoType,
        val key: String,
        val expectedId: UUID?,
        val countryAlpha2: String,
        val countryAlpha3: String,
        val iata: String,
        val latitude: String,
        val longitude: String,
        val source: String,
    )

    /** Fixed editorial scope; a source candidate is not a reviewed boundary. */
    internal data class CriterionScope(
        val code: String,
        val criterion: String,
        val languageTag: String,
        val jurisdictionIso3: String,
        val region: String,
        val boundaryVersion: String,
        val boundaryReviewed: Boolean,
        val evidence: String,
    )

    internal data class WithheldRow(
        val code: String,
        val criterion: String?,
        val reasonCode: String,
        val detail: String,
        val source: String,
    )

    internal data class DescriptionRow(
        val code: String,
        val en: String,
        val pl: String,
    )

    internal data class LoadedManifest(
        val allowlist: List<AllowlistRow>,
        val reviews: List<ReviewRow>,
        val targets: List<TargetRow>,
        val labels: Map<String, Map<String, String>>,
        val withheld: List<WithheldRow>,
        val descriptions: Map<String, DescriptionRow>,
        val scopes: List<CriterionScope>,
    )

    fun resource(name: String): List<String> =
        ClassPathResource("catalogue/regional/$name.tsv").inputStream.bufferedReader(Charsets.UTF_8).use { it.readLines() }

    private fun isoTerritories(): Map<String, String> {
        val text = ClassPathResource("catalogue/iso-territories.json")
            .inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val root = jsonMapper.readTree(text)
        val result = mutableMapOf<String, String>()
        val territories = root.path("territories")
        require(territories.isArray) { "Missing territories array in iso-territories.json" }
        for (i in 0 until territories.size()) {
            val node = territories.get(i)
            val a2 = node.path("isoAlpha2").asText().trim()
            val a3 = node.path("isoAlpha3").asText().trim()
            require(a2.length == 2 && a3.length == 3) { "Invalid ISO territory entry" }
            require(result.put(a2, a3) == null) { "Duplicate ISO alpha-2 $a2" }
        }
        return result
    }

    internal fun load(
        allowlistRows: List<String> = resource("allowlist"),
        reviewRows: List<String> = resource("expansion-review"),
        targetRows: List<String> = resource("expansion-targets"),
        labelRows: List<String> = resource("expansion-labels"),
        withheldRows: List<String> = resource("withheld"),
        descriptionRows: List<String> = resource("descriptions-en-pl"),
        scopeRows: List<String> = resource("criterion-scope"),
    ): LoadedManifest {
        val allowlist = parseAllowlist(allowlistRows)
        val allowlistByCode = allowlist.associateBy { it.code }
        require(allowlistByCode.size == allowlist.size) { "Duplicate edition code in allowlist" }
        require(allowlistByCode.keys == candidateCodes) { "Candidate series must not silently disappear" }
        for ((code, criteria) in firstEditionCriteria) {
            require(allowlistByCode.getValue(code).criteria == criteria) { "Frozen criterion set changed for $code" }
        }
        val pilot = requireNotNull(allowlistByCode["catalan-quartet"]) { "Missing catalan-quartet in allowlist" }
        require(pilot.edition == CatalanQuartet.EDITION && pilot.denominator == 4 && !pilot.published) {
            "Unexpected catalan-quartet allowlist entry"
        }

        val labels = parseLabels(labelRows)
        val reviews = parseReviews(reviewRows)
        val targets = parseTargets(targetRows)
        val withheld = parseWithheld(withheldRows)
        val descriptions = parseDescriptions(descriptionRows)
        val scopes = parseScopes(scopeRows)
        val scopesByCriterion = scopes.associateBy { it.code to it.criterion }
        require(scopesByCriterion.size == scopes.size && scopesByCriterion.keys == reviews.map { it.code to it.criterion }.toSet()) {
            "Each staged criterion needs exactly one fixed language/boundary scope"
        }

        val iso = isoTerritories()
        val world = WorldSetCatalogLoader().load()

        // Every reviewed edition (including TV-600 pilot) must have EN + PL staged descriptions.
        for (row in allowlist.filter { it.status == RegionalAllowlistStatus.REVIEWED_UNPUBLISHED ||
            (it.code in firstEditionCriteria && it.code != "german-trails") }) {
            require(row.code in descriptions) { "Missing EN/PL description for reviewed edition ${row.code}" }
            require(row.emblem != null && row.emblem == row.code) { "Missing or mismatched emblem for ${row.code}" }
        }
        // Every withheld edition must have at least one withheld.tsv entry explaining why.
        val withheldCodes = withheld.map { it.code }.toSet()
        for (row in allowlist.filter { it.status == RegionalAllowlistStatus.WITHHELD }) {
            require(row.code in withheldCodes) { "Withheld edition ${row.code} missing rationale in withheld.tsv" }
        }

        // Validate expansion reviews and targets (catalan-quartet remains in TV-600 files).
        val reviewsByCode = reviews.groupBy { it.code }
        val targetsByCodeAndCrit = targets.groupBy { it.code to it.criterion }
        for (row in allowlist.filter { it.status == RegionalAllowlistStatus.REVIEWED_UNPUBLISHED && it.code != "catalan-quartet" }) {
            require(reviewsByCode[row.code].orEmpty().map { it.criterion } == row.criteria) {
                "Reviewed edition ${row.code} has missing or reordered criteria"
            }
        }

        for ((code, codeReviews) in reviewsByCode) {
            val allow = requireNotNull(allowlistByCode[code]) { "Unknown edition $code in expansion-review" }
            require(code != "catalan-quartet") { "catalan-quartet belongs in TV-600 review.tsv" }
            require(codeReviews.map { it.criterion }.distinct().size == codeReviews.size) {
                "Duplicate criterion in $code"
            }
            require(codeReviews.all { it.edition == allow.edition }) { "Edition mismatch in $code" }
            require(code in labels) { "Missing label row for edition $code" }
            if (allow.status == RegionalAllowlistStatus.REVIEWED_UNPUBLISHED) {
                require(codeReviews.map { it.criterion } == allow.criteria) {
                    "Reviewed edition $code criteria mismatch (denominator must not shrink)"
                }
            } else {
                require(codeReviews.all { it.criterion in allow.criteria }) {
                    "Staged criterion in withheld edition $code not in allowlist"
                }
            }

            val iatas = mutableSetOf<String>()
            val expectedIds = mutableSetOf<UUID>()
            for (rev in codeReviews) {
                val scope = scopesByCriterion.getValue(code to rev.criterion)
                require(scope.boundaryVersion == rev.edition && scope.jurisdictionIso3 in iso.values) {
                    "Invalid fixed boundary version or jurisdiction for $code/${rev.criterion}"
                }
                require(allow.status != RegionalAllowlistStatus.REVIEWED_UNPUBLISHED || scope.boundaryReviewed) {
                    "Unverified boundary for reviewed edition $code/${rev.criterion}"
                }
                require(rev.criterion in labels) { "Missing label row for criterion ${rev.criterion}" }
                val critTargets = targetsByCodeAndCrit[code to rev.criterion].orEmpty()
                require(critTargets.map { it.key } == rev.keys) {
                    "Target keys mismatch for $code/${rev.criterion}"
                }
                for (t in critTargets) {
                    require(t.countryAlpha3 == scope.jurisdictionIso3) {
                        "Target jurisdiction mismatch for $code/${rev.criterion}/${t.key}"
                    }
                    validateTarget(t, labels, iso, world, iatas, expectedIds)
                }
            }
        }

        for (t in targets) {
            require(reviews.any { it.code == t.code && it.criterion == t.criterion }) {
                "Orphan target ${t.code}/${t.criterion}/${t.key}"
            }
        }

        return LoadedManifest(allowlist, reviews, targets, labels, withheld, descriptions, scopes)
    }

    private fun validateTarget(
        t: TargetRow,
        labels: Map<String, Map<String, String>>,
        iso: Map<String, String>,
        world: io.tripventory.sets.application.WorldSetCatalog,
        iatas: MutableSet<String>,
        expectedIds: MutableSet<UUID>,
    ) {
        require(t.source.startsWith("https://") && t.source.length > 8) { "Invalid source for ${t.key}" }
        require(t.key in labels) { "Missing label row for target ${t.key}" }
        require(iso[t.countryAlpha2] == t.countryAlpha3) {
            "Country code mismatch for ${t.key}: ${t.countryAlpha2}/${t.countryAlpha3}"
        }
        require((t.expectedId == null) == (t.type == GeoType.TERRITORIAL_UNIT)) {
            "Unexpected UUID nullability for ${t.key}"
        }
        if (t.criterion == "bonaire" && (t.countryAlpha2 == "BQ" || t.countryAlpha3 == "BES") &&
            t.type == GeoType.TERRITORIAL_UNIT
        ) {
            throw IllegalArgumentException("BES/BQ territorial unit is forbidden for bonaire")
        }
        when (t.type) {
            GeoType.AIRPORT -> {
                require(t.source == "https://ourairports.com/airports/${t.key}/") {
                    "Airport source mismatch for ${t.key}"
                }
                require(t.iata.matches(Regex("[A-Z]{3}")) && iatas.add(t.iata)) {
                    "Invalid or duplicate IATA ${t.iata} in ${t.code}"
                }
                require(t.latitude.toDouble() in -90.0..90.0 && t.longitude.toDouble() in -180.0..180.0) {
                    "Invalid coordinates for ${t.key}"
                }
                val expected = deterministicUuid("OURAIRPORTS:${t.key}")
                require(t.expectedId == expected) { "Unexpected airport UUID for ${t.key}: expected $expected" }
                require(expectedIds.add(expected)) { "Duplicate target UUID in ${t.code}: $expected" }
            }
            GeoType.CITY -> {
                require(t.iata == "-") { "City must not carry IATA: ${t.key}" }
                require(t.latitude.toDouble() in -90.0..90.0 && t.longitude.toDouble() in -180.0..180.0) {
                    "Invalid coordinates for ${t.key}"
                }
                val ids = setOf(t.key.toLong())
                val countries = listOf(t.countryAlpha3)
                require(world.isNationalCapital(countries, ids) || world.isTopCity(countries, ids, emptySet())) {
                    "City ${t.key} (${t.countryAlpha3}) is not an OD-11 visible city"
                }
                val expected = deterministicUuid("GEONAMES:${t.key}")
                require(t.expectedId == expected) { "Unexpected city UUID for ${t.key}: expected $expected" }
                require(expectedIds.add(expected)) { "Duplicate target UUID in ${t.code}: $expected" }
            }
            GeoType.TERRITORIAL_UNIT -> {
                require(wholeTerritoryCriteria[t.code to t.criterion] == t.key) {
                    "Whole-territory evidence is not authorized for ${t.code}/${t.criterion}"
                }
                require(t.iata == "-" && t.latitude == "-" && t.longitude == "-") {
                    "Territorial unit must not carry IATA/coords: ${t.key}"
                }
                require(t.key == t.countryAlpha2 && t.key in iso) {
                    "Invalid territorial unit key ${t.key}"
                }
            }
            else -> throw IllegalArgumentException("Unsupported regional target type ${t.type}")
        }
    }

    internal fun deterministicUuid(seed: String): UUID =
        UUID.nameUUIDFromBytes(seed.toByteArray(StandardCharsets.UTF_8))

    fun resolve(code: String, jdbc: JdbcTemplate): RegionalCatalogue =
        resolve(code, load()) { entry, reviewedOn -> lookup(jdbc, entry, reviewedOn) }

    internal fun resolve(
        code: String,
        manifest: LoadedManifest = load(),
        lookup: (TargetRow, LocalDate) -> List<UUID>,
    ): RegionalCatalogue {
        val allow = requireNotNull(manifest.allowlist.firstOrNull { it.code == code }) { "Unknown edition $code" }
        require(allow.status == RegionalAllowlistStatus.REVIEWED_UNPUBLISHED) {
            "Edition $code is WITHHELD and cannot be resolved"
        }
        require(code != "catalan-quartet") { "Use CatalanQuartet.resolve for catalan-quartet" }
        return resolveStagedCriteria(code, manifest, lookup)
    }

    /** Test/review only: use actual canonical database resolution even for a withheld edition. */
    internal fun resolveStagedCriteria(code: String, jdbc: JdbcTemplate): RegionalCatalogue =
        resolveStagedCriteria(code, load()) { entry, reviewedOn -> lookup(jdbc, entry, reviewedOn) }

    internal fun resolveStagedCriteria(
        code: String,
        manifest: LoadedManifest = load(),
        lookup: (TargetRow, LocalDate) -> List<UUID>,
    ): RegionalCatalogue {
        val allow = requireNotNull(manifest.allowlist.firstOrNull { it.code == code }) { "Unknown edition $code" }
        val reviews = manifest.reviews.filter { it.code == code }
        require(reviews.isNotEmpty()) { "No staged criteria for $code" }
        val edition = requireNotNull(allow.edition) { "Missing edition version for $code" }
        val byCrit = manifest.targets.filter { it.code == code }.groupBy { it.criterion }
        val seen = mutableSetOf<UUID>()
        val criteria = reviews.map { rev ->
            val alternatives = byCrit.getValue(rev.criterion).map { target ->
                val id = requireNotNull(lookup(target, rev.reviewedOn).singleOrNull()) {
                    "Missing or ambiguous target ${target.key}"
                }
                require(target.expectedId == null || target.expectedId == id) {
                    "Identity changed for ${target.key}"
                }
                require(seen.add(id)) { "Repeated regional entity $id in $code" }
                RegionalPresenceTarget(id.toString(), target.type)
            }
            RegionalPresenceCriterion(rev.criterion, alternatives.toSet())
        }
        val relevantLabels = (listOf(code) + reviews.map { it.criterion } + byCrit.values.flatten().map { it.key })
            .associateWith { requireNotNull(manifest.labels[it]) { "Missing label for $it" } }
        return RegionalCatalogue(edition, relevantLabels, criteria)
    }

    private fun lookup(jdbc: JdbcTemplate, entry: TargetRow, reviewedOn: LocalDate): List<UUID> {
        val query = when (entry.type) {
            GeoType.AIRPORT -> """SELECT a.geo_entity_id FROM airport_detail a
                JOIN territorial_unit_detail t ON t.geo_entity_id = a.country_geo_entity_id
                WHERE a.source_ident = ? AND a.current_iata_code = ? AND t.iso_3166_1_alpha2 = ?
                  AND airport_iata_on(a.geo_entity_id, ?) = ?
                  AND (a.operational_from IS NULL OR a.operational_from <= ?)
                  AND (a.operational_to IS NULL OR a.operational_to >= ?)
                  AND a.latitude = ? AND a.longitude = ?"""
            GeoType.CITY -> """SELECT geo_entity_id FROM geo_entity_external_id
                WHERE source_code = 'GEONAMES' AND external_id = ?"""
            GeoType.TERRITORIAL_UNIT -> """SELECT geo_entity_id FROM territorial_unit_detail
                WHERE iso_3166_1_alpha2 = ? AND iso_3166_1_alpha3 = ?"""
            else -> throw IllegalArgumentException("Unsupported regional target")
        }
        val args: List<Any> = when (entry.type) {
            GeoType.AIRPORT -> listOf(
                entry.key, entry.iata, entry.countryAlpha2, reviewedOn, entry.iata, reviewedOn, reviewedOn,
                entry.latitude.toDouble(), entry.longitude.toDouble(),
            )
            GeoType.TERRITORIAL_UNIT -> listOf(entry.key, entry.countryAlpha3)
            else -> listOf(entry.key)
        }
        val ids = jdbc.query(
            """SELECT e.id FROM ($query) candidate JOIN geo_entity e ON e.id = candidate.geo_entity_id
               WHERE e.lifecycle_status = 'ACTIVE' AND e.entity_type = ? LIMIT 2""",
            { rs, _ -> rs.getObject(1, UUID::class.java) }, *(args + entry.type.name).toTypedArray(),
        )
        if (ids.size != 1 || entry.type != GeoType.CITY) return ids
        val parents = jdbc.query(
            """SELECT DISTINCT p.id, t.iso_3166_1_alpha3, p.lifecycle_status
                 FROM geo_entity_relationship r
                 JOIN geo_entity p ON p.id = r.parent_geo_entity_id
                 LEFT JOIN territorial_unit_detail t ON t.geo_entity_id = p.id
                WHERE r.child_geo_entity_id = ? AND r.source_code = 'GEONAMES' AND r.relationship_type = 'CONTAINS'""",
            { rs, _ -> rs.getString("iso_3166_1_alpha3")?.trim() to rs.getString("lifecycle_status") },
            ids.single(),
        )
        if (parents.singleOrNull() != (entry.countryAlpha3 to "ACTIVE")) return emptyList()
        val epsilon = 0.000005000001
        val locations = jdbc.query(
            """SELECT CASE WHEN ST_GeometryType(geom) = 'ST_Point' AND NOT ST_IsEmpty(geom)
                      THEN abs(ST_Y(geom) - ?) <= ? AND abs(ST_X(geom) - ?) <= ?
                      ELSE FALSE END AS matches
                 FROM geo_entity_geometry
                WHERE geo_entity_id = ? AND geometry_role = 'PRIMARY' AND source_code = 'GEONAMES'""",
            { rs, _ -> rs.getBoolean("matches") },
            entry.latitude.toDouble(), epsilon, entry.longitude.toDouble(), epsilon, ids.single(),
        )
        return ids.takeIf { locations.singleOrNull() == true }.orEmpty()
    }

    private fun parseAllowlist(rows: List<String>): List<AllowlistRow> {
        require(rows.firstOrNull() == "code\tedition\tstatus\tdenominator\tcriteria\temblem\tpublished\tnotes")
        return rows.drop(1).map { line ->
            val c = strictCells(line, 8)
            val status = RegionalAllowlistStatus.valueOf(c[2])
            val denominator = c[3].toInt()
            val criteria = c[4].split(',').also {
                require(it.size == denominator && it.distinct().size == it.size && it.none(String::isBlank)) {
                    "Denominator mismatch for ${c[0]}"
                }
            }
            val published = when (c[6]) {
                "false" -> false
                "true" -> throw IllegalArgumentException("Regional expansion edition ${c[0]} must remain unpublished")
                else -> throw IllegalArgumentException("Invalid published flag ${c[6]}")
            }
            AllowlistRow(
                code = c[0],
                edition = c[1].takeUnless { it == "-" },
                status = status,
                denominator = denominator,
                criteria = criteria,
                emblem = c[5].takeUnless { it == "-" },
                published = published,
                notes = c[7],
            )
        }
    }

    private fun parseReviews(rows: List<String>): List<ReviewRow> {
        require(rows.firstOrNull() == "code\tedition\tcriterion\tlegal_status\tkeys\tboundary\treviewed_on")
        return rows.drop(1).map { line ->
            val c = strictCells(line, 7)
            require(c[5].startsWith("https://") && c[5].length > 8) { "Invalid boundary URL for ${c[2]}" }
            val keys = c[4].split(',').also { require(it.isNotEmpty() && it.distinct().size == it.size) }
            ReviewRow(
                code = c[0],
                edition = c[1],
                criterion = c[2],
                legalStatus = RegionalLegalStatus.valueOf(c[3]),
                keys = keys,
                boundary = c[5],
                reviewedOn = LocalDate.parse(c[6]),
            )
        }
    }

    private fun parseTargets(rows: List<String>): List<TargetRow> {
        require(rows.firstOrNull() == "code\tcriterion\ttype\tkey\tuuid\tcountry_alpha2\tcountry_alpha3\tiata\tlatitude\tlongitude\tsource")
        return rows.drop(1).map { line ->
            val c = strictCells(line, 11)
            TargetRow(
                code = c[0],
                criterion = c[1],
                type = GeoType.valueOf(c[2]),
                key = c[3],
                expectedId = c[4].takeUnless { it == "-" }?.let(UUID::fromString),
                countryAlpha2 = c[5],
                countryAlpha3 = c[6],
                iata = c[7],
                latitude = c[8],
                longitude = c[9],
                source = c[10],
            )
        }
    }

    private fun parseLabels(rows: List<String>): Map<String, Map<String, String>> {
        require(rows.firstOrNull() == (listOf("id") + locales).joinToString("\t"))
        val map = mutableMapOf<String, Map<String, String>>()
        for (line in rows.drop(1)) {
            val c = strictCells(line, locales.size + 1)
            require(map.put(c[0], locales.zip(c.drop(1)).toMap()) == null) { "Duplicate label id ${c[0]}" }
        }
        return map
    }

    private fun parseScopes(rows: List<String>): List<CriterionScope> {
        require(rows.firstOrNull() == "code\tcriterion\tlanguage_tag\tjurisdiction_iso3\tregion\tboundary_version\tboundary_reviewed\tevidence")
        return rows.drop(1).map { line ->
            val c = strictCells(line, 8)
            require(c[2].matches(Regex("[a-z]{2,3}")) && c[3].matches(Regex("[A-Z]{3}")))
            require(c[6] == "true" || c[6] == "false") { "Invalid boundary review status" }
            require(c[7].startsWith("https://") && c[7].length > 8) { "Missing boundary evidence source" }
            CriterionScope(c[0], c[1], c[2], c[3], c[4], c[5], c[6] == "true", c[7])
        }
    }

    private fun parseWithheld(rows: List<String>): List<WithheldRow> {
        require(rows.firstOrNull() == "code\tcriterion\treason_code\tdetail\tsource")
        return rows.drop(1).map { line ->
            val c = strictCells(line, 5)
            require(c[4].startsWith("https://") && c[4].length > 8) { "Invalid source in withheld.tsv for ${c[0]}" }
            WithheldRow(c[0], c[1].takeUnless { it == "-" }, c[2], c[3], c[4])
        }
    }

    private fun parseDescriptions(rows: List<String>): Map<String, DescriptionRow> {
        require(rows.firstOrNull() == "code\ten\tpl")
        val map = mutableMapOf<String, DescriptionRow>()
        for (line in rows.drop(1)) {
            val c = strictCells(line, 3)
            require(map.put(c[0], DescriptionRow(c[0], c[1], c[2])) == null) { "Duplicate description ${c[0]}" }
        }
        return map
    }

    private fun strictCells(line: String, expected: Int): List<String> {
        val cells = line.split('\t')
        require(cells.size == expected && cells.none { it.isBlank() || it != it.trim() }) {
            "Malformed TSV row (expected $expected columns): $line"
        }
        return cells
    }
}
